package com.minyook.sllm2

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.minyook.sllm2.ui.FieldGuardTossTheme
import com.minyook.sllm2.ui.NetworkWorkScenario
import com.minyook.sllm2.ui.WorkScenarioStore
import com.minyook.sllm2.ui.RefreshWorkOnResume
import com.minyook.sllm2.ui.SupervisorWorkScenario
import com.minyook.sllm2.ui.SupervisorWorkspace
import com.minyook.sllm2.ui.WorkScenarioState
import com.minyook.sllm2.ui.WorkView
import com.minyook.sllm2.ui.WorkspaceDesign

class SupervisorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = if (BuildConfig.WORK_SERVER_URL.isBlank()) SupervisorWorkScenario(contentResolver)
        else NetworkWorkScenario(applicationContext, BuildConfig.WORK_SERVER_URL, WorkView.SUPERVISOR)
        setContent { SupervisorScreen(store) }
    }
}

@Composable
private fun SupervisorScreen(store: WorkScenarioStore) {
    FieldGuardTossTheme {
        val scope = rememberCoroutineScope()
        val work = remember(store, scope) { WorkScenarioState(store, WorkView.SUPERVISOR, scope) }
        RefreshWorkOnResume(work)
        Box(Modifier.fillMaxSize().background(WorkspaceDesign.Canvas).safeDrawingPadding()) {
            SupervisorWorkspace(work)
        }
    }
}
