package org.seekerwing.aws.sqsconsumer.sqs

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.seekerwing.aws.sqsconsumer.MessageProcessor
import org.seekerwing.aws.sqsconsumer.model.Queue
import org.seekerwing.aws.sqsconsumer.model.QueueContext
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchRequest
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchRequestEntry
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchResponse
import software.amazon.awssdk.services.sqs.model.Message
import java.util.concurrent.CompletableFuture

internal class MessageDeleterTest {

    @Test
    fun `duplicate logical IDs still produce distinct entries for each receipt handle`() = runBlocking {
        val requests = mutableListOf<DeleteMessageBatchRequest>()
        val response = DeleteMessageBatchResponse.builder().build()
        val sqs = object : SqsAsyncClient {
            override fun deleteMessageBatch(
                request: DeleteMessageBatchRequest,
            ): CompletableFuture<DeleteMessageBatchResponse> {
                requests.add(request)
                return CompletableFuture.completedFuture(response)
            }

            override fun serviceName() = "sqs"

            override fun close() = Unit
        }
        val queue = Queue(sqs, "queue-url", QueueContext(object : MessageProcessor {}))
        val messages = linkedSetOf("receipt-one", "receipt-two").map {
            Message.builder().messageId("duplicate").receiptHandle(it).build()
        }.toSet()

        assertEquals(response, queue.deleteMessages(messages))
        assertEquals("queue-url", requests.single().queueUrl())
        assertEquals(
            listOf(
                DeleteMessageBatchRequestEntry.builder().id("0").receiptHandle("receipt-one").build(),
                DeleteMessageBatchRequestEntry.builder().id("1").receiptHandle("receipt-two").build(),
            ),
            requests.single().entries(),
        )
    }
}
