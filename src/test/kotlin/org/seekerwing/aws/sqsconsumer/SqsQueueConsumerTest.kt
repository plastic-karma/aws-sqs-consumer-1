package org.seekerwing.aws.sqsconsumer

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.seekerwing.aws.sqsconsumer.messageprovider.MessageProvider
import org.seekerwing.aws.sqsconsumer.model.MessageEnvelope

internal class SqsQueueConsumerTest {

    val receiveChannel: ReceiveChannel<MessageEnvelope> = mockk()
    val messageConsumer: MessageConsumer = mockk()
    val messageProvider: MessageProvider = mockk()

    @Test
    @DisplayName("Start supplies the provider channel to the message consumer")
    fun start() = runTest {
        val sqsQueueConsumer = SqsQueueConsumer(messageProvider, messageConsumer)

        coEvery { messageProvider.provideMessages(any<CoroutineScope>()) } returns receiveChannel
        coEvery { messageConsumer.launchConsumer(any<CoroutineScope>(), eq(receiveChannel)) } returns Unit

        val job = sqsQueueConsumer.start()
        job.join()
        sqsQueueConsumer.stop()

        coVerify(exactly = 1) { messageProvider.provideMessages(any<CoroutineScope>()) }
        coVerify(exactly = 1) { messageConsumer.launchConsumer(any<CoroutineScope>(), eq(receiveChannel)) }
    }
}
