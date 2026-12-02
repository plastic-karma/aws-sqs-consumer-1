package org.seekerwing.aws.sqsconsumer.configuration

import org.seekerwing.aws.sqsconsumer.model.Queue
import org.seekerwing.aws.sqsconsumer.sqs.fetchMessage

/**
 * [MessageProviderConfiguration] provides configuration options for
 * the message provider.
 *
 * [queue] specifies which [Queue] supplies messages to the
 * [MessageProcessor][org.seekerwing.aws.sqsconsumer.MessageProcessor].
 *
 * [messageFetcherConfiguration] defines [MessageProviderConfiguration] to be provide configuration values for
 * [fetchMessage] to fetch messages
 * from the [Queue].
 *
 * [parallelism] defines the number of coroutines/parallel executors that will be spun up to
 * [fetchMessage] from the provided
 * [Queue].
 */
data class MessageProviderConfiguration(
    val queue: Queue,
    val messageFetcherConfiguration: MessageFetcherConfiguration = MessageFetcherConfiguration(),
    val parallelism: Int = 1,
)
