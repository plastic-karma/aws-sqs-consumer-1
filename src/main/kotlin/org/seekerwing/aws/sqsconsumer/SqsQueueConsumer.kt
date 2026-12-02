package org.seekerwing.aws.sqsconsumer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.seekerwing.aws.sqsconsumer.messageprovider.MessageProvider

/**
 * Amazon SQS based implementation of [QueueConsumer].
 */
internal class SqsQueueConsumer(provider: MessageProvider, consumer: MessageConsumer) : QueueConsumer {

    // The Job owns the lifecycle: New -> Active -> Completed, or Cancelling -> Cancelled.
    // Both sides of the channel are children, so completion includes their cleanup.
    private val pipeline = CoroutineScope(Dispatchers.IO).launch(start = CoroutineStart.LAZY) {
        val messageChannel = provider.provideMessages(this)
        consumer.launchConsumer(this, messageChannel)
    }

    override fun start() = pipeline.also { it.start() }

    override fun stop() {
        pipeline.cancel()
    }
}
