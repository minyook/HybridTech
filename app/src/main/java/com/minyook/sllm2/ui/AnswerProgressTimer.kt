/* 소스 안내
 * 화면에 보이는 pending 답변의 경과 시간을 단조 시계로 갱신한다. 전체 추론 상태를 매초 다시 기록하지 않는다.
 */
package com.minyook.sllm2.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/** Updates only the visible pending message; the inference state is not changed each second. */
@Composable
internal fun answerElapsedTime(startedAtElapsedRealtime: Long): String {
    var now by remember(startedAtElapsedRealtime) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(startedAtElapsedRealtime) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1_000L)
        }
    }
    val seconds = if (startedAtElapsedRealtime > 0L) {
        ((now - startedAtElapsedRealtime).coerceAtLeast(0L)) / 1_000L
    } else 0L
    return "%02d:%02d".format(seconds / 60L, seconds % 60L)
}

internal fun formatAnswerDuration(millis: Long): String {
    val seconds = millis / 1_000L
    return if (seconds >= 60L) "${seconds / 60L}분 ${seconds % 60L}초"
    else "${seconds}.${millis / 100L % 10L}초"
}
