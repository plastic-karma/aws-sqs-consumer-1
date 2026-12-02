package org.seekerwing.aws.sqsconsumer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.seekerwing.aws.sqsconsumer.builder.SingleQueueConsumerBuilder
import org.seekerwing.aws.sqsconsumer.configuration.ConsumerConfiguration
import org.seekerwing.aws.sqsconsumer.configuration.MessageFetcherConfiguration
import org.seekerwing.aws.sqsconsumer.configuration.MessageProviderConfiguration
import org.seekerwing.aws.sqsconsumer.model.Queue
import org.seekerwing.aws.sqsconsumer.model.QueueContext
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchRequest
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchResponse
import software.amazon.awssdk.services.sqs.model.Message
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger

internal class QueueConsumerIntegrationTest {
    @Test
    fun `stop joins both a pending poll and pending acknowledgement`() = runBlocking {
        val accepted = Message.builder().messageId("accepted").receiptHandle("accepted-receipt").build()
        val rejected = Message.builder().messageId("rejected").receiptHandle("rejected-receipt").build()
        val processor = object : MessageProcessor {
            override suspend fun processMessages(messages: Set<Message>): Set<Message> {
                assertEquals(setOf(accepted, rejected), messages)
                return setOf(rejected)
            }
        }
        val sqs = ControlledSqsClient(listOf(accepted, rejected))
        val queue = Queue(sqs, "https://sqs.us-east-1.amazonaws.com/123456789012/example", QueueContext(processor))
        val consumer = SingleQueueConsumerBuilder(
            MessageProviderConfiguration(queue, MessageFetcherConfiguration(maxBatchSize = 2)),
            ConsumerConfiguration(parallelism = 1),
        ).build()

        val lifetime = consumer.start()
        try {
            withTimeout(5_000) {
                val deletion = sqs.deleting.await()
                assertEquals(queue.queueUrl, deletion.queueUrl())
                assertEquals(listOf("accepted-receipt"), deletion.entries().map { it.receiptHandle() })
                sqs.pollingAgain.await()
            }
        } finally {
            consumer.stop()
            withTimeout(5_000) { lifetime.join() }
        }

        assertTrue(lifetime.isCancelled)
        assertTrue(sqs.pendingReceive.isCancelled)
        assertTrue(sqs.pendingDelete.isCancelled)
        assertEquals(2, sqs.receiveCount.get())
    }

    private class ControlledSqsClient(private val messages: List<Message>) : SqsAsyncClient {
        val receiveCount = AtomicInteger()
        val pendingReceive = CompletableFuture<ReceiveMessageResponse>()
        val pendingDelete = CompletableFuture<DeleteMessageBatchResponse>()
        val pollingAgain = CompletableDeferred<Unit>()
        val deleting = CompletableDeferred<DeleteMessageBatchRequest>()

        override fun serviceName(): String = "sqs"

        override fun close() = Unit

        override fun receiveMessage(request: ReceiveMessageRequest): CompletableFuture<ReceiveMessageResponse> {
            if (receiveCount.incrementAndGet() == 1) {
                return CompletableFuture.completedFuture(ReceiveMessageResponse.builder().messages(messages).build())
            }
            pollingAgain.complete(Unit)
            return pendingReceive
        }

        override fun deleteMessageBatch(
            request: DeleteMessageBatchRequest,
        ): CompletableFuture<DeleteMessageBatchResponse> {
            deleting.complete(request)
            return pendingDelete
        }
    }
}
