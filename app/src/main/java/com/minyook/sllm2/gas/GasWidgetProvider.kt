/* 소스 안내
 * 저장된 최신 장비 스냅샷을 홈 화면 RemoteViews로 표시한다. 직접 연결/측정을 시작하지 않는다.
 * 연결 모듈: com.minyook.sllm2.R.
 */
package com.minyook.sllm2.gas

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Color
import com.minyook.sllm2.MainActivity
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import com.minyook.sllm2.R
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Live measurements and explicitly marked simulator readings share one widget presentation. */
/**
 * 홈 화면 위젯의 RemoteViews 어댑터. 서비스의 GasReadingStore 갱신과 시스템 위젯 갱신에서 호출된다.
 * 현재 세션의 신선한 채널 값만 표시하고 오래된 기록은 현재 측정으로 보여주지 않는다. 자체 센서 연결은 하지 않는다.
 */
class GasWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        widgetIds.forEach { widgetId -> manager.updateAppWidget(widgetId, views(context)) }
    }

    companion object {
        fun updateAll(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val ids = manager.getAppWidgetIds(ComponentName(appContext, GasWidgetProvider::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(appContext))
        }

        internal fun views(context: Context): RemoteViews {
            val reading = GasReadingStore.current(context)
            val fresh = reading.isFresh()
            val demo = GasAlarmDemoHub.state.value
            val alarms = GasAlarmHub.state.value
            val latched = alarms.active.values.maxByOrNull { it.level.stage ?: 0 }
            val live = if (demo.running) demo.current else GasMonitoringHub.state.value.current[
                latched?.deviceId ?: WifiApHub.state.value.selectedDeviceId]
            val assessment = latched ?: live
            val current = live?.takeIf { System.currentTimeMillis() - it.measuredAtMillis in 0..3_000 }
            fun value(channel: GasChannel): Double? {
                if (live != null || latched != null) return current?.channels?.firstOrNull { it.criterion.channel == channel }?.value
                if (!fresh) return null
                return when (channel) {
                    GasChannel.OXYGEN -> reading.oxygenPercent; GasChannel.H2S -> reading.h2sPpm
                    GasChannel.CO -> reading.carbonMonoxidePpm; GasChannel.CO2 -> reading.carbonDioxidePercent; GasChannel.LEL -> reading.lelPercent
                }
            }
            return RemoteViews(context.packageName, R.layout.widget_gas_reading).apply {
                setTextViewText(R.id.widget_o2, format(value(GasChannel.OXYGEN), "%"))
                setTextViewText(R.id.widget_h2s, format(value(GasChannel.H2S), "ppm"))
                setTextViewText(R.id.widget_co, format(value(GasChannel.CO), "ppm"))
                setTextViewText(R.id.widget_lel, format(value(GasChannel.LEL), "%LEL"))
                setTextViewText(R.id.widget_co2, format(value(GasChannel.CO2), "%"))
                setTextViewText(R.id.widget_risk, (if (assessment?.simulated == true) "시연 · " else "") +
                    (assessment?.level?.displayLabel ?: "측정 대기") + if (latched != null) " · 경보 유지" else "")
                setTextColor(R.id.widget_risk, when {
                    assessment?.urgent == true -> Color.rgb(180, 35, 24)
                    assessment?.level == GasRiskLevel.WARNING -> Color.rgb(161, 92, 0)
                    assessment?.level == GasRiskLevel.ATTENTION -> context.getColor(R.color.toss_blue)
                    assessment?.level == GasRiskLevel.WITHIN -> context.getColor(R.color.safety_teal)
                    else -> context.getColor(R.color.toss_muted)
                })
                setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 4013,
                    Intent(context, MainActivity::class.java).putExtra("gasAlarm", true),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                setTextViewText(
                    R.id.widget_status,
                    if (demo.running) {
                        "알림 시연 · 실제 측정값 아님" + if (alarms.recovering.isNotEmpty()) " · 해소 확인 중" else ""
                    } else if (latched != null && (current == null || current.level == GasRiskLevel.UNKNOWN)) {
                        "최신 측정 확인 불가 · 이전 위험 경보 유지"
                    } else if (reading.hasValues && !fresh) {
                        "새 측정값 없음 · 이전 수치는 현재값이 아닙니다"
                    } else if (reading.source == GasReadingSource.SIMULATION) {
                        "데모 시뮬레이션 · 실제 측정값 아님"
                    } else if (reading.receivedAtMillis > 0L) {
                        "${reading.deviceName ?: "Wi-Fi AP 측정기"} · ${DateFormat.getTimeInstance(DateFormat.SHORT, Locale.KOREA).format(Date(reading.receivedAtMillis))}"
                    } else {
                        "센서 연결 대기 · 실제 측정값만 표시"
                    },
                )
            }
        }

        private fun format(value: Double?, unit: String): String = value?.let {
            "${number(it)}$unit"
        } ?: "—"
    }
}
