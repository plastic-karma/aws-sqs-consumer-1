package org.seekerwing.aws.sqsconsumer.sqs

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.seekerwing.aws.sqsconsumer.MessageProcessor
import org.seekerwing.aws.sqsconsumer.configuration.MessageFetcherConfiguration
import org.seekerwing.aws.sqsconsumer.model.Queue
import org.seekerwing.aws.sqsconsumer.model.QueueContext
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import software.amazon.awssdk.services.sqs.model.Message
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse
import java.util.concurrent.CompletableFuture

internal class MessageFetcherTest {

    val sqsAsyncClient: SqsAsyncClient = mock()

    @Test
    @DisplayName("validate that fetchMessage invokes SQS receiveMessage")
    fun fetchMessage() = runTest {
        val receiveMessageRequest: ReceiveMessageRequest = ReceiveMessageRequest
            .builder()
            .queueUrl(QUEUE_URL)
            .maxNumberOfMessages(10)
            .waitTimeSeconds(20)
            .visibilityTimeout(30)
            .build()
        val message: Message = Message
            .builder()
            .body("HelloWorld")
            .build()

        whenever(sqsAsyncClient.receiveMessage(receiveMessageRequest))
            .thenReturn(
                CompletableFuture.completedFuture(
                    ReceiveMessageResponse
                        .builder()
                        .messages(message)
                        .build(),
                ),
            )

        val messageProcessor = object : MessageProcessor {
            override suspend fun processMessage(message: Message) {
                println("$message")
            }
        }
        val queueContext = QueueContext(messageProcessor)
        val queue = Queue(sqsAsyncClient, QUEUE_URL, queueContext)
        val receiveMessage = queue.fetchMessage(MessageFetcherConfiguration())

        assertEquals(queueContext, queue.queueContext)
        assertEquals(listOf(message), receiveMessage)
        verify(sqsAsyncClient, times(1)).receiveMessage(receiveMessageRequest)
    }

    companion object {
        const val QUEUE_URL = "QUEUE_URL"
    }
}
