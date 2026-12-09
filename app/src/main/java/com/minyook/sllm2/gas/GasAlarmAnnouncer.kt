package com.minyook.sllm2.gas

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import com.minyook.sllm2.MainActivity
import com.minyook.sllm2.R
import java.util.Locale

/** Short, reviewed actions use offline Android TTS. Model generation is never on the alarm path. */
internal class GasAlarmAnnouncer(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var ready = false
    private var closed = false
    private var speakingDanger = false
    private var speakingId: String? = null
    private var pending: GasRiskEvent? = null
    private var tts: TextToSpeech? = null
    private val dangerDevices = mutableSetOf<String>()

    init {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "농도 기준·장비 경보", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true)
            description = "문서 기준 이탈, 시험 사전주의와 측정 이상을 알립니다."
        })
        tts = TextToSpeech(context) { result -> handler.post {
            if (closed) return@post
            val engine = tts ?: return@post
            val voice = runCatching { engine.voices?.filter {
                it.locale.language == Locale.KOREAN.language && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            }?.maxByOrNull { it.quality } }.getOrNull()
            ready = result == TextToSpeech.SUCCESS && voice != null && engine.setVoice(voice) == TextToSpeech.SUCCESS
            if (ready) {
                engine.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) { handler.post { if (id == speakingId) { speakingDanger = false; speakingId = null } } }
                    @Deprecated("Android legacy callback")
                    override fun onError(id: String?) { handler.post { if (id == speakingId) { speakingDanger = false; speakingId = null; status("음성 경보 실패 · 화면과 알림을 확인해 주세요.") } } }
                })
            }
            status(if (ready) "기기 내 한국어 음성 경보 준비됨" else "기기 내 한국어 음성이 필요해요 · 화면·시스템 알림 사용")
            pending?.let(::speak)
            pending = null
        } }
    }

    fun show(event: GasRiskEvent) = handler.post {
        if (closed) return@post
        val a = event.assessment
        if (a.level == GasRiskLevel.WITHIN) {
            if (pending?.assessment?.deviceId == a.deviceId && pending?.assessment?.urgent != true) pending = null
            if (a.deviceId !in dangerDevices) manager.cancel(6000 + a.deviceId.hashCode().and(0x0fffffff))
            return@post
        }
        if (a.urgent) dangerDevices += a.deviceId
        val title = "${if (a.simulated) "시연 · " else ""}${a.level.label} · ${a.deviceName}"
        val intent = PendingIntent.getActivity(context, 4013, Intent(context, MainActivity::class.java)
            .putExtra("gasAlarm", true), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            manager.notify(6000 + a.deviceId.hashCode().and(0x0fffffff), NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_safety).setContentTitle(title).setContentText(a.action)
                .setStyle(NotificationCompat.BigTextStyle().bigText("${a.summary}\n${a.action}"))
                .setContentIntent(intent).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build())
        } catch (_: SecurityException) { status("알림 권한을 확인해 주세요 · 앱 화면에서 경보 표시 중") }
        if (ready) speak(event) else if (pending?.assessment?.urgent != true || a.urgent) pending = event
    }

    private fun speak(event: GasRiskEvent) {
        val a = event.assessment
        if (speakingDanger && !a.urgent) return
        speakingDanger = a.urgent
        speakingId = event.id
        val prefix = if (a.simulated) "시연 데이터입니다. " else ""
        val result = tts?.speak("$prefix${a.level.label}. ${a.action}", TextToSpeech.QUEUE_FLUSH, null, event.id)
        if (result == TextToSpeech.ERROR) { speakingDanger = false; status("음성 출력 실패 · 화면과 알림을 확인해 주세요.") }
    }
    private fun status(text: String) = GasMonitoringHub.update { it.copy(voiceStatus = text) }
    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        tts?.stop(); tts?.shutdown(); tts = null
    }
    private companion object { const val CHANNEL = "gas_document_risk_v1" }
}
