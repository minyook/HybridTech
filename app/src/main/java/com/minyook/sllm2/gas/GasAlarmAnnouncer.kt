package com.minyook.sllm2.gas

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.*
import android.os.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.minyook.sllm2.MainActivity
import com.minyook.sllm2.R
import java.util.Locale

/** Platform adapter. Normal/attention are silent, caution dings once, urgent cycles repeat.
 * Retrieval, generation, and acknowledgement are never prerequisites to an alarm. */
internal class GasAlarmAnnouncer(private val context: Context, demonstration: Boolean = false) {
    private val handler = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator = context.getSystemService(Vibrator::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val latch = GasAlarmLatch()
    private val wake = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "${context.packageName}:gas-alarm")
        .apply { setReferenceCounted(false) }
    private val published = mutableMapOf<String, String>()
    private val lastRefresh = mutableMapOf<String, Long>()
    private val channels = mutableMapOf<String, String>()
    private var closed = false
    private var repeating = false
    private var ready = false
    private var tts: TextToSpeech? = null
    private var player: MediaPlayer? = null
    private var focusHeld = false
    private var highest: GasRiskAssessment? = null
    private val cadence = GasAlarmCadence()
    private var cycleWatchdog: Runnable? = null
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener { change ->
            if (change < 0) {
                stopAudio(); status("통화·다른 오디오 우선 · 위험 화면과 알림 유지"); schedule(RETRY_MS)
            }
        }.build()
    private val repeat = object : Runnable {
        override fun run() {
            if (closed || latch.active.isEmpty()) { repeating = false; return }
            playCycle()
        }
    }

    init {
        GasAlarmHub.claim(this, demonstration)
        manager.createNotificationChannel(NotificationChannel(CAUTION, "가스 주의 알림", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "주의 단계 진입 시 짧은 알림음과 상단 알림"
            enableVibration(false)
        })
        manager.createNotificationChannel(NotificationChannel(DANGER, "가스 위험·고위험 경보", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "위험 해소 확인 전 사이렌·진동·음성 반복. 알림 확인은 경보를 해제하지 않습니다."
            setSound(null, null)
            enableVibration(false)
        })
        manager.createNotificationChannel(NotificationChannel(INFO, "측정 확인 필요", NotificationManager.IMPORTANCE_DEFAULT))
        tts = TextToSpeech(context) { result -> handler.post {
            if (closed) return@post
            val engine = tts ?: return@post
            val voice = runCatching { engine.voices?.filter {
                it.locale.language == Locale.KOREAN.language && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            }?.maxByOrNull { it.quality } }.getOrNull()
            ready = result == TextToSpeech.SUCCESS && voice != null && engine.setVoice(voice) == TextToSpeech.SUCCESS
            engine.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            status(if (ready) "한국어 음성·사이렌 준비됨" else "한국어 오프라인 음성 없음 · 사이렌·진동·알림 사용")
        } }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { handler.post { finishSpeech(utteranceId) } }
            override fun onError(utteranceId: String?) { handler.post {
                if (speechToken(utteranceId)?.let(cadence::current) == true) status("음성 출력 실패 · 사이렌·진동·알림 유지")
                finishSpeech(utteranceId)
            } }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { handler.post { finishSpeech(utteranceId) } }
        })
    }

    fun update(readings: Collection<GasRiskAssessment>) = handler.post {
        if (closed) return@post
        val now = SystemClock.elapsedRealtime()
        val before = latch.active
        latch.missing(before.keys - readings.map { it.deviceId }.toSet())
        readings.forEach { latch.accept(it, now) }
        val active = latch.active
        for (a in readings) {
            val effective = active[a.deviceId] ?: a
            if (GasAlertPolicy.output(effective.level) == GasAlertOutput.SILENT) {
                if (published.remove(a.deviceId) != null) manager.cancel(notificationId(a.deviceId))
                channels.remove(a.deviceId)
                continue
            }
            val changed = published[a.deviceId] != effective.signature
            if (changed || (effective.urgent && now - (lastRefresh[a.deviceId] ?: 0) >= 1_000)) {
                notify(effective, changed, a.level == GasRiskLevel.UNKNOWN)
                published[a.deviceId] = effective.signature
                lastRefresh[a.deviceId] = now
            }
        }
        for ((id, a) in active.filterKeys { key -> readings.none { it.deviceId == key } }) {
            if (now - (lastRefresh[id] ?: 0) >= 1_000) { notify(a, false, true); lastRefresh[id] = now }
        }
        val previous = highest
        highest = active.values.maxByOrNull { it.level.stage ?: 0 }
        val oldVisual = GasAlarmHub.state.value
        val widgetChanged = oldVisual.active.mapValues { it.value.level } != active.mapValues { it.value.level } ||
            oldVisual.recovering != latch.recoveringDevices
        GasAlarmHub.publish(this) { it.copy(active = active, recovering = latch.recoveringDevices) }
        if (widgetChanged) GasWidgetProvider.updateAll(context)
        if (active.isEmpty()) {
            if (repeating) {
                handler.removeCallbacks(repeat); repeating = false; stopAudio()
                if (wake.isHeld) wake.release()
                status("전체 측정값의 위험 해소를 5초간 확인 · 반복 경보 정지")
            }
        } else if (!repeating || (highest?.level?.stage ?: 0) > (previous?.level?.stage ?: 0)) {
            handler.removeCallbacks(repeat)
            stopAudio()
            repeating = true
            repeat.run()
        }
    }

    private fun notify(a: GasRiskAssessment, changed: Boolean, unknown: Boolean) {
        val channel = when (GasAlertPolicy.output(a.level)) {
            GasAlertOutput.URGENT -> DANGER
            GasAlertOutput.CAUTION -> CAUTION
            else -> INFO
        }
        val intent = PendingIntent.getActivity(context, 4013, Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("gasAlarm", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val body = a.action + if (unknown && a.urgent) " 최신 측정을 확인할 수 없어 이전 위험 경보를 유지합니다." else ""
        try {
            if (channels.put(a.deviceId, channel)?.let { it != channel } == true) manager.cancel(notificationId(a.deviceId))
            manager.notify(notificationId(a.deviceId), NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_safety)
                .setContentTitle("${if (a.simulated) "시연 · " else ""}${a.level.displayLabel} · ${a.deviceName}")
                .setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText("${a.summary}\n$body"))
                .setContentIntent(intent).setOngoing(a.urgent).setAutoCancel(!a.urgent)
                .setOnlyAlertOnce(!changed).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(if (a.urgent) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build())
        } catch (_: SecurityException) { status("알림 권한 없음 · 앱 화면에서 위험 상태 확인 필요") }
    }

    private fun playCycle() {
        val a = highest ?: return
        if (cadence.busy) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled() ||
            (manager.getNotificationChannel(DANGER)?.importance ?: 0) < NotificationManager.IMPORTANCE_DEFAULT) {
            stopAudio()
            if (wake.isHeld) wake.release()
            status("위험 알림 차단됨 · 앱 알림 설정을 확인하세요")
            schedule(RETRY_MS)
            return
        }
        wake.acquire(60_000L)
        focusHeld = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!focusHeld) {
            if (wake.isHeld) wake.release()
            status("오디오 우선권 없음 · 위험 알림 유지"); schedule(RETRY_MS); return
        }
        val token = cadence.begin(SystemClock.elapsedRealtime())
        cycleWatchdog = Runnable {
            if (cadence.current(token)) {
                status("오디오 응답 지연 · 경보를 다시 재생합니다")
                stopAudio()
                schedule(GasAlarmCadence.PAUSE_MS)
            }
        }.also { handler.postDelayed(it, GasAlarmCadence.WATCHDOG_MS) }
        GasAlarmHub.publish(this) { it.copy(cycles = it.cycles + 1) }
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 350, 150, 350, 150, 600), -1)
        if (Build.VERSION.SDK_INT >= 33) vibrator?.vibrate(effect, VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build())
        else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(effect, attributes)
        }
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0) status("알람 음량 0 · 진동·위험 알림 유지")
        runCatching {
            player?.release()
            player = MediaPlayer.create(context, R.raw.gas_alarm_siren, attributes, AudioManager.AUDIO_SESSION_ID_GENERATE)?.apply {
                setOnCompletionListener {
                    if (cadence.current(token)) {
                        player?.release(); player = null
                        speak(highest ?: a, token)
                    }
                }
                setOnErrorListener { _, _, _ ->
                    if (cadence.current(token)) {
                        player?.release(); player = null
                        status("사이렌 출력 실패 · 음성·진동·알림 유지")
                        speak(highest ?: a, token)
                    }
                    true
                }
                start()
            }
            if (player == null) speak(a, token)
        }.onFailure { status("사이렌 출력 실패 · 음성·화면·알림 사용"); speak(a, token) }
    }

    private fun speak(a: GasRiskAssessment, token: Long) {
        if (closed || highest == null || !cadence.beginSpeech(token)) return
        if (!ready) { finishCycle(token); return }
        val prefix = if (a.simulated) "시연. " else ""
        val level = if (a.level == GasRiskLevel.CRITICAL) "고위험" else "위험"
        if (tts?.speak("$prefix$level. 작업 중단, 즉시 대피하세요.", TextToSpeech.QUEUE_FLUSH, null, "gas-urgent-$token") == TextToSpeech.ERROR) {
            status("음성 출력 실패 · 사이렌·진동·알림 유지")
            finishCycle(token)
        }
    }

    private fun speechToken(id: String?) = id?.removePrefix("gas-urgent-")?.toLongOrNull()
    private fun finishSpeech(id: String?) { speechToken(id)?.let(::finishCycle) }
    private fun finishCycle(token: Long) {
        val delay = cadence.finish(token, SystemClock.elapsedRealtime()) ?: return
        cycleWatchdog?.let(handler::removeCallbacks); cycleWatchdog = null
        schedule(delay)
    }

    private fun schedule(delay: Long) {
        if (closed || !repeating || highest == null) return
        handler.removeCallbacks(repeat)
        handler.postDelayed(repeat, delay)
    }

    private fun stopAudio() {
        cadence.clear()
        cycleWatchdog?.let(handler::removeCallbacks); cycleWatchdog = null
        player?.release(); player = null
        tts?.stop()
        vibrator?.cancel()
        if (focusHeld) audio.abandonAudioFocusRequest(focus)
        focusHeld = false
    }

    private fun status(text: String) {
        GasAlarmHub.publish(this) { it.copy(outputStatus = text) }
        GasMonitoringHub.update { it.copy(voiceStatus = text) }
    }

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        stopAudio()
        if (wake.isHeld) wake.release()
        tts?.shutdown(); tts = null
        published.keys.forEach { manager.cancel(notificationId(it)) }
        latch.clear()
        channels.clear()
        GasAlarmHub.release(this)
    }

    private fun notificationId(id: String) = 6000 + id.hashCode().and(0x0fffffff)
    companion object {
        const val CAUTION = "gas_caution_v2"
        const val DANGER = "gas_danger_v2"
        const val INFO = "gas_measurement_v2"
        private const val RETRY_MS = 2_000L
    }
}
