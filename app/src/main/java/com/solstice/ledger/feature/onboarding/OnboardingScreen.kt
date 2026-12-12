package com.solstice.ledger.feature.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.apps.InstalledAppSource
import com.solstice.ledger.core.design.AiModelConfigForm
import com.solstice.ledger.core.design.AutoCapturePermissionGroup
import com.solstice.ledger.core.design.SharedAxisSlide
import com.solstice.ledger.core.design.monitoredAppsContent
import com.solstice.ledger.core.design.rememberMonitoredAppsState
import com.solstice.ledger.core.design.sharedAxisX
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.AiEndpointConfig
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.store.SettingsRepository
import com.solstice.ledger.service.PermissionStatus
import kotlinx.coroutines.launch

private const val STEP_WELCOME = 0
private const val STEP_MODEL = 1
private const val STEP_PERMISSION = 2
private const val STEP_APPS = 3
private const val STEP_COUNT = 4

@Composable
fun OnboardingScreen(
    installedAppSource: InstalledAppSource,
    settingsRepository: SettingsRepository,
    settings: AiSettings,
    permissionStatus: PermissionStatus,
    onUpdateSettings: ((AiSettings) -> AiSettings) -> Unit,
    onFetchModels: suspend (AiEndpointConfig) -> Result<List<String>>,
    onTestMultimodalConnection: suspend (AiEndpointConfig) -> Result<String>,
    onOpenPermissionSheet: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var step by rememberSaveable { mutableIntStateOf(STEP_WELCOME) }
    val slideDistance = with(LocalDensity.current) { SharedAxisSlide.roundToPx() }
    val progress by animateFloatAsState(
        targetValue = (step + 1f) / STEP_COUNT,
        animationSpec = LedgerMotion.enterSpec(),
        label = "onboarding_progress"
    )

    val showNotice: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }
    val finish = {
        onUpdateSettings { it.copy(onboardingCompleted = true) }
        onFinish()
    }

    BackHandler(enabled = step > STEP_WELCOME) { step -= 1 }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LinearProgressIndicator(
                progress = { progress },
                strokeCap = StrokeCap.Round,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                drawStopIndicator = {},
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 12.dp)
                    .fillMaxWidth()
                    .height(4.dp)
            )
        },
        bottomBar = {
            OnboardingActions(
                step = step,
                modelConfigured = settings.modelConfig.isConfigured,
                coreReady = permissionStatus.notificationListenerGranted,
                hasMonitoredApps = settings.monitoredPackages.isNotEmpty(),
                onNext = { step += 1 },
                onFinish = finish
            )
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = step,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
            transitionSpec = { sharedAxisX(forward = targetState > initialState, slideDistance = slideDistance) },
            label = "onboarding_step"
        ) { target ->
            if (target == STEP_APPS) {
                val appsState = rememberMonitoredAppsState(installedAppSource, settingsRepository)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp)
                ) {
                    item(key = "apps_step_header") {
                        StepHeader(
                            title = "选择要监听的应用",
                            body = "只处理所选应用的付款通知。",
                            modifier = Modifier.padding(bottom = 16.dp)
                        )
                    }
                    monitoredAppsContent(
                        state = appsState,
                        selected = settings.monitoredPackages,
                        onTogglePackage = settingsRepository::setMonitored
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    when (target) {
                        STEP_WELCOME -> StepHeader(
                            title = "清记",
                            body = "账单保存在本机，无需注册。可开启自动记账。",
                            modifier = Modifier.padding(top = 48.dp)
                        )

                        STEP_MODEL -> {
                            StepHeader(
                                title = "连接 AI 模型",
                                body = "用于识别支付通知和截图。"
                            )
                            AiModelConfigForm(
                                settings = settings,
                                onUpdateSettings = onUpdateSettings,
                                onFetchModels = onFetchModels,
                                onTestMultimodalConnection = onTestMultimodalConnection,
                                onNotice = showNotice
                            )
                        }

                        else -> {
                            StepHeader(
                                title = "开启自动记账",
                                body = "授权后选择要监听的应用。"
                            )
                            AutoCapturePermissionGroup(
                                permissionStatus = permissionStatus,
                                onRefreshPermissions = onRefreshPermissions,
                                onOpenPermissionSheet = onOpenPermissionSheet
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepHeader(title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun OnboardingActions(
    step: Int,
    modelConfigured: Boolean,
    coreReady: Boolean,
    hasMonitoredApps: Boolean,
    onNext: () -> Unit,
    onFinish: () -> Unit
) {
    val skipLabel = when {
        step == STEP_MODEL && !modelConfigured -> "稍后设置"
        step == STEP_PERMISSION && !coreReady -> "稍后开启"
        step == STEP_APPS && !hasMonitoredApps -> "稍后选择"
        else -> null
    }
    val nextLabel = when (step) {
        STEP_WELCOME -> "开始设置"
        STEP_APPS -> "完成"
        else -> "下一步"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (skipLabel != null) {
            TextButton(onClick = if (step == STEP_MODEL) onNext else onFinish) {
                Text(skipLabel)
            }
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = if (step == STEP_APPS) onFinish else onNext,
            enabled = skipLabel == null,
            modifier = Modifier.height(48.dp)
        ) {
            Text(nextLabel)
        }
    }
}
