package org.seekerwing.aws.sqsconsumer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.seekerwing.aws.sqsconsumer.configuration.ConsumerConfiguration
import org.seekerwing.aws.sqsconsumer.messageprovider.MessageProvider
import org.seekerwing.aws.sqsconsumer.model.MessageEnvelope
import java.util.concurrent.atomic.AtomicInteger

@Timeout(10)
internal class SqsQueueConsumerTest {

    @Test
    fun `concurrent starts share one pipeline and a finished pipeline is not restarted`() = runBlocking {
        val provider = FiniteProvider()
        val consumer = queueConsumer(provider)
        val runs = withContext(Dispatchers.Default) {
            List(20) { async { consumer.start() } }.awaitAll()
        }

        val run = runs.first()
        runs.forEach { assertSame(run, it) }
        run.join()
        assertFalse(run.isCancelled)
        assertEquals(1, provider.starts.get())
        assertSame(run, consumer.start())
        assertEquals(1, provider.starts.get())
    }

    @Test
    fun `stop before start is terminal`() = runBlocking {
        val provider = FiniteProvider()
        val consumer = queueConsumer(provider)
        consumer.stop()
        consumer.stop()

        val run = consumer.start()
        run.join()
        assertTrue(run.isCancelled)
        assertSame(run, consumer.start())
        assertEquals(0, provider.starts.get())
    }

    @Test
    fun `stop cancels the provider and join waits for cleanup`() = runBlocking {
        val provider = BlockingProvider()
        val consumer = queueConsumer(provider)
        val run = consumer.start()

        try {
            withTimeout(5_000) { provider.started.await() }
            assertFalse(run.isCompleted)
            consumer.stop()
            withTimeout(5_000) { provider.cleaningUp.await() }
            assertTrue(run.isCancelled)
            assertFalse(run.isCompleted)
            assertSame(run, consumer.start())
        } finally {
            provider.releaseCleanup.complete(Unit)
            consumer.stop()
            run.join()
        }

        assertTrue(run.isCompleted)
    }

    @Test
    fun `cancelling the returned run cancels the provider`() = runBlocking {
        val provider = BlockingProvider()
        val consumer = queueConsumer(provider)
        val run = consumer.start()

        try {
            withTimeout(5_000) { provider.started.await() }
            run.cancel()
            withTimeout(5_000) { provider.cleaningUp.await() }
        } finally {
            provider.releaseCleanup.complete(Unit)
            consumer.stop()
            run.join()
        }

        assertTrue(run.isCancelled)
        assertSame(run, consumer.start())
    }

    private fun queueConsumer(provider: MessageProvider) =
        SqsQueueConsumer(provider, MessageConsumer(ConsumerConfiguration(parallelism = 1)))

    private class FiniteProvider : MessageProvider {
        val starts = AtomicInteger()

        override fun provideMessages(coroutineScope: CoroutineScope): ReceiveChannel<MessageEnvelope> {
            starts.incrementAndGet()
            return Channel<MessageEnvelope>().apply { close() }
        }
    }

    private class BlockingProvider : MessageProvider {
        val started = CompletableDeferred<Unit>()
        val cleaningUp = CompletableDeferred<Unit>()
        val releaseCleanup = CompletableDeferred<Unit>()

        override fun provideMessages(coroutineScope: CoroutineScope): ReceiveChannel<MessageEnvelope> {
            val channel = Channel<MessageEnvelope>()
            coroutineScope.launch {
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        cleaningUp.complete(Unit)
                        releaseCleanup.await()
                        channel.close()
                    }
                }
            }
            return channel
        }
    }
}
