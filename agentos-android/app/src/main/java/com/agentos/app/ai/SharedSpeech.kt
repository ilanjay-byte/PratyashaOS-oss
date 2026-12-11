package com.agentos.app.ai

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * One Piper voice for the app's foreground speech — spoken replies, the browser's "read this
 * page", and answers spoken sentence by sentence while they're written — played strictly in the
 * order requested, never over each other. [enqueue] adds without waiting (keeps order from a
 * non-suspending callback); [speak] waits for its own utterance, and cancelling it stops that
 * utterance at once (AudioPlayback's delay is cancellable and releases the track).
 */
object SharedSpeech {
    private class Item(val text: String, val done: CompletableDeferred<Unit>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queue = Channel<Item>(Channel.UNLIMITED)
    @Volatile private var speaker: PiperSpeaker? = null
    @Volatile private var current: Pair<Item, Job>? = null

    init {
        scope.launch {
            for (item in queue) {
                if (item.done.isCompleted) continue // cancelled while waiting
                val s = speaker ?: continue
                val job = scope.launch { runCatching { s.speak(item.text) } }
                current = item to job
                job.join()
                current = null
                item.done.complete(Unit)
            }
        }
    }

    /** Queues [text] and returns at once; the returned value completes when it has been spoken. */
    fun enqueue(context: Context, text: String): CompletableDeferred<Unit> {
        val done = CompletableDeferred<Unit>()
        if (text.isBlank()) return done.also { it.complete(Unit) }
        if (speaker == null) synchronized(this) { if (speaker == null) speaker = PiperSpeaker(context.applicationContext) }
        queue.trySend(Item(text, done))
        return done
    }

    suspend fun speak(context: Context, text: String) {
        val done = enqueue(context, text)
        try {
            done.await()
        } catch (e: CancellationException) {
            done.cancel()
            current?.let { (item, job) -> if (item.done === done) job.cancel() }
            throw e
        }
    }
}
