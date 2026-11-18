package com.minyook.sllm2.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class WorkScenarioState(
    private val store: WorkScenarioStore,
    private val role: WorkView,
    private val scope: CoroutineScope,
) {
    var orders by mutableStateOf(emptyList<ScenarioOrder>())
        private set
    var actionError by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private val remote = store as? NetworkWorkScenario
    val networked = remote != null
    var needsCode by mutableStateOf(networked && role == WorkView.SUPERVISOR)
        private set
    var selectedId by mutableStateOf<String?>(null)
    var requestOpen by mutableStateOf(false)
    var startRequestMic by mutableStateOf(false)
    var voiceFromWork by mutableStateOf(false)
    private var refreshJob: Job? = null
    private var reconnecting = false

    val currentOrder get() = orders.firstOrNull { it.id == selectedId }
        ?: orders.firstOrNull { it.status != WorkStatus.CLOSED }
        ?: orders.firstOrNull()

    fun clearError() {
        actionError = null
    }

    fun refresh(background: Boolean = false) {
        if (background && (busy || needsCode || (actionError != null && !reconnecting))) return
        change(showBusy = !background) { reload() }
    }

    fun authenticate(code: String) {
        val store = remote ?: return
        change {
            withContext(Dispatchers.IO) { store.authenticate(code) }
            reload()
        }
    }

    fun lock() {
        val store = remote ?: return
        change {
            withContext(Dispatchers.IO) { store.lock() }
            orders = emptyList()
            selectedId = null
            needsCode = true
        }
    }

    private suspend fun reload() {
        orders = withContext(Dispatchers.IO) { store.read() }
        needsCode = false
        reconnecting = false
    }

    fun openRequest(voice: Boolean) {
        clearError()
        requestOpen = true
        startRequestMic = voice
    }

    fun create(name: String, site: String, location: String, task: String, onCreated: () -> Unit) = change {
        val order = withContext(Dispatchers.IO) { store.create(name, site, location, task) }
        selectedId = order.id
        orders = listOf(order) + orders
        requestOpen = false
        onCreated()
    }

    fun advance(
        view: WorkView,
        order: ScenarioOrder,
        type: String,
        payload: JSONObject = JSONObject(),
        onSaved: () -> Unit = {},
    ) {
        if (view != role) {
            actionError = "이 앱에서는 해당 역할의 기능을 사용할 수 없어요."
            return
        }
        change {
            val updated = withContext(Dispatchers.IO) { store.advance(order, type, payload) }
            selectedId = updated.id
            orders = listOf(updated) + orders.filterNot { it.id == updated.id }
            onSaved()
        }
    }

    private fun change(showBusy: Boolean = true, block: suspend () -> Unit) {
        val refreshing = refreshJob?.takeIf { it.isActive }
        if (busy || (!showBusy && refreshing != null)) return
        if (showBusy) busy = true
        actionError = null
        val job = scope.launch {
            try {
                // Finish applying any in-flight list refresh before saving an action.
                refreshing?.join()
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (_: WorkSessionRequired) {
                orders = emptyList()
                selectedId = null
                needsCode = true
            } catch (error: WorkServerError) {
                runCatching { reload() }
                actionError = error.message
            } catch (error: SecurityException) {
                actionError = "두 앱이 같은 키로 서명되었는지 확인해 주세요."
            } catch (error: IllegalArgumentException) {
                actionError = error.message
                runCatching { withContext(Dispatchers.IO) { store.read() } }.getOrNull()?.let { orders = it }
            } catch (_: Exception) {
                reconnecting = networked
                actionError = if (networked) "작업 서버에 연결하지 못했어요. PC 서버와 USB 연결을 확인한 뒤 새로고침해 주세요."
                else if (role == WorkView.SUPERVISOR) "같은 기기에 설치된 작업자 앱의 기록을 열 수 없어요."
                else "기기에서 작업 기록을 처리하지 못했어요."
            } finally {
                if (showBusy) busy = false
            }
        }
        if (!showBusy) refreshJob = job
    }
}

@Composable
internal fun RefreshWorkOnResume(work: WorkScenarioState) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, work) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            work.refresh()
            if (work.networked) while (true) {
                delay(3000)
                work.refresh(background = true)
            }
        }
    }
}
