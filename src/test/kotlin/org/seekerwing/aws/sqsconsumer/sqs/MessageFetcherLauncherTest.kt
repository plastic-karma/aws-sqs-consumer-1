package org.seekerwing.aws.sqsconsumer.sqs

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.seekerwing.aws.sqsconsumer.MessageProcessor
import org.seekerwing.aws.sqsconsumer.configuration.MessageFetcherConfiguration
import org.seekerwing.aws.sqsconsumer.configuration.MessageProviderConfiguration
import org.seekerwing.aws.sqsconsumer.model.MessageEnvelope
import org.seekerwing.aws.sqsconsumer.model.Queue
import org.seekerwing.aws.sqsconsumer.model.QueueContext
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import software.amazon.awssdk.services.sqs.model.Message
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse
import java.util.concurrent.CompletableFuture

@OptIn(ExperimentalCoroutinesApi::class)
internal class MessageFetcherLauncherTest {

    @Test
    fun `fetcher hands off every chunk before its next poll`() = runTest {
        val messages = listOf(message("one"), message("two"), message("three"))
        val inFlight = CompletableFuture<ReceiveMessageResponse>()
        val sqs = scriptedClient(receiveResult(messages), inFlight)
        val channel = Channel<MessageEnvelope>()
        val fetcher = launchMessageFetcher(configuration(sqs, maxBatchSize = 2), channel)

        try {
            runCurrent()
            assertEquals(1, sqs.calls)
            assertEquals(messages.take(2).toSet(), channel.receive().messages)
            runCurrent()
            assertEquals(1, sqs.calls)
            assertEquals(setOf(messages.last()), channel.receive().messages)
            runCurrent()
            assertEquals(2, sqs.calls)
        } finally {
            fetcher.cancelAndJoin()
        }

        assertTrue(inFlight.isCancelled)
    }

    @Test
    fun `receive failures wait before retrying and empty responses repoll without delay`() = runTest {
        val failed = CompletableFuture<ReceiveMessageResponse>().apply {
            completeExceptionally(IllegalStateException("receive failed"))
        }
        val sqs = scriptedClient(failed, receiveResult(emptyList()), CompletableFuture())
        val channel = Channel<MessageEnvelope>()
        val fetcher = launchMessageFetcher(configuration(sqs), channel)

        try {
            runCurrent()
            assertEquals(1, sqs.calls)
            advanceTimeBy(POLL_RETRY_DELAY_MILLIS - 1)
            assertEquals(1, sqs.calls)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(3, sqs.calls)
            assertTrue(channel.tryReceive().isFailure)
        } finally {
            fetcher.cancelAndJoin()
        }
    }

    @Test
    fun `normal closure rejects the next handoff and stops the fetcher without another poll`() = runTest {
        val first = message("first")
        val sqs = scriptedClient(receiveResult(listOf(first, message("abandoned"))))
        val channel = Channel<MessageEnvelope>()
        val fetcher = launchMessageFetcher(configuration(sqs), channel)

        try {
            runCurrent()
            assertFalse(fetcher.isCompleted)
            channel.close()
            // Closing rejects new sends, but allows the already suspended send to finish.
            assertEquals(setOf(first), channel.receive().messages)
            runCurrent()
            assertTrue(fetcher.isCompleted)
            assertFalse(fetcher.isCancelled)
            assertEquals(1, sqs.calls)
        } finally {
            fetcher.cancelAndJoin()
        }
    }

    private fun configuration(sqs: SqsAsyncClient, maxBatchSize: Int = 1): MessageProviderConfiguration {
        val queue = Queue(sqs, "queue-url", QueueContext(object : MessageProcessor {}))
        return MessageProviderConfiguration(queue, MessageFetcherConfiguration(maxBatchSize = maxBatchSize))
    }

    private fun message(id: String) = Message.builder().messageId(id).receiptHandle(id).build()

    private fun receiveResult(messages: List<Message>) =
        CompletableFuture.completedFuture(ReceiveMessageResponse.builder().messages(messages).build())

    private fun scriptedClient(vararg receives: CompletableFuture<ReceiveMessageResponse>) =
        ScriptedSqsClient(receives.toList())

    private class ScriptedSqsClient(private val receives: List<CompletableFuture<ReceiveMessageResponse>>) :
        SqsAsyncClient {
        var calls = 0
            private set

        override fun receiveMessage(request: ReceiveMessageRequest) = receives[calls++]

        override fun serviceName() = "sqs"

        override fun close() = Unit
    }
}
