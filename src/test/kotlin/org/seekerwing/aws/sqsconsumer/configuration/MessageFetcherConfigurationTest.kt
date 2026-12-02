package org.seekerwing.aws.sqsconsumer.configuration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

internal class MessageFetcherConfigurationTest {

    @Test
    fun `defaults and valid overrides are retained`() {
        assertEquals(10, MessageFetcherConfiguration().maximumNumberOfMessages)
        assertEquals(20, MessageFetcherConfiguration().waitTimeSeconds)
        assertEquals(30, MessageFetcherConfiguration().visibilityTimeoutSeconds)
        assertEquals(1, MessageFetcherConfiguration().maxBatchSize)

        val configuration = MessageFetcherConfiguration(1, 0, 43_200, 2)
        assertEquals(1, configuration.maximumNumberOfMessages)
        assertEquals(0, configuration.waitTimeSeconds)
        assertEquals(43_200, configuration.visibilityTimeoutSeconds)
        assertEquals(2, configuration.maxBatchSize)
    }

    @Test
    fun `invalid SQS ranges and batch sizes are rejected at construction`() {
        assertThrows(IllegalArgumentException::class.java) { MessageFetcherConfiguration(maximumNumberOfMessages = 0) }
        assertThrows(IllegalArgumentException::class.java) { MessageFetcherConfiguration(maximumNumberOfMessages = 11) }
        assertThrows(IllegalArgumentException::class.java) { MessageFetcherConfiguration(waitTimeSeconds = -1) }
        assertThrows(IllegalArgumentException::class.java) { MessageFetcherConfiguration(waitTimeSeconds = 21) }
        assertThrows(IllegalArgumentException::class.java) {
            MessageFetcherConfiguration(visibilityTimeoutSeconds = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MessageFetcherConfiguration(visibilityTimeoutSeconds = 43_201)
        }
        assertThrows(IllegalArgumentException::class.java) { MessageFetcherConfiguration(maxBatchSize = 0) }
        assertThrows(IllegalArgumentException::class.java) { MessageFetcherConfiguration(maxBatchSize = -1) }
    }
}
