# Model checking the SQS consumer

The legacy configurations reproduce three bugs in the original consumer. It could launch a second worker generation, finish its returned startup job while workers were still alive, and silently ignore failed entries in a successful batch-delete response. The corrected configurations check the contracts behind the Kotlin fixes. The runner keeps the original failing traces and checks that two SQS delivery counterexamples still apply to the corrected design.

## Run the checks

Use Bash, Java 21, and the official [TLA+ Tools v1.7.4 release jar](https://github.com/tlaplus/tlaplus/releases/tag/v1.7.4). Run the verifier from the repository root.

```sh
./formal/verify.sh /absolute/path/to/tla2tools.jar
```

The runner checks the jar's SHA-256, regenerates the PlusCal translation in a temporary directory, and compares it with the committed translation. It checks both corrected configurations, then requires each counterexample configuration to fail on its named invariant. The expected failures make the legacy behavior reproducible without failing CI. The separate [GitHub Actions workflow](../.github/workflows/formal.yml) runs the same checks. No AWS credentials or Gradle build are needed.

To see an individual counterexample trace, run TLC directly from this directory. Replace the configuration and module names to inspect another case.

```sh
java -XX:+UseParallelGC -Xmx512m -cp /absolute/path/to/tla2tools.jar tlc2.TLC \
  -config ConsumerLifecycle-legacy-join.cfg ConsumerLifecycle.tla
```

After editing the PlusCal algorithm, regenerate the translation from this directory with `java -cp /absolute/path/to/tla2tools.jar pcal.trans -nocfg ConsumerLifecycle.tla`. Strip generated trailing whitespace before committing.

## What the models cover

| Model | Implementation boundary | Checked property |
| --- | --- | --- |
| [ConsumerLifecycle.tla](ConsumerLifecycle.tla), written in PlusCal | [`SqsQueueConsumer`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/SqsQueueConsumer.kt) publishes the lifetime job and owns the provider and processor descendants. | At most one generation starts. Callers share one handle. Joining the handle or reaching `stopped` leaves no owned workers. Stopping terminates under cooperative cleanup, and stopped stays terminal. |
| [SqsDelivery.tla](SqsDelivery.tla), written directly in TLA+ | [`MessageFetcherLauncher`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/sqs/MessageFetcherLauncher.kt) receives and hands off receipts. [`MessageConsumer`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/MessageConsumer.kt) processes and requests deletion through [`MessageDeleter`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/sqs/MessageDeleter.kt). | Every delete attempt follows processor success for that receipt. Every failed entry in a response the client finishes handling is reported. A reported failure corresponds to an actual failed entry. |

The lifecycle configuration explores 72 distinct states with two start callers, an explicit stop, cancellation of the returned job, and two worker roles per generation. Each worker's cleanup is weakly fair. This represents cooperative code, not a guarantee that a user processor that blocks or ignores cancellation will terminate. The model treats worker admission as atomic and does not model normal provider completion or the Kotlin scheduler.

The delivery configuration explores 106,321 distinct states with two logical messages, two receipt generations per message, and one outstanding delete request. Time is an ordering of actions, so expiry can occur before channel handoff, during processing, or while awaiting deletion. It permits batches of ready receipts without modeling receive-envelope membership. It abstracts processor success and failure per receipt and does not model SDK retries, DLQ redrive, FIFO ordering, or standard-queue replica duplicates after deletion. No delivery liveness claim follows from this model. Both configurations disable deadlock checking because a quiescent terminal state, or a running consumer waiting for an external event, can legitimately have no enabled action.

## Counterexamples

| Configuration | Shortest counterexample, summarized | Interpretation |
| --- | --- | --- |
| [Lifecycle, duplicate start](ConsumerLifecycle-legacy-duplicate.cfg) | Two callers start and each admits a generation. | The old implementation could start redundant pollers and workers. Returning one lifetime job removes the second admission. |
| [Lifecycle, early join](ConsumerLifecycle-legacy-join.cfg) | A caller starts and joins its bootstrap job while worker obligations remain. | A startup job is not a shutdown signal. The structured lifetime job completes after its descendants. |
| [Delivery, hidden delete failure](SqsDelivery-legacy-no-report.cfg) | Processing succeeds, the delete request receives a failed entry in an HTTP 200 response, and the caller finishes without reporting it. | Inspect per-entry outcomes even on HTTP 200. The response's entry IDs identify the affected items. [SQS DeleteMessageBatch API](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/APIReference/API_DeleteMessageBatch.html) |
| [Delivery, duplicate processing](SqsDelivery-duplicate-effects.cfg) | The first receipt waits for handoff, visibility expires, a second receipt arrives, and both attempts succeed. | Successful processing is not exactly-once. Use durable processor idempotency keyed by the business event, not the receipt handle. [SQS visibility timeout](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-visibility-timeout.html) |
| [Delivery, stale successful delete](SqsDelivery-stale-success.cfg) | Receipt 2 arrives before the consumer deletes with receipt 1. SQS reports success on receipt 1 but the message remains. | A successful delete response is not proof of permanent removal. Do not turn an accepted delete into an exactly-once promise. [SQS DeleteMessage API](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/APIReference/API_DeleteMessage.html) |

## Worth modeling next

1. **Bound work accepted before handoff.** The provider receives a batch before sending its chunks to the workers. Every receipt's visibility clock has already started, even while the poller waits for a rendezvous. Model multiple pollers, worker capacity, cancellation during send, and a lease budget. Compare limiting prefetch with extending visibility for in-flight receipts. Check that admitted batches stay bounded and that lease extension stops when processing ends or shutdown wins. Keep idempotency even if extensions reduce expiry.
2. **Specify scheduling before promising priority.** [`MultipleQueueBasedMessageProvider`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/messageprovider/MultipleQueueBasedMessageProvider.kt) starts independent pollers and sends to one shared channel. The [`PriorityQueue`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/model/PriorityQueue.kt) type does not enforce dequeue priority. A model can distinguish strict priority, which can starve low-priority work under continuous high load, from a weighted policy with a service bound under stated assumptions.
3. **Add remote failure semantics before adding delete retries.** Extend the response model to include a lost response, request-level errors, and retryable versus permanent entry failures. Require a retry to refer only to a failed unexpired receipt from the original batch. Keep attempts bounded and do not treat cancellation or a timeout as evidence that an already-issued delete did not reach SQS.
