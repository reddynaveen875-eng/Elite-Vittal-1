package com.example.ttdpicker

import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

class BookingEngine(
    private val log: (String) -> Unit,
    private val onStateChanged: (BookingSnapshot) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    private var token = 0L
    private var snapshot = BookingSnapshot()

    fun currentSnapshot(): BookingSnapshot = snapshot
    fun isCancelled(): Boolean = cancelled.get()

    fun emergencyStop(reason: String = "Emergency stop triggered") {
        token++
        cancelled.set(true)
        handler.removeCallbacksAndMessages(null)
        update(BookingPhase.STOPPED, reason, active = false)
        log("ENGINE STOP: $reason")
    }

    fun resetForRun(phase: BookingPhase, detail: String): Long {
        token++
        cancelled.set(false)
        update(phase, detail, active = true, refreshAttempts = 0)
        return token
    }

    fun recordStaleRecovery() {
        snapshot = snapshot.copy(staleRecoveries = snapshot.staleRecoveries + 1)
        onStateChanged(snapshot)
    }

    fun recordRefreshAttempt(attempt: Int, detail: String) {
        update(BookingPhase.CALENDAR_REFRESH_RETRY, detail, active = true, refreshAttempts = attempt)
    }

    fun update(
        phase: BookingPhase,
        detail: String,
        active: Boolean = snapshot.active,
        refreshAttempts: Int = snapshot.refreshAttempts
    ) {
        snapshot = BookingSnapshot(
            phase = phase,
            detail = detail,
            refreshAttempts = refreshAttempts,
            staleRecoveries = snapshot.staleRecoveries,
            active = active
        )
        onStateChanged(snapshot)
    }

    fun armDropTime(
        runToken: Long,
        config: BookingConfig,
        onReady: () -> Unit,
        onStopped: (String) -> Unit
    ) {
        val raw = config.dropTime.trim()
        if (raw.isEmpty()) {
            onReady()
            return
        }
        val targetMs = parseTodayTargetMs(raw)
        if (targetMs == null) {
            log("ENGINE: invalid dropTime '$raw', launching immediately")
            onReady()
            return
        }

        val tick = object : Runnable {
            override fun run() {
                if (runToken != token || cancelled.get()) {
                    onStopped("Cancelled during drop-time wait")
                    return
                }
                val remMs = targetMs - System.currentTimeMillis()
                if (remMs > 0L) {
                    val remSec = (remMs / 1000L) + 1L
                    update(
                        BookingPhase.WAITING_DROP_TIME,
                        "Armed for $raw (T-${remSec}s, ${if (config.isFreeQuota()) "Free" else "Paid"})"
                    )
                    handler.postDelayed(this, minOf(350L, maxOf(40L, remMs)))
                    return
                }

                val staggerMs = Random.nextLong(2000L, 5001L)
                update(
                    BookingPhase.WAITING_DROP_TIME,
                    "Drop active — stagger ${staggerMs / 1000.0}s"
                )
                handler.postDelayed({
                    if (runToken != token || cancelled.get()) {
                        onStopped("Cancelled during drop stagger")
                    } else {
                        onReady()
                    }
                }, staggerMs)
            }
        }
        handler.post(tick)
    }

    private fun parseTodayTargetMs(raw: String): Long? {
        val match = Regex("^(\\d{1,2}):(\\d{2}(?::\\d{2})?)$").find(raw) ?: return null
        val hh = match.groupValues[1].toInt()
        val mm = match.groupValues[2].toInt()
        val ss = match.groupValues[3].toIntOrNull() ?: 0
        if (hh !in 0..23 || mm !in 0..59 || ss !in 0..59) return null

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hh)
            set(Calendar.MINUTE, mm)
            set(Calendar.SECOND, ss)
            set(Calendar.MILLISECOND, 0)
        }
        val now = System.currentTimeMillis()
        if (cal.timeInMillis < now - 6L * 3600L * 1000L) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    fun formatStamp(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
}
