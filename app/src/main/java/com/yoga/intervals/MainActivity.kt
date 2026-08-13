package com.yoga.intervals

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * Единственный экран. Вся вёрстка кодом — ни XML-разметки, ни AppCompat, ни Compose:
 * у приложения НОЛЬ сторонних зависимостей, APK около 60 КБ.
 *
 * Взаимодействие спроектировано от сценария: человек на коврике, телефон в стороне.
 * Всё настраивается ДО старта, а во время практики есть ровно одно действие — коснуться
 * круга, чтобы остановить. Круг занимает пол-экрана, потому что попадать в него надо
 * не глядя.
 */
class MainActivity : Activity() {

    private lateinit var root: LinearLayout
    private lateinit var dial: DialView
    private lateinit var topLabel: TextView
    private lateinit var totalLabel: TextView
    private lateinit var hint: TextView
    private lateinit var setup: LinearLayout
    private lateinit var customLabel: TextView
    private lateinit var prepBox: CheckBox
    private val pills = mutableListOf<Button>()

    private var interval = 30
    private var service: TimerService? = null
    private var bindRequested = false
    private var lastBells = 0
    private var flashUntil = 0L
    private var askedNotifications = false

    private val ui = Handler(Looper.getMainLooper())
    private val tickCb: () -> Unit = { flashUntil = SystemClock.elapsedRealtime() + 1200 }

    /** В покое перерисовываться 25 раз в секунду незачем. */
    private val tick = object : Runnable {
        override fun run() {
            render()
            ui.postDelayed(this, if (service?.isRunning == true) 40L else 500L)
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, b: IBinder?) {
            val s = (b as TimerService.LocalBinder).service
            service = s
            s.onTick = tickCb
            if (s.isRunning) {                 // экран пересоздан во время практики
                interval = s.intervalSec()
                applyIntervalLabels()
                lastBells = s.bells
            }
            render()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        applyIntervalLabels()
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, TimerService::class.java), conn, Context.BIND_AUTO_CREATE)
        // отвязываться надо по факту вызова bind, а не по асинхронному колбэку:
        // иначе быстрый уход с экрана оставляет утёкший ServiceConnection
        bindRequested = true
        ui.post(tick)
    }

    override fun onStop() {
        super.onStop()
        ui.removeCallbacks(tick)
        // не стереть колбэк, который успел поставить новый экземпляр экрана
        if (service?.onTick === tickCb) service?.onTick = null
        if (bindRequested) {
            unbindService(conn)
            bindRequested = false
        }
        service = null
    }

    // ── интерфейс ────────────────────────────────────────────────────────────

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun buildUi(): View {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(DialView.GROUND)
            setPadding(dp(16), dp(20), dp(16), dp(20))
            // с Android 15 edge-to-edge включён принудительно, а цвета системных
            // баров из темы игнорируются — иначе верх и низ уедут под панели
            setOnApplyWindowInsetsListener { v, insets -> applyInsets(v, insets); insets }
        }

        topLabel = TextView(this).apply {
            setTextColor(DialView.MUTED)
            textSize = 12f
            letterSpacing = 0.18f
            gravity = Gravity.CENTER
        }
        root.addView(topLabel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        dial = DialView(this).apply {
            setOnClickListener { toggle() }
            contentDescription = getString(R.string.dial_desc)
        }
        root.addView(dial, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(10); bottomMargin = dp(10)
        })

        setup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val presets = LinearLayout(this).apply { gravity = Gravity.CENTER }
        for (sec in intArrayOf(20, 30, 45, 60, 90)) {
            val b = Button(this).apply {
                text = getString(R.string.sec_short, sec)
                textSize = 15f
                isAllCaps = false
                tag = sec
                setOnClickListener { setInterval(sec) }
            }
            pills.add(b)
            presets.addView(b, LinearLayout.LayoutParams(WRAP_CONTENT, dp(46)).apply {
                marginEnd = dp(6)
            })
        }
        setup.addView(presets, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        val stepRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        }
        stepRow.addView(stepButton("−") { setInterval(interval - 5) })
        customLabel = TextView(this).apply {
            setTextColor(DialView.INK)
            textSize = 16f
            gravity = Gravity.CENTER
            minWidth = dp(110)
        }
        stepRow.addView(customLabel, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        stepRow.addView(stepButton("+") { setInterval(interval + 5) })
        setup.addView(stepRow, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        prepBox = CheckBox(this).apply {
            text = getString(R.string.prep_label)
            setTextColor(DialView.MUTED)
            textSize = 13f
            isChecked = true
        }
        setup.addView(prepBox, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = dp(6)
        })

        root.addView(setup, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        totalLabel = TextView(this).apply {
            setTextColor(DialView.MUTED)
            textSize = 14f
            gravity = Gravity.CENTER
            text = "00:00"
        }
        root.addView(totalLabel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        hint = TextView(this).apply {
            setTextColor(DialView.MUTED)
            textSize = 12f
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        root.addView(hint, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        return root
    }

    private fun applyInsets(v: View, insets: WindowInsets) {
        val i = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        } else null
        val l = i?.left ?: 0
        val t = i?.top ?: 0
        val r = i?.right ?: 0
        val b = i?.bottom ?: 0
        v.setPadding(dp(16) + l, dp(20) + t, dp(16) + r, dp(20) + b)
    }

    private fun stepButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 20f
            setTextColor(DialView.MUTED)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), DialView.EDGE)
            }
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { onClick() }
        }

    private fun pillBackground(active: Boolean): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(23).toFloat()
            setColor(if (active) DialView.BRASS else Color.parseColor("#1D1A15"))
            setStroke(dp(1), if (active) DialView.BRASS else DialView.EDGE)
        }

    private fun setInterval(sec: Int) {
        if (service?.isRunning == true) return
        interval = sec.coerceIn(5, 600)
        applyIntervalLabels()
    }

    /** Отдельно от setInterval: нужно и при восстановлении экрана во время практики. */
    private fun applyIntervalLabels() {
        customLabel.text = getString(R.string.sec_full, interval)
        topLabel.text = getString(R.string.interval_label, interval)
        for (b in pills) {
            val active = (b.tag as Int) == interval
            b.background = pillBackground(active)
            b.setTextColor(if (active) DialView.GROUND else DialView.MUTED)
        }
        if (service?.isRunning != true) dial.bigText = interval.toString()
        dial.invalidate()
    }

    // ── управление ───────────────────────────────────────────────────────────

    private fun toggle() {
        val s = service
        if (s != null && s.isRunning) {
            s.stopPractice()
            stopService(Intent(this, TimerService::class.java))
            keepScreenOn(false)
            lastBells = 0
            flashUntil = 0L
            setup.visibility = View.VISIBLE
            render()
            return
        }

        requestNotificationsOnce()
        hint.visibility = if (Bell.alarmMuted(this)) {
            hint.text = getString(R.string.alarm_muted)
            View.VISIBLE
        } else View.GONE

        setup.visibility = View.GONE
        keepScreenOn(true)
        // сервис стартуем интентом даже без биндера: тап не должен пропадать впустую
        val i = Intent(this, TimerService::class.java).apply {
            action = TimerService.ACTION_START
            putExtra(TimerService.EXTRA_INTERVAL, interval)
            putExtra(TimerService.EXTRA_PREP, if (prepBox.isChecked) 10 else 0)
        }
        startForegroundService(i)
        // не звать render(): сервис ещё не успел встать, панель мигнёт обратно
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun render() {
        val s = service
        if (s == null || !s.isRunning) {
            dial.progress = 0f
            dial.prep = false
            dial.bigText = interval.toString()
            dial.subText = getString(R.string.tap_to_start)
            dial.flash = 0f
            totalLabel.text = "00:00"
            setup.visibility = View.VISIBLE
            lastBells = 0
            flashUntil = 0L
            dial.invalidate()
            return
        }

        setup.visibility = View.GONE
        keepScreenOn(true)
        dial.progress = s.progress()
        dial.prep = s.inPrep()
        dial.bigText = s.remainingSec().toString()
        dial.subText = if (s.inPrep()) getString(R.string.get_ready)
        else getString(R.string.round_n, maxOf(s.bells, 1))

        if (s.bells != lastBells) {
            lastBells = s.bells
            flashUntil = SystemClock.elapsedRealtime() + 1200
        }
        val left = flashUntil - SystemClock.elapsedRealtime()
        dial.flash = if (left > 0) (left / 1200f).coerceIn(0f, 1f) else 0f

        val t = s.elapsedSec()
        totalLabel.text = String.format(Locale.US, "%02d:%02d", t / 60, t % 60)
        dial.invalidate()
    }

    // ── разрешения ───────────────────────────────────────────────────────────

    /**
     * С Android 13 карточка сервиса требует разрешения. Спрашиваем перед ПЕРВЫМ
     * стартом, а не при запуске приложения: так понятно, зачем оно.
     */
    private fun requestNotificationsOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (askedNotifications) return
        askedNotifications = true
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED
        ) return
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 &&
            (grantResults.isEmpty() || grantResults[0] != PackageManager.PERMISSION_GRANTED)
        ) {
            hint.text = getString(R.string.no_notifications)
            hint.visibility = View.VISIBLE
        }
    }
}
