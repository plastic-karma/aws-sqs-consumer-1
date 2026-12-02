package org.seekerwing.aws.sqsconsumer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.apache.logging.log4j.kotlin.Logging
import org.seekerwing.aws.sqsconsumer.configuration.ConsumerConfiguration
import org.seekerwing.aws.sqsconsumer.model.MessageEnvelope
import org.seekerwing.aws.sqsconsumer.model.Queue
import org.seekerwing.aws.sqsconsumer.sqs.deleteMessages
import software.amazon.awssdk.services.sqs.model.BatchResultErrorEntry
import software.amazon.awssdk.services.sqs.model.Message

/**
 * Starts [ConsumerConfiguration.parallelism] workers on the provider's channel. Each worker processes batches
 * and asks SQS to delete only the messages the processor reported as successful.
 */
internal class MessageConsumer(private val configuration: ConsumerConfiguration) {

    fun launchConsumer(coroutineScope: CoroutineScope, channel: ReceiveChannel<MessageEnvelope>) {
        repeat(configuration.parallelism) { launchSingleConsumer(coroutineScope, channel) }
    }

    private fun launchSingleConsumer(coroutineScope: CoroutineScope, channel: ReceiveChannel<MessageEnvelope>) =
        coroutineScope.launch {
            for (envelope in channel) {
                reportOutcome(envelope.sourceQueue.queueUrl, consumeBatch(envelope))
            }
        }

    private fun reportOutcome(queueUrl: String, outcome: BatchOutcome) = when (outcome) {
        BatchOutcome.NothingToAcknowledge, BatchOutcome.DeleteReportedSuccess -> {
            // Expected outcome. Return to the channel without reporting an error.
        }

        is BatchOutcome.ProcessingFailed -> {
            logger.error("Processing failed for $queueUrl", outcome.cause)
        }

        is BatchOutcome.DeleteRequestFailed -> {
            logger.error("SQS delete outcome unknown for $queueUrl", outcome.cause)
        }

        is BatchOutcome.DeleteEntriesRejected -> {
            val entries = outcome.failures.joinToString { "${it.id()}=${it.code()}" }
            logger.warn("SQS rejected delete entries for $queueUrl: $entries")
        }
    }

    companion object : Logging
}

internal suspend fun consumeBatch(envelope: MessageEnvelope): BatchOutcome {
    currentCoroutineContext().ensureActive()
    val (messages, queue) = envelope
    val failed = try {
        queue.queueContext.messageProcessor.processMessages(messages)
    } catch (failure: Exception) {
        // A processor's own timeout is a batch failure. Only cancellation of this worker stops the worker.
        currentCoroutineContext().ensureActive()
        return BatchOutcome.ProcessingFailed(failure)
    }

    val processed = messages - failed
    return if (processed.isEmpty()) {
        BatchOutcome.NothingToAcknowledge
    } else {
        acknowledgeBatch(queue, processed)
    }
}

private suspend fun acknowledgeBatch(queue: Queue, processed: Set<Message>): BatchOutcome {
    currentCoroutineContext().ensureActive()
    val failures = try {
        queue.deleteMessages(processed).failed()
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        return BatchOutcome.DeleteRequestFailed(failure)
    }
    return if (failures.isEmpty()) {
        BatchOutcome.DeleteReportedSuccess
    } else {
        BatchOutcome.DeleteEntriesRejected(failures)
    }
}

internal sealed class BatchOutcome {
    object NothingToAcknowledge : BatchOutcome()
    data class ProcessingFailed(val cause: Exception) : BatchOutcome()
    object DeleteReportedSuccess : BatchOutcome()
    data class DeleteRequestFailed(val cause: Exception) : BatchOutcome()
    data class DeleteEntriesRejected(val failures: List<BatchResultErrorEntry>) : BatchOutcome()
}
