package com.yoga.intervals

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Отсчёт живёт в сервисе переднего плана, а не в экране.
 *
 * Зачем сервис. Практика идёт 20-60 минут, телефон лежит в стороне, экран гаснет.
 * Обычный таймер внутри Activity Android усыпит. Сервис переднего плана с уведомлением
 * система не трогает, а частичный wake lock не даёт заснуть процессору — поэтому сигнал
 * звучит вовремя даже с погасшим экраном.
 *
 * Точность. Момент каждого удара считается от АБСОЛЮТНОГО старта
 * (startAt + prep + k * interval), а не прибавлением интервала к предыдущему: дрейф
 * равен нулю по построению.
 *
 * Ловушка, которую это порождает. Handler.postDelayed отсчитывает по uptimeMillis —
 * эти часы ЗАМИРАЮТ, пока процессор спит, а расписание построено на elapsedRealtime,
 * которые идут всегда. Если wake lock снимет энергоменеджер прошивки, наивный код
 * проснётся с просроченными дедлайнами и выдаст залп ударов подряд. Поэтому таймер
 * взводится короткими шагами и на каждом сверяется с монотонными часами, а пропущенные
 * интервалы догоняются счётчиком молча.
 */
class TimerService : Service() {

    companion object {
        const val ACTION_START = "com.yoga.intervals.START"
        const val ACTION_STOP = "com.yoga.intervals.STOP"
        const val EXTRA_INTERVAL = "interval"
        const val EXTRA_PREP = "prep"

        private const val CHANNEL_ID = "practice"
        private const val NOTIFICATION_ID = 1
        private const val WAKE_MS = 4L * 60 * 60 * 1000      // потолок одного захвата
        private const val STEP_MS = 1000L                    // шаг самопроверки таймера
    }

    inner class LocalBinder : Binder() {
        val service: TimerService get() = this@TimerService
    }

    private val binder = LocalBinder()
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    private var startAt = 0L                 // монотонные часы: не зависят от перевода времени
    private var intervalMs = 30_000L
    private var prepMs = 10_000L

    var isRunning = false
        private set

    /** Сколько ударов прозвучало. После первого удара идёт круг 1. */
    var bells = 0
        private set

    /** Экран подписывается сюда, чтобы отреагировать на удар. */
    var onTick: (() -> Unit)? = null

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        createChannel()
        Bell.warmUp()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // перезапуск системой без интента: поднимать практику вслепую нельзя
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_STOP -> {
                stopPractice()
                stopSelf()
            }
            ACTION_START -> {
                val interval = intent.getIntExtra(EXTRA_INTERVAL, 30)
                val prep = intent.getIntExtra(EXTRA_PREP, 10)
                // уведомление обязано появиться в течение 5 секунд после
                // startForegroundService — показываем ДО остальной подготовки
                intervalMs = interval * 1000L
                prepMs = prep * 1000L
                startForeground(NOTIFICATION_ID, buildNotification())
                startPractice(interval, prep)
            }
        }
        return START_NOT_STICKY
    }

    fun startPractice(intervalSec: Int, prepSec: Int) {
        if (isRunning) return
        intervalMs = intervalSec * 1000L
        prepMs = prepSec * 1000L
        startAt = SystemClock.elapsedRealtime()
        bells = 0
        isRunning = true
        acquireWakeLock()
        updateNotification()
        scheduleNext()
    }

    fun stopPractice() {
        if (!isRunning) return
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    /** Абсолютный момент удара номер k (k = 0 — первый, сразу после подготовки). */
    private fun bellTime(k: Int): Long = startAt + prepMs + k * intervalMs

    private val strike = Runnable {
        if (!isRunning) return@Runnable
        if (SystemClock.elapsedRealtime() < bellTime(bells) - 20L) {
            scheduleNext()                         // ещё рано: просто перевзвести
            return@Runnable
        }
        // звук и вибрация не должны ронять сервис: одна тихая осечка лучше
        // оборванной практики
        try {
            Bell.strike()
            vibrate()
        } catch (t: Throwable) {
        }
        bells++
        try {
            updateNotification()
            onTick?.invoke()
        } catch (t: Throwable) {
        }
        wakeLock?.let { if (!it.isHeld) it.acquire(WAKE_MS) }   // продлить на длинной практике
        scheduleNext()
    }

    private fun scheduleNext() {
        if (!isRunning) return
        val now = SystemClock.elapsedRealtime()
        // проспали дольше интервала — догоняем счётчик молча, без залпа ударов
        if (intervalMs > 0) {
            val overdue = now - bellTime(bells)
            if (overdue >= intervalMs) bells += (overdue / intervalMs).toInt()
        }
        val delay = (bellTime(bells) - now).coerceAtLeast(0L)
        handler.postDelayed(strike, delay.coerceAtMost(STEP_MS))
    }

    // ── состояние для экрана ─────────────────────────────────────────────────

    private fun inPrepInternal(): Boolean = bells == 0 && prepMs > 0

    fun inPrep(): Boolean = isRunning && inPrepInternal()

    /** Остаток до следующего удара, секунды. */
    fun remainingSec(): Int {
        if (!isRunning) return 0
        val left = bellTime(bells) - SystemClock.elapsedRealtime()
        return ceil(left / 1000.0).toInt().coerceAtLeast(0)
    }

    /** Доля пройденного отрезка 0..1 — для дуги. */
    fun progress(): Float {
        if (!isRunning) return 0f
        val span = if (inPrepInternal()) prepMs else intervalMs
        if (span <= 0L) return 0f
        val left = bellTime(bells) - SystemClock.elapsedRealtime()
        return ((span - left).toFloat() / span).coerceIn(0f, 1f)
    }

    fun elapsedSec(): Int =
        if (!isRunning) 0
        else floor((SystemClock.elapsedRealtime() - startAt) / 1000.0).toInt()

    fun intervalSec(): Int = (intervalMs / 1000L).toInt()

    // ── системное ────────────────────────────────────────────────────────────

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "yoga:practice").apply {
            setReferenceCounted(false)
            acquire(WAKE_MS)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun vibrate() {
        val v: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        if (!v.hasVibrator()) return
        v.vibrate(VibrationEffect.createOneShot(70, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun createChannel() {
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW        // тихо: звук даёт сам таймер
        ).apply {
            description = getString(R.string.channel_desc)
            setShowBadge(false)
        }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            flags
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TimerService::class.java).setAction(ACTION_STOP),
            flags
        )

        val title = if (inPrepInternal()) getString(R.string.notif_prep)
        else getString(R.string.notif_round, maxOf(bells, 1))

        val b = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(getString(R.string.notif_text, intervalSec()))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_notification),
                    getString(R.string.stop),
                    stop
                ).build()
            )

        // без этого на Android 12+ карточка появляется с задержкой около 10 секунд
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return b.build()
    }

    private fun updateNotification() {
        if (!isRunning) return
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        releaseWakeLock()
        onTick = null
        super.onDestroy()
    }
}
