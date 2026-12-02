# Consumer state inventory

The prompt “find all implicit state machines in my app” guided a review of all production Kotlin sources, from
consumer construction through receive, handoff, processing, and deletion. It distinguishes code-owned transitions
from those delegated to coroutines, the AWS SDK, or SQS.

| Machine | What hid it | Explicit transitions and ownership |
| --- | --- | --- |
| Consumer lifecycle | Every `start()` launched a new setup job under a single supervisor. The returned job completed after setup, not after worker shutdown. | `SqsQueueConsumer` owns one lazy `Job`. **New → Active → Completing → Completed** on normal exit, or **New/Active/Completing → Cancelling → Cancelled** on stop or failure. The provider, pollers, and processors are children of the run. |
| Channel handoff | `produce`, `send`, and `for` implied the channel lifetime and backpressure. | Providers own a rendezvous channel. A sender waits for a receiver, hands off a batch, then may send the next batch. Workers stop on close or cancellation. Normal close rejects new sends but does not abort a send already waiting for a receiver. Run cancellation cancels both sides. |
| Poll and split | One broad catch covered receive, conversion, and handoff, then repolled immediately. | `MessageFetcherLauncher` names **Empty**, **Received**, and **ReceiveFailed** poll results. A successful empty response repolls. Received messages are split and handed off before that poller receives again. A receive failure waits one second before repolling. A normal close detected during handoff ends the poller. Job cancellation ends a poller from any cancellable wait. |
| Batch processing and acknowledgement | A set subtraction, an exception, and an ignored response encoded the delivery outcomes. | `consumeBatch` processes first, then requests deletion only for successful input messages. `BatchOutcome` distinguishes **NothingToAcknowledge**, **ProcessingFailed**, **DeleteReportedSuccess**, **DeleteRequestFailed**, and **DeleteEntriesRejected**. A worker goes back to waiting after any of those outcomes. Cancellation observed before acknowledgment bypasses deletion. |
| Default single-message processor | A loop calling `processMessage` abandoned the rest of the batch on the first exception. | `MessageProcessor.processMessages` documents the fail-fast contract. A thrown exception leaves every input unacknowledged, including earlier messages that completed. A batch override may return failed messages and allow successful siblings to be acknowledged. |
| Remote delivery and redrive | SDK futures and AWS settings appeared to be local success or failure. | `fetchMessage` and `deleteMessages` await request futures. SQS owns visibility expiry, fresh receipt handles on redelivery, remote deletion, and redrive to a configured dead-letter queue. A failed or cancelled delete request does not establish whether SQS applied it. Even a reported success is not an exactly-once guarantee. |

The run uses the existing Kotlin `Job` states directly. A separate lifecycle flag would create another state to keep
in sync with cancellation and child cleanup. `stop()` requests cancellation without draining. It cannot interrupt
non-cooperative processor code or recall an SQS request already issued. `join()` waits until the job and its owned
children complete, including cancellation cleanup.

SQS batch request IDs identify entries, not logical messages. `Queue.deleteMessages` assigns them from iteration
positions so that two deliveries with the same `messageId` and distinct receipt handles do not invalidate the request.
The public return type is unchanged. Its response IDs now refer to those request-local positions. The consumer does not
retry rejected entries in-process. SQS remains responsible for making any undeleted messages available again.

Builders and model objects hold configuration and data. They have no lifecycle to refactor. Configurations now reject
nonpositive worker counts and batch sizes, and values outside the documented SQS receive ranges, before polling starts.
Multiple queues share the channel without a fairness or ordering guarantee. `PriorityQueue` and `PriorityQueues` are
public data types but have no runtime scheduling path.

See [Kotlin Job lifecycle](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/-job/),
[channel close](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines.channels/-send-channel/close.html),
[SQS batch delete](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/APIReference/API_DeleteMessageBatch.html),
[SQS visibility timeout](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-visibility-timeout.html).
