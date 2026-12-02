# Model checking the SQS consumer

The models reproduce three bugs in the current Kotlin implementation. Calling `start()` twice launches two worker generations, joining the returned job can leave workers running, and an HTTP 200 batch-delete response can hide an individual failure. Two more counterexamples show why correcting those bugs cannot make SQS processing exactly-once.

## Run the checks

Use Bash, Java 21, and the official [TLA+ Tools v1.7.4 release jar](https://github.com/tlaplus/tlaplus/releases/tag/v1.7.4). Run the verifier from the repository root.

```sh
./formal/verify.sh /absolute/path/to/tla2tools.jar
```

The verifier checks the jar's SHA-256, regenerates the PlusCal translation in a temporary directory, and compares it with the committed translation. Each configuration asks TLC to falsify a named invariant. The verifier succeeds only if TLC finds all five counterexamples and reports the specified invariant violations. It fails on parser errors, unexpected properties, or missing counterexamples. The [GitHub Actions workflow](../.github/workflows/formal.yml) runs the same checks. No AWS credentials or Gradle build are needed.

To see an individual trace, run TLC directly from this directory. Replace the configuration and module names to inspect another case.

```sh
java -XX:+UseParallelGC -Xmx512m -cp /absolute/path/to/tla2tools.jar tlc2.TLC \
  -config ConsumerLifecycle-legacy-join.cfg ConsumerLifecycle.tla
```

After editing the PlusCal algorithm, regenerate the translation with `java -cp /absolute/path/to/tla2tools.jar pcal.trans -nocfg ConsumerLifecycle.tla` from this directory. Strip generated trailing whitespace before committing.

## Counterexamples and code paths

| Configuration | Shortest counterexample, summarized | Code path and next step |
| --- | --- | --- |
| [Duplicate start](ConsumerLifecycle-legacy-duplicate.cfg) | Two callers start and each admits a worker generation. | [`SqsQueueConsumer.start`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/SqsQueueConsumer.kt) launches a new setup coroutine on every call. Give the consumer one lifetime job and return it on every start. |
| [Early join](ConsumerLifecycle-legacy-join.cfg) | A caller starts and joins its bootstrap job while worker obligations remain. | The setup job starts provider and consumer work under the same supervisor rather than owning it. Make both branches children of the lifetime job so joining it waits for cleanup. |
| [Hidden delete failure](SqsDelivery-legacy-no-report.cfg) | Processing succeeds. SQS returns HTTP 200 with a failed delete entry, and the worker finishes without reporting it. | [`MessageDeleter`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/sqs/MessageDeleter.kt) returns the batch response, which [`MessageConsumer`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/MessageConsumer.kt) discards. Inspect and report the failed entries, including when the request itself succeeds. [SQS DeleteMessageBatch API](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/APIReference/API_DeleteMessageBatch.html) |
| [Duplicate processing](SqsDelivery-duplicate-effects.cfg) | The first receipt waits for handoff, visibility expires, a second receipt arrives, and both attempts succeed. | Successful handling is not exactly-once. Use durable processor idempotency keyed by the business event, not the receipt handle. [SQS visibility timeout](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-visibility-timeout.html) |
| [Stale successful delete](SqsDelivery-stale-success.cfg) | Receipt 2 arrives before the consumer deletes with receipt 1. SQS reports success on receipt 1 but the message remains. | A successful delete response is not proof of permanent removal. [SQS DeleteMessage API](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/APIReference/API_DeleteMessage.html) |

## Model boundaries

[`ConsumerLifecycle.tla`](ConsumerLifecycle.tla) is a PlusCal model of two start callers, job completion and join, explicit stop, and poller and consumer worker roles. It abstracts setup and worker admission into one step and does not schedule Kotlin code. The legacy configurations deliberately check each violated lifecycle invariant separately. The model also describes an alternative where the job owns all workers, but this branch does not check that alternative or change the Kotlin lifecycle.

[`SqsDelivery.tla`](SqsDelivery.tla) is a TLA+ action model. It separates the [fetcher's handoff](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/sqs/MessageFetcherLauncher.kt), processor outcome, delete submission, remote response, and local observation. The counterexample configurations use one logical message, up to two receipts, and one outstanding delete request. Expiry can occur before handoff, during processing, or while awaiting deletion. The model does not cover wall-clock timing, SDK retries, DLQ redrive, FIFO ordering, or standard-queue replica duplicates after deletion. None of these runs checks delivery liveness.

## What to check next

1. **Check the lifecycle and acknowledgement fixes.** Verify that starts share one job, joined and stopped jobs have no live children, and a stop finishes if children cooperate. Verify that only successfully processed receipts can be submitted and that every failed entry in a response the client handles is reported. Keep duplicate processing and stale successful deletion as expected counterexamples.
2. **Bound work accepted before handoff.** The poller receives a batch before sending chunks to workers. Visibility already runs while a poller waits for a rendezvous. Model multiple pollers, worker capacity, cancellation during send, and a lease budget. Compare limiting prefetch with extending visibility for in-flight receipts.
3. **Specify scheduling before promising priority.** [`MultipleQueueBasedMessageProvider`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/messageprovider/MultipleQueueBasedMessageProvider.kt) sends independent pollers' batches to one shared channel. [`PriorityQueue`](../src/main/kotlin/org/seekerwing/aws/sqsconsumer/model/PriorityQueue.kt) does not enforce scheduling. A model could separate strict priority, which can starve low-priority work under continuous high load, from a weighted policy with a service bound under stated assumptions.
4. **Model network uncertainty before adding delete retries.** Include lost responses, request-level errors, and retryable versus permanent entry failures. Require bounded retries to target only eligible receipts from the original batch. Cancellation alone cannot establish whether an issued request reached SQS.
