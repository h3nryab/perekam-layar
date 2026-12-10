package com.perekamlayar.app

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArraySet

/** Status perekaman yang dibagikan antara RecorderService dan MainActivity. */
object RecorderState {

    enum class Status { IDLE, COUNTDOWN, RECORDING, PAUSED }

    @Volatile
    var status: Status = Status.IDLE
        private set

    private var startedAt = 0L
    private var accumulated = 0L
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    /** Lama rekaman (tanpa waktu jeda) dalam milidetik. */
    fun elapsedMs(): Long = when (status) {
        Status.RECORDING -> SystemClock.elapsedRealtime() - startedAt
        Status.PAUSED -> accumulated
        else -> 0L
    }

    fun onCountdown() {
        accumulated = 0L
        set(Status.COUNTDOWN)
    }

    fun onStarted() {
        accumulated = 0L
        startedAt = SystemClock.elapsedRealtime()
        set(Status.RECORDING)
    }

    fun onPaused() {
        accumulated = SystemClock.elapsedRealtime() - startedAt
        set(Status.PAUSED)
    }

    fun onResumed() {
        startedAt = SystemClock.elapsedRealtime() - accumulated
        set(Status.RECORDING)
    }

    fun onIdle() {
        accumulated = 0L
        set(Status.IDLE)
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun set(newStatus: Status) {
        status = newStatus
        main.post { listeners.forEach { it() } }
    }
}
