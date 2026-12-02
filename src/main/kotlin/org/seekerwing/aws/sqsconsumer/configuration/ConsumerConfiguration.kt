package org.seekerwing.aws.sqsconsumer.configuration

/**
 * [ConsumerConfiguration] defines how many consumer coroutines to run.
 *
 * [parallelism] is the number of concurrent batch processors. It must be positive.
 */
data class ConsumerConfiguration(val parallelism: Int = 10) {
    init {
        require(parallelism > 0) { "Consumer parallelism must be positive" }
    }
}
