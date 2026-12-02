package org.seekerwing.aws.sqsconsumer.builder

import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Test
import org.seekerwing.aws.sqsconsumer.configuration.MessageProviderConfiguration
import org.seekerwing.aws.sqsconsumer.model.Queue

internal class QueueConsumerBuilderTest {
    private val queue: Queue = mockk()
    private val providerConfiguration = MessageProviderConfiguration(queue)

    @Test
    fun singleQueueBuilderCreatesIndependentConsumers() {
        val builder = SingleQueueConsumerBuilder(providerConfiguration)

        val first = builder.build()
        val second = builder.build()

        assertNotSame(first, second)
        first.stop()
        second.stop()
    }

    @Test
    fun multipleQueueBuilderCreatesIndependentConsumers() {
        val secondQueue: Queue = mockk()
        val builder =
            MultipleQueueConsumerBuilder(setOf(providerConfiguration, MessageProviderConfiguration(secondQueue)))

        val first = builder.build()
        val second = builder.build()

        assertNotSame(first, second)
        first.stop()
        second.stop()
    }
}
