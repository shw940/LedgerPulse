package com.solstice.ledger.feature.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.platform.LocalContext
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
import com.solstice.ledger.service.NotificationPermissionHelper
import com.solstice.ledger.service.PermissionStatus
import kotlinx.coroutines.launch

private const val STEP_WELCOME = 0
private const val STEP_MODEL = 1
private const val STEP_PERMISSION = 2
private const val STEP_APPS = 3
private const val STEP_COUNT = 4

/**
 * 首次启动引导：① 欢迎 → ② 配置 AI 模型（可稍后设置）→ ③ 开启通知使用权（可稍后开启）→ ④ 选择监听应用（可稍后选择）。
 * 完成或跳过最后一步时，内部先写入 onboardingCompleted = true，再回调 [onFinish]。
 */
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
    val context = LocalContext.current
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
                coreReady = permissionStatus.isCoreReady,
                hasMonitoredApps = settings.monitoredPackages.isNotEmpty(),
                onNext = { step += 1 },
                onSkipModel = { step = STEP_PERMISSION },
                onGrant = {
                    if (permissionStatus.notificationListenerGranted) {
                        NotificationPermissionHelper.openListenerSettings(context)
                    } else {
                        onOpenPermissionSheet()
                    }
                },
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
                            body = "只有勾选的应用发来的付款通知会自动记账，勾得越少，重复合并越少。",
                            modifier = Modifier.padding(bottom = 16.dp)
                        )
                    }
                    monitoredAppsContent(
                        state = appsState,
                        selected = settings.monitoredPackages,
                        onTogglePackage = { pkg, enabled ->
                            onUpdateSettings { cur ->
                                val next = if (enabled) cur.monitoredPackages + pkg else cur.monitoredPackages - pkg
                                cur.copy(monitoredPackages = next)
                            }
                        }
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
                            body = "收到支付通知就自动记一笔，账单只存在本机，不用注册账号。",
                            modifier = Modifier.padding(top = 48.dp)
                        )

                        STEP_MODEL -> {
                            StepHeader(
                                title = "连接 AI 模型",
                                body = "用于识别支付通知和截图。填入 DeepSeek API Key，测试通过后保存。"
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
                                body = "允许读取通知后，下一步勾选需要监听的支付或银行应用。"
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
    onSkipModel: () -> Unit,
    onGrant: () -> Unit,
    onFinish: () -> Unit
) {
    // 次要按钮：模型未配置时「稍后设置」，权限未开启时「稍后开启」，应用未选时「稍后选择」
    val secondary: Pair<String, () -> Unit>? = when {
        step == STEP_MODEL && !modelConfigured -> "稍后设置" to onSkipModel
        step == STEP_PERMISSION && !coreReady -> "稍后开启" to onFinish
        step == STEP_APPS && !hasMonitoredApps -> "稍后选择" to onFinish
        else -> null
    }
    val primary: Triple<String, Boolean, () -> Unit> = when (step) {
        STEP_WELCOME -> Triple("开始设置", true, onNext)
        STEP_MODEL -> Triple("下一步", modelConfigured, onNext)
        STEP_PERMISSION -> if (coreReady) Triple("下一步", true, onNext) else Triple("去开启", true, onGrant)
        else -> Triple("完成", hasMonitoredApps, onFinish)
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
        AnimatedContent(
            targetState = secondary?.first,
            transitionSpec = {
                fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)) togetherWith
                    fadeOut(LedgerMotion.fadeSpec()) using SizeTransform { _, _ -> LedgerMotion.sizeChange }
            },
            label = "onboarding_secondary"
        ) { label ->
            if (label != null) {
                TextButton(onClick = { secondary?.second?.invoke() }, modifier = Modifier.height(48.dp)) {
                    Text(label)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = primary.third,
            enabled = primary.second,
            modifier = Modifier.height(48.dp)
        ) {
            AnimatedContent(
                targetState = primary.first,
                transitionSpec = {
                    fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)) togetherWith
                        fadeOut(LedgerMotion.fadeSpec()) using SizeTransform { _, _ -> LedgerMotion.sizeChange }
                },
                label = "onboarding_primary"
            ) { text -> Text(text) }
        }
    }
}
