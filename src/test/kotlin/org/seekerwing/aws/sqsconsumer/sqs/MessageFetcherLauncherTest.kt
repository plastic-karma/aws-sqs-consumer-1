package org.seekerwing.aws.sqsconsumer.sqs

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.seekerwing.aws.sqsconsumer.configuration.MessageFetcherConfiguration
import org.seekerwing.aws.sqsconsumer.configuration.MessageProviderConfiguration
import org.seekerwing.aws.sqsconsumer.model.MessageEnvelope
import org.seekerwing.aws.sqsconsumer.model.Queue
import software.amazon.awssdk.services.sqs.model.Message

internal class MessageFetcherLauncherTest {

    val queue: Queue = mockk()
    val channel: SendChannel<MessageEnvelope> = mockk(relaxUnitFun = true)

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    @DisplayName("Keep fetching after an exception and send each received message")
    fun launchMessageFetcher() = runTest {
        val fetcherConfiguration = MessageFetcherConfiguration()
        val providerConfiguration = MessageProviderConfiguration(queue, fetcherConfiguration)

        mockkStatic("org.seekerwing.aws.sqsconsumer.sqs.MessageFetcherKt")

        val responses = listOf(
            Result.success(listOf(Message.builder().body("M1").build())),
            Result.success(listOf(Message.builder().body("M2").build())),
            Result.failure(IllegalStateException("Receive failed")),
            Result.success(listOf(Message.builder().body("M3").build())),
            Result.success(listOf(Message.builder().body("M4").build())),
        ).iterator()
        coEvery { queue.fetchMessage(fetcherConfiguration) } coAnswers {
            if (responses.hasNext()) {
                responses.next().getOrThrow()
            } else {
                awaitCancellation()
            }
        }

        val messageFetcher = launchMessageFetcher(providerConfiguration, channel)
        runCurrent()
        messageFetcher.cancelAndJoin()

        coVerify { channel.send(MessageEnvelope(setOf(Message.builder().body("M1").build()), queue)) }
        coVerify { channel.send(MessageEnvelope(setOf(Message.builder().body("M2").build()), queue)) }
        coVerify { channel.send(MessageEnvelope(setOf(Message.builder().body("M3").build()), queue)) }
        coVerify { channel.send(MessageEnvelope(setOf(Message.builder().body("M4").build()), queue)) }
    }
}
