package org.seekerwing.aws.sqsconsumer.configuration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

internal class ConsumerConfigurationTest {

    @Test
    fun getParallelism() {
        assertEquals(10, ConsumerConfiguration().parallelism)
        assertEquals(42, ConsumerConfiguration(42).parallelism)
    }

    @Test
    fun `consumer requires at least one worker`() {
        assertThrows(IllegalArgumentException::class.java) { ConsumerConfiguration(0) }
        assertThrows(IllegalArgumentException::class.java) { ConsumerConfiguration(-1) }
    }
}
