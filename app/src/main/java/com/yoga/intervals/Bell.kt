package com.yoga.intervals

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import java.util.Collections
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Звук поющей чаши, синтезируемый кодом — в проекте нет ни одного звукового файла.
 *
 * Почему не «бип». Чаша и гонг звучат НЕгармонично: обертоны не кратны основному тону,
 * а расходятся по ряду, характерному для колебаний круглой пластины. Отсюда множители
 * 1 / 2.76 / 5.40 / 8.93. Высокие обертоны гаснут быстрее низких, как у настоящего
 * металла: удар «раскрывается» и уходит в чистый тон. Затухание экспоненциальное,
 * поэтому звук гаснет САМ — выключать нечего.
 */
object Bell {

    private const val SAMPLE_RATE = 44100
    private const val BASE_HZ = 523.25          // до второй октавы
    private const val DURATION_S = 3.2
    private const val LEAD_S = 0.04             // тишина в начале: пока аудиотракт просыпается
    private const val FADE_S = 0.35             // плавный уход в ноль, иначе щелчок на обрыве

    private val PARTIALS = doubleArrayOf(1.0, 2.76, 5.40, 8.93)
    private val WEIGHTS = doubleArrayOf(1.0, 0.46, 0.22, 0.10)

    /** PCM готовится один раз; by lazy потокобезопасен по умолчанию. */
    private val pcm: ShortArray by lazy { render() }

    /**
     * Сильные ссылки на звучащие треки. Без этого GC успевает финализировать
     * AudioTrack прямо посреди удара: нативная сторона держит объект лишь слабо.
     */
    private val live = Collections.synchronizedSet(mutableSetOf<AudioTrack>())
    private val handler = Handler(Looper.getMainLooper())

    private fun render(): ShortArray {
        val n = (SAMPLE_RATE * DURATION_S).toInt()
        val lead = (SAMPLE_RATE * LEAD_S).toInt()
        val raw = DoubleArray(n)
        var peak = 0.0

        for (i in lead until n) {
            val t = (i - lead).toDouble() / SAMPLE_RATE
            var v = 0.0
            for (k in PARTIALS.indices) {
                val decay = 1.25 / (1.0 + k * 0.62)   // высокие обертоны уходят раньше
                v += WEIGHTS[k] * exp(-t / decay) * sin(2.0 * PI * BASE_HZ * PARTIALS[k] * t)
            }
            val attack = (t / 0.006).coerceAtMost(1.0)                  // 6 мс, без щелчка
            val fade = ((DURATION_S - LEAD_S - t) / FADE_S).coerceIn(0.0, 1.0)
            v *= attack * fade
            raw[i] = v
            val a = abs(v)
            if (a > peak) peak = a
        }

        val gain = if (peak > 0) 0.85 / peak else 1.0
        val out = ShortArray(n)
        for (i in 0 until n) {
            out[i] = (raw[i] * gain * Short.MAX_VALUE).roundToInt()
                .coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    /**
     * Один удар. Трек живёт в [live], пока звучит, и освобождается либо по маркеру
     * окончания, либо по страховочному таймеру — ровно один раз. Без страховки
     * непришедший маркер оставлял бы нативный трек навсегда, и через сотню ударов
     * AudioFlinger переставал бы их выдавать.
     */
    fun strike() {
        val data = pcm
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        // ALARM: сигнал обязан звучать, даже когда медиа приглушено
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(data.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        } catch (t: Throwable) {
            return                      // тишина на одном ударе лучше падения практики
        }

        live.add(track)

        fun done() {
            if (live.remove(track)) {
                try { track.release() } catch (t: Throwable) { }
            }
        }

        try {
            val written = track.write(data, 0, data.size)
            if (written <= 0) { done(); return }
            track.setNotificationMarkerPosition(data.size)
            track.setPlaybackPositionUpdateListener(
                object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(t: AudioTrack) = done()
                    override fun onPeriodicNotification(t: AudioTrack) {}
                }
            )
            track.play()
        } catch (t: Throwable) {
            done(); return
        }

        // страховка: если маркер не придёт, трек всё равно будет освобождён
        handler.postDelayed({ done() }, (DURATION_S * 1000).toLong() + 600L)
    }

    /** Синтез на фоновом потоке, чтобы не подвесить главный при первом запуске. */
    fun warmUp() {
        Thread { pcm }.start()
    }

    /** Практика без звука — самый неприятный отказ: он тихий. Предупреждаем заранее. */
    fun alarmMuted(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return am.getStreamVolume(AudioManager.STREAM_ALARM) == 0
    }
}
