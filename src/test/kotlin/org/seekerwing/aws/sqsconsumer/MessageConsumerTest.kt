package org.seekerwing.aws.sqsconsumer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.seekerwing.aws.sqsconsumer.configuration.ConsumerConfiguration
import org.seekerwing.aws.sqsconsumer.model.MessageEnvelope
import org.seekerwing.aws.sqsconsumer.model.Queue
import org.seekerwing.aws.sqsconsumer.model.QueueContext
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import software.amazon.awssdk.services.sqs.model.BatchResultErrorEntry
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchRequest
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchResponse
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchResultEntry
import software.amazon.awssdk.services.sqs.model.Message
import java.util.concurrent.CompletableFuture

@Timeout(10)
internal class MessageConsumerTest {

    @Test
    fun `only processed messages are sent for deletion and SQS entry failures are distinct`() = runBlocking {
        val rejected = BatchResultErrorEntry.builder().id("1").code("InvalidReceiptHandle").build()
        val sqs = RecordingSqsClient {
            CompletableFuture.completedFuture(
                DeleteMessageBatchResponse.builder()
                    .successful(DeleteMessageBatchResultEntry.builder().id("0").build())
                    .failed(rejected)
                    .build(),
            )
        }
        val first = message("first")
        val second = message("second")
        val failed = message("failed")

        val outcome = consumeBatch(envelope(sqs, linkedSetOf(first, second, failed)) { setOf(failed) })

        assertEquals(BatchOutcome.DeleteEntriesRejected(listOf(rejected)), outcome)
        assertEquals(listOf("first", "second"), sqs.requests.single().entries().map { it.receiptHandle() })
    }

    @Test
    fun `empty or entirely failed processing issues no delete request`() = runBlocking {
        val sqs = RecordingSqsClient()
        val inputs = listOf(emptySet(), setOf(message("failed")))

        for (messages in inputs) {
            val outcome = consumeBatch(envelope(sqs, messages) { it })
            assertEquals(BatchOutcome.NothingToAcknowledge, outcome)
        }

        assertTrue(sqs.requests.isEmpty())
    }

    @Test
    fun `processor exceptions and processor-local cancellation leave the batch unacknowledged`() = runBlocking {
        val sqs = RecordingSqsClient()
        val messages = setOf(message("first"))
        val failures = listOf(IllegalStateException("processor failed"), CancellationException("processor cancelled"))

        for (failure in failures) {
            val outcome = consumeBatch(envelope(sqs, messages) { throw failure })
            assertEquals(BatchOutcome.ProcessingFailed(failure), outcome)
        }

        assertTrue(sqs.requests.isEmpty())
    }

    @Test
    fun `failed delete request leaves the remote outcome unknown`() = runBlocking {
        val failure = IllegalStateException("response unavailable")
        val sqs = RecordingSqsClient {
            CompletableFuture<DeleteMessageBatchResponse>().apply { completeExceptionally(failure) }
        }

        val outcome = consumeBatch(envelope(sqs, setOf(message("first"))) { emptySet() })

        assertEquals(BatchOutcome.DeleteRequestFailed(failure), outcome)
        assertEquals(1, sqs.requests.size)
    }

    @Test
    fun `worker cancellation during processing prevents a new delete request even if processor returns`() =
        runBlocking {
            val sqs = RecordingSqsClient()
            val job = launch {
                consumeBatch(
                    envelope(sqs, setOf(message("first"))) {
                        currentCoroutineContext().cancel()
                        emptySet()
                    },
                )
            }

            job.join()

            assertTrue(job.isCancelled)
            assertTrue(sqs.requests.isEmpty())
        }

    @Test
    fun `workers continue after both kinds of delete failure and batch processing errors`() = runBlocking {
        val sqs = RecordingSqsClient { request ->
            val response = DeleteMessageBatchResponse.builder()
            when (request.entries().single().receiptHandle()) {
                "rejected" -> response.failed(
                    BatchResultErrorEntry.builder().id("0").code("InvalidReceiptHandle").build(),
                )

                "unavailable" -> error("delete request failed")

                else -> response.successful(DeleteMessageBatchResultEntry.builder().id("0").build())
            }
            CompletableFuture.completedFuture(response.build())
        }
        val channel = Channel<MessageEnvelope>(capacity = 4)
        channel.send(envelope(sqs, setOf(message("rejected"))) { emptySet() })
        channel.send(envelope(sqs, setOf(message("throws"))) { error("processor failed") })
        channel.send(envelope(sqs, setOf(message("unavailable"))) { emptySet() })
        channel.send(envelope(sqs, setOf(message("success"))) { emptySet() })
        channel.close()

        val worker = launch {
            MessageConsumer(ConsumerConfiguration(parallelism = 1)).launchConsumer(this, channel)
        }
        worker.join()

        assertEquals(
            listOf("rejected", "unavailable", "success"),
            sqs.requests.map { it.entries().single().receiptHandle() },
        )
    }

    private fun message(receiptHandle: String) = Message.builder().messageId(receiptHandle)
        .receiptHandle(receiptHandle).build()

    private fun envelope(
        sqs: SqsAsyncClient,
        messages: Set<Message>,
        process: suspend (Set<Message>) -> Set<Message>,
    ): MessageEnvelope {
        val processor = object : MessageProcessor {
            override suspend fun processMessages(messages: Set<Message>) = process(messages)
        }
        return MessageEnvelope(messages, Queue(sqs, "queue-url", QueueContext(processor)))
    }

    private class RecordingSqsClient(
        private val response: (DeleteMessageBatchRequest) -> CompletableFuture<DeleteMessageBatchResponse> = {
            CompletableFuture.completedFuture(DeleteMessageBatchResponse.builder().build())
        },
    ) : SqsAsyncClient {
        val requests = mutableListOf<DeleteMessageBatchRequest>()

        override fun deleteMessageBatch(
            request: DeleteMessageBatchRequest,
        ): CompletableFuture<DeleteMessageBatchResponse> {
            requests.add(request)
            return response(request)
        }

        override fun serviceName() = "sqs"

        override fun close() = Unit
    }
}
