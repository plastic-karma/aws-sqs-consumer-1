package org.seekerwing.aws.sqsconsumer.configuration

import org.seekerwing.aws.sqsconsumer.model.Queue
import org.seekerwing.aws.sqsconsumer.sqs.fetchMessage

/**
 * [MessageProviderConfiguration] configures polling for a [Queue].
 *
 * [queue] supplies messages to its configured processor.
 * [messageFetcherConfiguration] controls the requests sent by [fetchMessage].
 * [parallelism] is the number of concurrent pollers for this queue. It must be positive.
 */
data class MessageProviderConfiguration(
    val queue: Queue,
    val messageFetcherConfiguration: MessageFetcherConfiguration = MessageFetcherConfiguration(),
    val parallelism: Int = 1,
) {
    init {
        require(parallelism > 0) { "Provider parallelism must be positive" }
    }
}
