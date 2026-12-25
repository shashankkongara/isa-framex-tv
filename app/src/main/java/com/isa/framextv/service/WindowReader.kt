package com.isa.framextv.service

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.isa.framextv.core.PictureRect
import com.isa.framextv.sense.SurfaceFinder

/**
 * Asks about the windows and views on screen from a thread of its own.
 *
 * Android passes most of these questions on to the app in front, whose main thread has to answer
 * them. An app that is busy, because it is just starting for example, can take seconds. The
 * remote's buttons go through this app's main thread, so waiting there would hold them up.
 *
 * [start], [stop], [front] and [video] are for the main thread, and every answer comes there.
 */
internal class WindowReader(private val finder: SurfaceFinder, private val main: Handler) {

    private var thread: HandlerThread? = null
    private var worker: Handler? = null

    /** Goes up with every [start] and [stop], so an answer asked for earlier is dropped. */
    private var epoch = 0

    private var frontAsked = false
    private var frontAgain: ((String?) -> Unit)? = null
    private var videoAsked = false

    /** Gets ready to ask. Does nothing when already started. */
    fun start() {
        if (thread != null) return
        epoch++
        val t = HandlerThread("framex-windows")
        t.start()
        thread = t
        worker = Handler(t.looper)
    }

    /** Stops asking. An answer that is still on its way never arrives. */
    fun stop() {
        epoch++
        worker?.removeCallbacksAndMessages(null)
        thread?.quitSafely()
        thread = null
        worker = null
        frontAsked = false
        frontAgain = null
        videoAsked = false
    }

    /**
     * Asks which app is in front. A question that comes while one is out is asked again once that
     * one is answered, because the windows may have changed in between.
     */
    fun front(onAnswer: (String?) -> Unit) {
        if (frontAsked) {
            frontAgain = onAnswer
            return
        }
        frontAsked = ask({ finder.frontPackage() }) { seen ->
            frontAsked = false
            onAnswer(seen)
            val again = frontAgain
            frontAgain = null
            if (again != null) front(again)
        }
    }

    /** Asks where the video view of the app in front is. Skipped while the last such question is out. */
    fun video(onAnswer: (PictureRect?) -> Unit) {
        if (videoAsked) return
        videoAsked = ask({ finder.videoRect() }) { seen ->
            videoAsked = false
            onAnswer(seen)
        }
    }

    /** Runs [question] on the thread and hands what it gives to [onAnswer]. False when not started. */
    private fun <T> ask(question: () -> T?, onAnswer: (T?) -> Unit): Boolean {
        val asked = epoch
        return worker?.post {
            val answer = try {
                question()
            } catch (t: Throwable) {
                Log.w(TAG, "a question about the screen failed", t)
                null
            }
            main.post { if (asked == epoch) onAnswer(answer) }
        } ?: false
    }

    private companion object {
        const val TAG = "FrameX"
    }
}
