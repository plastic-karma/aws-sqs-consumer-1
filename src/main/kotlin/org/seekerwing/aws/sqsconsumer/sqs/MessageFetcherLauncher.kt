package org.seekerwing.aws.sqsconsumer.sqs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.apache.logging.log4j.kotlin.logger
import org.seekerwing.aws.sqsconsumer.configuration.MessageProviderConfiguration
import org.seekerwing.aws.sqsconsumer.model.MessageEnvelope
import software.amazon.awssdk.services.sqs.model.Message

internal const val POLL_RETRY_DELAY_MILLIS = 1_000L

internal fun CoroutineScope.launchMessageFetcher(
    configuration: MessageProviderConfiguration,
    channel: SendChannel<MessageEnvelope>,
) = launch {
    while (isActive) {
        when (val result = configuration.poll()) {
            PollResult.Empty -> {
                // An empty response is successful. Await the next long poll immediately.
            }

            is PollResult.Received -> {
                if (configuration.handoff(result.messages, channel) == HandoffOutcome.CHANNEL_CLOSED) {
                    return@launch
                }
            }

            is PollResult.ReceiveFailed -> {
                logger().error("SQS receive failed for ${configuration.queue.queueUrl}", result.cause)
                delay(POLL_RETRY_DELAY_MILLIS)
            }
        }
    }
}

private suspend fun MessageProviderConfiguration.poll(): PollResult = try {
    val messages = queue.fetchMessage(messageFetcherConfiguration)
    if (messages.isEmpty()) {
        PollResult.Empty
    } else {
        PollResult.Received(messages)
    }
} catch (failure: Exception) {
    // A cancelled SQS future is a retryable receive failure unless our own job was cancelled.
    currentCoroutineContext().ensureActive()
    PollResult.ReceiveFailed(failure)
}

private suspend fun MessageProviderConfiguration.handoff(
    messages: List<Message>,
    channel: SendChannel<MessageEnvelope>,
) = try {
    messages.chunked(messageFetcherConfiguration.maxBatchSize).forEach { batch ->
        currentCoroutineContext().ensureActive()
        channel.send(MessageEnvelope(batch.toSet(), queue))
    }
    HandoffOutcome.DELIVERED
} catch (_: ClosedSendChannelException) {
    // The destination stopped normally. Never poll again for a closed destination.
    HandoffOutcome.CHANNEL_CLOSED
}

private sealed class PollResult {
    object Empty : PollResult()
    data class Received(val messages: List<Message>) : PollResult()
    data class ReceiveFailed(val cause: Exception) : PollResult()
}

private enum class HandoffOutcome { DELIVERED, CHANNEL_CLOSED }
