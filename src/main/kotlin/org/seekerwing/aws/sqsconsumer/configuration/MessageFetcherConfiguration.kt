package org.seekerwing.aws.sqsconsumer.configuration

import org.seekerwing.aws.sqsconsumer.sqs.fetchMessage

private const val SQS_MAX_MESSAGES = 10
private const val SQS_MAX_WAIT_SECONDS = 20
private const val SQS_MAX_VISIBILITY = 43_200

/**
 * [MessageFetcherConfiguration] provides configuration options for [fetchMessage].
 *
 * [maximumNumberOfMessages] indicates how many messages should be fetched from the queue in a single request;
 * valid values: 1 to 10; default value: 10.
 *
 * [waitTimeSeconds] indicates duration (in seconds) for which the call waits for a message to arrive in the queue
 * before returning. If a message is available, the call returns sooner than [waitTimeSeconds]. If no messages are
 * available and the wait time expires, the call returns successfully with an empty list of messages. It is recommended
 * that the value be set to the maximum possible value to reduces costs when there are no messages present in the queue;
 * valid values: 0 to 20; default value: 20.
 *
 * [visibilityTimeoutSeconds] indicates duration (in seconds) that the message is hidden from subsequent fetch requests
 * after being fetched;
 * valid values: 0 to 43200; default value: 30.
 *
 * [maxBatchSize] indicates the number of messages that are handled in batch.
 * valid values: > 0. default value 1.
 */
data class MessageFetcherConfiguration(
    val maximumNumberOfMessages: Int = SQS_MAX_MESSAGES,
    val waitTimeSeconds: Int = SQS_MAX_WAIT_SECONDS,
    val visibilityTimeoutSeconds: Int = 30,
    val maxBatchSize: Int = 1,
) {
    init {
        require(maximumNumberOfMessages in 1..SQS_MAX_MESSAGES) {
            "maximumNumberOfMessages must be in 1..$SQS_MAX_MESSAGES"
        }
        require(waitTimeSeconds in 0..SQS_MAX_WAIT_SECONDS) { "waitTimeSeconds must be in 0..$SQS_MAX_WAIT_SECONDS" }
        require(visibilityTimeoutSeconds in 0..SQS_MAX_VISIBILITY) {
            "visibilityTimeoutSeconds must be in 0..$SQS_MAX_VISIBILITY"
        }
        require(maxBatchSize > 0) { "maxBatchSize must be positive" }
    }
}
