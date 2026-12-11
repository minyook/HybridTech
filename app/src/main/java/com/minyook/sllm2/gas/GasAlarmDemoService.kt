package com.minyook.sllm2.gas

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.minyook.sllm2.MainActivity
import com.minyook.sllm2.R
import com.minyook.sllm2.data.SensorTrialInput
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class GasAlarmDemoState(val running: Boolean = false, val current: GasRiskAssessment? = null, val event: GasRiskEvent? = null,
    val status: String = "알림 시연 대기", val requestId: String? = null)

object GasAlarmDemoHub {
    private val mutable = MutableStateFlow(GasAlarmDemoState())
    val state = mutable.asStateFlow()
    internal fun set(state: GasAlarmDemoState) { mutable.value = state }
}

/** Explicitly started alarm playback demonstration. Does not write real meter/work data.
 * Replays the chosen synthetic reading every second, including while the screen is off. */
class GasAlarmDemoService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var announcer: GasAlarmAnnouncer? = null
    private var policy: GasRiskPolicy? = null
    private var input = SensorTrialInput()
    private var previousSignature: String? = null
    private var event: GasRiskEvent? = null
    private var stream: Job? = null
    private var requestId: String? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "가스 알림 시연", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        requestId = intent?.getStringExtra(REQUEST)
        if (WifiApHub.state.value.phase in setOf(ApPhase.STARTING, ApPhase.RUNNING)) {
            GasAlarmDemoHub.set(GasAlarmDemoState(status = "AP 수신 중에는 실제 경보를 우선합니다. AP 종료 후 시연해 주세요.", requestId = requestId))
            stopSelf()
            return START_NOT_STICKY
        }
        val stop = PendingIntent.getService(this, 5502, Intent(this, GasAlarmDemoService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        if (announcer == null) announcer = GasAlarmAnnouncer(this, demonstration = true)
        val open = PendingIntent.getActivity(this, 5501, Intent(this, MainActivity::class.java).putExtra("gasAlarm", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        startForeground(ID, NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_safety)
            .setContentTitle("알림 시연 중 · 실제 측정값 아님").setContentText("가스값을 반복 입력해 단계별 경보를 확인합니다")
            .setContentIntent(open).setOngoing(true).addAction(0, "시연 종료", stop).build())
        val next = SensorTrialInput(intent?.getStringExtra("OXYGEN").orEmpty(), intent?.getStringExtra("H2S").orEmpty(),
            intent?.getStringExtra("CO").orEmpty(), intent?.getStringExtra("CO2").orEmpty(), intent?.getStringExtra("LEL").orEmpty())
        if (runCatching { next.values() }.isFailure) {
            GasAlarmDemoHub.set(GasAlarmDemoState(status = "시연값을 적용하지 못했어요. 입력값을 확인해 주세요.", requestId = requestId))
            stopSelf(); return START_NOT_STICKY
        }
        input = next
        policy?.let(::emit)
        if (stream == null) stream = scope.launch {
            val loaded = withContext(Dispatchers.Default) {
                GasRiskPolicy.fromDocuments(assets.open("knowledge/seed_chunks_v1.json").bufferedReader().use { it.readText() },
                    assets.open("knowledge/gas-monitoring-policy-v1.json").bufferedReader().use { it.readText() })
            }
            policy = loaded
            while (isActive) {
                emit(loaded)
                delay(1_000)
            }
        }.also { job -> job.invokeOnCompletion { error ->
            if (error != null && error !is CancellationException) {
                GasAlarmDemoHub.set(GasAlarmDemoState(status = "시연 기준을 준비하지 못했어요. 문서와 설정을 확인해 주세요.", requestId = requestId))
                stopSelf()
            }
        } }
        return START_NOT_STICKY
    }

    private fun emit(policy: GasRiskPolicy) {
        val a = input.assess(policy, System.currentTimeMillis()).copy(deviceId = DEVICE, deviceName = "알림 시연 송신기")
        if (a.signature != previousSignature) {
            previousSignature = a.signature
            event = GasRiskEvent("demo-${UUID.randomUUID()}", System.currentTimeMillis(), a)
        }
        GasAlarmDemoHub.set(GasAlarmDemoState(true, a, event, "입력값을 1초 간격으로 시연 중", requestId))
        announcer?.update(listOf(a))
        GasWidgetProvider.updateAll(this)
    }

    override fun onDestroy() {
        scope.cancel()
        announcer?.close()
        val status = GasAlarmDemoHub.state.value.status
        GasAlarmDemoHub.set(GasAlarmDemoState(status = if (status.contains("못했") || status.contains("AP 수신")) status else "알림 시연 종료", requestId = requestId))
        GasWidgetProvider.updateAll(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?) = null

    companion object {
        const val DEVICE = "alarm-demo"
        private const val ID = 5500
        private const val CHANNEL = "gas_alarm_demo_v1"
        private const val STOP = "com.minyook.sllm2.STOP_GAS_ALARM_DEMO"
        private const val REQUEST = "demoRequestId"
        fun send(context: Context, input: SensorTrialInput, requestId: String? = null) {
            input.values()
            val intent = Intent(context, GasAlarmDemoService::class.java)
            GasChannel.entries.forEach { intent.putExtra(it.name, input.text(it)) }
            intent.putExtra(REQUEST, requestId)
            ContextCompat.startForegroundService(context, intent)
        }
        fun stop(context: Context) { context.stopService(Intent(context, GasAlarmDemoService::class.java)) }
    }
}
