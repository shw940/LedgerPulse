package com.solstice.ledger.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.graphics.Color
import com.solstice.ledger.core.model.PendingExpenseDraft
import com.solstice.ledger.feature.entry.EntryScreen
import com.solstice.ledger.feature.entry.CaptureEntryUiState
import com.solstice.ledger.feature.home.FixedExpenseScreen
import com.solstice.ledger.core.store.FixedPlan
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.GridView
import com.solstice.ledger.feature.entry.quickCategories
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.solstice.ledger.LedgerApp
import com.solstice.ledger.core.design.PermissionChecklistSheet
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.AppUpdateUiState
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.SettingsRepository
import com.solstice.ledger.feature.detail.ExpenseDetailScreen
import com.solstice.ledger.feature.entry.CaptureDraftViewModel
import com.solstice.ledger.feature.home.HomeScreen
import com.solstice.ledger.feature.home.FixedPanel
import com.solstice.ledger.feature.home.FixedExpenseSheet
import com.solstice.ledger.core.store.FixedSchedule
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import com.solstice.ledger.feature.home.RecordedExpenseEvent
import com.solstice.ledger.feature.onboarding.OnboardingScreen
import com.solstice.ledger.feature.search.SearchScreen
import com.solstice.ledger.feature.settings.AboutSettingsScreen
import com.solstice.ledger.feature.settings.AiModelSettingsScreen
import com.solstice.ledger.feature.settings.AppearanceSettingsScreen
import com.solstice.ledger.feature.settings.AutoCaptureSettingsScreen
import com.solstice.ledger.feature.settings.MemorySettingsScreen
import com.solstice.ledger.feature.settings.MonitoredAppsSettingsScreen
import com.solstice.ledger.feature.settings.RuntimeLogsScreen
import com.solstice.ledger.feature.settings.SettingsHomeScreen
import com.solstice.ledger.feature.stats.StatsScreen
import com.solstice.ledger.feature.update.AppUpdateInstaller
import com.solstice.ledger.feature.update.AppUpdateManager
import com.solstice.ledger.feature.update.AppUpdateSheet
import com.solstice.ledger.service.PermissionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val STATS = "stats"
    const val SETTINGS = "settings"
    const val SETTINGS_AUTO_CAPTURE = "settings/auto_capture"
    const val SETTINGS_MONITORED_APPS = "settings/monitored_apps"
    const val SETTINGS_AI_MODEL = "settings/ai_model"
    const val SETTINGS_MEMORY = "settings/memory"
    const val SETTINGS_APPEARANCE = "settings/appearance"
    const val SETTINGS_ABOUT = "settings/about"
    const val SETTINGS_LOGS = "settings/logs"
    const val SEARCH = "search"
    const val DETAIL = "detail/{expenseId}"
    const val ENTRY = "entry"
    const val FIXED = "fixed"

    val TOP_LEVEL = setOf(HOME, FIXED, STATS)

    fun detail(expenseId: Long) = "detail/$expenseId"

}

@Composable
internal fun LedgerAppRoot(
    app: LedgerApp,
    shellViewModel: AppShellViewModel,
    permissionStatus: PermissionStatus,
    onRefreshPermissions: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appSnackbarHostState = remember { SnackbarHostState() }
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    var showPermissionSheet by remember { mutableStateOf(false) }
    val selectedDate by shellViewModel.selectedDate.collectAsStateWithLifecycle()
    val selectedMonth = YearMonth.from(selectedDate)
    val fixedSchedule by app.fixedExpenses.schedule.collectAsStateWithLifecycle(initialValue = FixedSchedule())
    var fixedPanel by remember { mutableStateOf<FixedPanel?>(null) }
    var now by remember { mutableStateOf(LocalDateTime.now().withSecond(0).withNano(0)) }
    val today = now.toLocalDate()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val current = LocalDateTime.now()
                val previous = now.toLocalDate()
                if (current.toLocalDate() != previous && shellViewModel.selectedDate.value == previous) {
                    shellViewModel.selectDate(current.toLocalDate())
                }
                now = current.withSecond(0).withNano(0)
                delay((60 - current.second) * 1000L - current.nano / 1_000_000L)
            }
        }
    }
    val sharedImageUris by shellViewModel.sharedImageUris.collectAsStateWithLifecycle()
    val deepLinkExpenseId by shellViewModel.deepLinkExpenseId.collectAsStateWithLifecycle()
    val openScreenshotCapture by shellViewModel.openScreenshotCapture.collectAsStateWithLifecycle()
    val openUpdateFromNotification by shellViewModel.openUpdateFromNotification.collectAsStateWithLifecycle()
    val capture: CaptureDraftViewModel = viewModel(
        factory = CaptureDraftViewModel.factory(context.applicationContext, app.expenseAiAssist::extractFromScreenshots)
    )
    var launchPicker by rememberSaveable { mutableStateOf(false) }
    val customOptions = remember(app.settingsRepository) { CustomOptionCallbacks(app.settingsRepository) }


    val settings by app.settingsRepository.settings.collectAsStateWithLifecycle()
    val updateState by app.updateManager.state.collectAsStateWithLifecycle()
    val updateSheetVisible by app.updateManager.sheetVisible.collectAsStateWithLifecycle()
    val badgeRelease by app.updateManager.badgeRelease.collectAsStateWithLifecycle()
    val expensesOrNull by remember { app.store.observeExpenses() }
        .collectAsStateWithLifecycle(initialValue = null)
    val memories by remember { app.store.observeMemories() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val pendingEvidences by remember { app.store.observePendingEvidences() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val failedItems by remember { app.store.observeFailedNotifications() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val loadedExpenses = expensesOrNull
    val waitingOnboardingCheck = !settings.onboardingCompleted &&
        !settings.modelConfig.isConfigured && loadedExpenses == null
    val navReady = currentRoute != null && currentRoute != Routes.ONBOARDING

    var noticeJob by remember { mutableStateOf<Job?>(null) }
    val showNotice: (String) -> Unit = { message ->
        noticeJob?.cancel()
        noticeJob = scope.launch {
            appSnackbarHostState.currentSnackbarData?.dismiss()
            appSnackbarHostState.showSnackbar(message)
        }
    }

    fun popBackFrom(expectedRoute: String) {
        if (navController.currentDestination?.route == expectedRoute) {
            navController.popBackStack()
        }
    }

    val expenses = loadedExpenses.orEmpty()
    fun openTab(route: String) {
        if (navController.currentDestination?.route == route) return
        navController.navigate(route) {
            popUpTo(Routes.HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun openEntry(
        type: TransactionType, pick: Boolean = false, fixed: Boolean = false,
        date: LocalDate? = null, plan: FixedPlan? = null
    ) {
        fixedPanel = null
        val entryDate = date ?: if (currentRoute == Routes.HOME && !pick && sharedImageUris.isEmpty()) {
            selectedDate.takeIf { it < today }
        } else null
        val millis = entryDate?.atTime(LocalTime.now())?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
        capture.start(if (plan != null) CaptureEntryUiState.edit(plan) else CaptureEntryUiState.newEntry(
            type, quickCategories(type, expenses, settings.pinnedCategories).first(),
            millis ?: System.currentTimeMillis(), fixed
        ))
        launchPicker = pick
        navController.navigate(Routes.ENTRY) { launchSingleTop = true }
    }

    LaunchedEffect(navReady, sharedImageUris, openScreenshotCapture) {
        if (navReady && (sharedImageUris.isNotEmpty() || openScreenshotCapture)) {
            if (currentRoute !in Routes.TOP_LEVEL) navController.popBackStack(Routes.HOME, false)
            openEntry(TransactionType.EXPENSE, pick = sharedImageUris.isEmpty())
            shellViewModel.setOpenScreenshotCapture(false)
        }
    }
    LaunchedEffect(navReady, deepLinkExpenseId) {
        if (navReady && deepLinkExpenseId != null) {
            fixedPanel = null
            val targetId = deepLinkExpenseId!!
            shellViewModel.setDeepLinkExpenseId(null)
            navController.navigate(Routes.detail(targetId)) { launchSingleTop = true }
        }
    }
    LaunchedEffect(navReady) {
        if (navReady) {
            if (!settings.onboardingCompleted) {
                app.settingsRepository.update { it.copy(onboardingCompleted = true) }
            }
            app.updateManager.maybeAutoCheckOnLaunch()
        }
    }
    LaunchedEffect(navReady, openUpdateFromNotification) {
        if (navReady && openUpdateFromNotification.first) {
            val apkPath = openUpdateFromNotification.second
            shellViewModel.setOpenUpdateFromNotification(false, null)
            app.updateManager.handleNotificationTap(context, apkPath)
        }
    }
    LaunchedEffect(app.updateManager) {
        app.updateManager.readySnackbarEvents.collect { release ->
            val result = appSnackbarHostState.showSnackbar(
                message = "清记 ${release.displayTag} 已下载完成",
                actionLabel = "立即安装",
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) {
                val outcome = app.updateManager.triggerInstall(context)
                if (outcome !is AppUpdateManager.InstallTriggerOutcome.InstallerLaunched) {
                    app.updateManager.openUpdateSheet()
                }
            }
        }
    }

    val isTopLevelRoute = currentRoute in Routes.TOP_LEVEL
    val settingsBadge = badgeRelease != null || updateState is AppUpdateUiState.Downloading ||
        updateState is AppUpdateUiState.ReadyToInstall ||
        (settings.listenerEnabled && (!permissionStatus.isCoreReady || settings.monitoredPackages.isEmpty()))
    val openSettings: () -> Unit = {
        navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
    }
    suspend fun saveDraft(finalDraft: PendingExpenseDraft) {
        val newId = if (finalDraft.fromScreenshot) {
            app.pipeline.commitScreenshotExpense(
                transactionType = finalDraft.transactionType,
                amountMinor = finalDraft.amountMinor,
                currency = finalDraft.currency,
                merchant = finalDraft.merchant,
                categoryPrimary = finalDraft.categoryPrimary,
                categorySecondary = finalDraft.categorySecondary,
                itemSummary = finalDraft.itemSummary,
                fundingAccount = finalDraft.fundingAccount,
                note = finalDraft.note,
                occurredAt = finalDraft.occurredAt,
                recognizerTag = finalDraft.recognizerTag.ifBlank { "VLM" }
            )
        } else {
            app.pipeline.createManualExpense(
                transactionType = finalDraft.transactionType,
                amountMinor = finalDraft.amountMinor,
                currency = finalDraft.currency,
                merchant = finalDraft.merchant,
                categoryPrimary = finalDraft.categoryPrimary,
                categorySecondary = finalDraft.categorySecondary,
                itemSummary = finalDraft.itemSummary,
                fundingAccount = finalDraft.fundingAccount,
                note = finalDraft.note,
                occurredAt = finalDraft.occurredAt
            )
        }
        shellViewModel.emitRecorded(
            RecordedExpenseEvent(
                expenseId = newId,
                amountText = MoneyFormatters.formatSignedAmount(
                    finalDraft.amountMinor,
                    finalDraft.currency,
                    finalDraft.transactionType
                ),
                occurredAt = finalDraft.occurredAt
            )
        )
        if (navController.currentDestination?.route != Routes.HOME) {
            navController.popBackStack(Routes.HOME, inclusive = false)
        }
    }

    // 各主页面预留相同的底栏高度，分类筛选期间底栏保持不动。
    val topLevelModifier = Modifier
        .fillMaxSize()
        .navigationBarsPadding()
        .padding(bottom = 80.dp)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (!waitingOnboardingCheck) {
                // 首次启动选定入口后保持导航图稳定，配置模型和旋屏时仍留在当前引导步骤。
                val startRoute = rememberSaveable {
                    if (!settings.onboardingCompleted && !settings.modelConfig.isConfigured && expenses.isEmpty()) {
                        Routes.ONBOARDING
                    } else {
                        Routes.HOME
                    }
                }
                NavHost(
                    navController = navController,
                    startDestination = startRoute,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = {
                        val fromTop = initialState.destination.route in Routes.TOP_LEVEL
                        val toTop = targetState.destination.route in Routes.TOP_LEVEL
                        if (fromTop && toTop) {
                            fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM))
                        } else {
                            slideInHorizontally(
                                animationSpec = LedgerMotion.enterSpec(),
                                initialOffsetX = { fullWidth -> fullWidth / 8 }
                            ) + fadeIn(LedgerMotion.enterSpec(200))
                        }
                    },
                    exitTransition = {
                        val fromTop = initialState.destination.route in Routes.TOP_LEVEL
                        val toTop = targetState.destination.route in Routes.TOP_LEVEL
                        if (fromTop && toTop) {
                            fadeOut(LedgerMotion.fadeSpec())
                        } else {
                            fadeOut(
                                animationSpec = LedgerMotion.exitSpec(180),
                                targetAlpha = 0.94f
                            )
                        }
                    },
                    popEnterTransition = {
                        if (initialState.destination.route in Routes.TOP_LEVEL && targetState.destination.route in Routes.TOP_LEVEL) {
                            fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM))
                        } else {
                            fadeIn(
                                animationSpec = LedgerMotion.enterSpec(200),
                                initialAlpha = 0.94f
                            )
                        }
                    },
                    popExitTransition = {
                        if (initialState.destination.route in Routes.TOP_LEVEL && targetState.destination.route in Routes.TOP_LEVEL) {
                            fadeOut(LedgerMotion.fadeSpec())
                        } else {
                            slideOutHorizontally(
                                animationSpec = LedgerMotion.exitSpec(200),
                                targetOffsetX = { fullWidth -> fullWidth / 8 }
                            ) + fadeOut(LedgerMotion.exitSpec())
                        }
                    }
                ) {
                    composable(Routes.ONBOARDING) {
                        OnboardingScreen(
                            settings = settings,
                            installedAppSource = app.installedAppSource,
                            settingsRepository = app.settingsRepository,
                            permissionStatus = permissionStatus,
                            onUpdateSettings = { transform -> app.settingsRepository.update(transform) },
                            onFetchModels = { config -> app.aiTransport.fetchModels(config) },
                            onTestMultimodalConnection = { config -> app.aiTransport.testMultimodalConnection(config) },
                            onOpenPermissionSheet = { showPermissionSheet = true },
                            onRefreshPermissions = onRefreshPermissions,
                            onFinish = {
                                navController.navigate(Routes.HOME) {
                                    popUpTo(Routes.ONBOARDING) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(Routes.HOME) {
                        HomeScreen(
                            selectedDate = selectedDate,
                            now = now,
                            onSelectDate = shellViewModel::selectDate,
                            schedule = fixedSchedule,
                            onOpenFixed = { fixedPanel = FixedPanel.Overview },
                            onReviewFixed = { fixedPanel = FixedPanel.Review(it) },
                            onSelectMonth = shellViewModel::selectMonth,
                            recordedEvents = shellViewModel.recordedEvents,
                            expenses = expenses,
                            isLoading = expensesOrNull == null,
                            pendingEvidences = pendingEvidences,
                            failedItems = failedItems,
                            onOpenSettings = openSettings,
                            settingsBadge = settingsBadge,
                            monthlyBudgetMinor = settings.monthlyBudgetMinor,
                            onExpenseClick = { id -> navController.navigate(Routes.detail(id)) },
                            onOpenSearch = { navController.navigate(Routes.SEARCH) { launchSingleTop = true } },
                            onReadSources = { id ->
                                app.store.getEvidencesForExpense(id).map { it.sourceAppName.ifBlank { it.sourceType.label } }.distinct()
                            },
                            onMergePending = { evidenceId, target, amount ->
                                app.expenseManager.resolvePendingMerge(evidenceId, target.id, amount, expected = target)
                            },
                            onCreateNewFromPending = { evidenceId ->
                                app.expenseManager.resolvePendingCreateNew(evidenceId)
                            },
                            onIgnorePending = { evidenceId ->
                                app.expenseManager.resolvePendingIgnore(evidenceId)
                            },
                            onRetryFailed = { failedId ->
                                app.pipeline.retryFailedNotification(failedId)
                            },
                            onDeleteFailed = { failedId ->
                                app.store.deleteFailedNotification(failedId)
                            },
                            onUpdateMonthlyBudget = { newBudget ->
                                app.settingsRepository.update { it.copy(monthlyBudgetMinor = newBudget) }
                            },
                            onDeleteExpense = { expenseId ->
                                app.expenseManager.deleteExpense(expenseId)
                            },
                            modifier = topLevelModifier
                        )
                    }

                    composable(Routes.FIXED) {
                        FixedExpenseScreen(
                            schedule = fixedSchedule,
                            now = now,
                            month = selectedMonth,
                            onOverview = { fixedPanel = FixedPanel.Overview },
                            onReview = { fixedPanel = FixedPanel.Review(it) },
                            onEdit = { openEntry(TransactionType.EXPENSE, plan = it) },
                            onAdd = { openEntry(TransactionType.EXPENSE, fixed = true) },
                            modifier = topLevelModifier
                        )
                    }

                    composable(Routes.STATS) {
                        StatsScreen(
                            selectedMonth = minOf(selectedMonth, YearMonth.from(today)),
                            onSelectMonth = shellViewModel::selectMonth,
                            expenses = expenses,
                            onOpenSettings = openSettings,
                            settingsBadge = settingsBadge,
                            onExpenseClick = { id -> navController.navigate(Routes.detail(id)) },
                            onAddExpense = { type -> openEntry(type) },
                            modifier = topLevelModifier
                        )
                    }

                    composable(Routes.SEARCH) {
                        SearchScreen(
                            expenses = expenses,
                            onBack = { navController.popBackStack() },
                            onExpenseClick = { id -> navController.navigate(Routes.detail(id)) }
                        )
                    }

                    composable(Routes.SETTINGS) {
                        SettingsHomeScreen(
                            onOpenFixed = { navController.popBackStack(Routes.HOME, false); openTab(Routes.FIXED) },
                            settings = settings,
                            permissionStatus = permissionStatus,
                            memoryCount = memories.size,
                            updateState = updateState,
                            badgeRelease = badgeRelease,
                            onOpenPermissionSheet = { showPermissionSheet = true },
                            onOpenAutoCapture = {
                                navController.navigate(Routes.SETTINGS_AUTO_CAPTURE) { launchSingleTop = true }
                            },
                            onOpenMonitoredApps = {
                                navController.navigate(Routes.SETTINGS_MONITORED_APPS) { launchSingleTop = true }
                            },
                            onOpenAiModel = {
                                navController.navigate(Routes.SETTINGS_AI_MODEL) { launchSingleTop = true }
                            },
                            onOpenMemory = {
                                navController.navigate(Routes.SETTINGS_MEMORY) { launchSingleTop = true }
                            },
                            onOpenAppearance = {
                                navController.navigate(Routes.SETTINGS_APPEARANCE) { launchSingleTop = true }
                            },
                            onOpenAbout = {
                                navController.navigate(Routes.SETTINGS_ABOUT) { launchSingleTop = true }
                            },
                            onBack = { popBackFrom(Routes.SETTINGS) }
                        )
                    }

                    composable(Routes.SETTINGS_AUTO_CAPTURE) {
                        AutoCaptureSettingsScreen(
                            settings = settings,
                            permissionStatus = permissionStatus,
                            onRefreshPermissions = onRefreshPermissions,
                            onOpenPermissionSheet = { showPermissionSheet = true },
                            onOpenMonitoredApps = {
                                navController.navigate(Routes.SETTINGS_MONITORED_APPS) { launchSingleTop = true }
                            },
                            onUpdateSettings = { transform -> app.settingsRepository.update(transform) },
                            onNotice = showNotice,
                            onBack = { popBackFrom(Routes.SETTINGS_AUTO_CAPTURE) }
                        )
                    }

                    composable(Routes.SETTINGS_MONITORED_APPS) {
                        MonitoredAppsSettingsScreen(
                            installedAppSource = app.installedAppSource,
                            settingsRepository = app.settingsRepository,
                            selectedPackages = settings.monitoredPackages,
                            onTogglePackage = { pkg, enabled ->
                                app.settingsRepository.update { cur ->
                                    val next = if (enabled) cur.monitoredPackages + pkg else cur.monitoredPackages - pkg
                                    cur.copy(monitoredPackages = next)
                                }
                            },
                            onBack = { popBackFrom(Routes.SETTINGS_MONITORED_APPS) }
                        )
                    }

                    composable(Routes.SETTINGS_AI_MODEL) {
                        AiModelSettingsScreen(
                            settings = settings,
                            onUpdateSettings = { transform -> app.settingsRepository.update(transform) },
                            onFetchModels = { config -> app.aiTransport.fetchModels(config) },
                            onTestMultimodalConnection = { config -> app.aiTransport.testMultimodalConnection(config) },
                            onNotice = showNotice,
                            onBack = { popBackFrom(Routes.SETTINGS_AI_MODEL) }
                        )
                    }

                    composable(Routes.SETTINGS_MEMORY) {
                        MemorySettingsScreen(
                            memories = memories,
                            onDeleteMemory = { id -> scope.launch { app.store.deleteMemory(id) } },
                            onClearMemories = {
                                scope.launch {
                                    app.store.clearAllMemories()
                                    showNotice("已清空记账记忆")
                                }
                            },
                            onBack = { popBackFrom(Routes.SETTINGS_MEMORY) }
                        )
                    }

                    composable(Routes.SETTINGS_APPEARANCE) {
                        AppearanceSettingsScreen(
                            selectedPalette = settings.themePalette,
                            onSelectPalette = { palette -> app.settingsRepository.update { it.copy(themePalette = palette) } },
                            onBack = { popBackFrom(Routes.SETTINGS_APPEARANCE) }
                        )
                    }

                    composable(Routes.SETTINGS_ABOUT) {
                        val logRevision by app.logStore.revision.collectAsStateWithLifecycle()
                        val logSizeBytes by produceState(0L, logRevision) {
                            value = withContext(Dispatchers.IO) { app.logStore.totalSizeBytes() }
                        }
                        AboutSettingsScreen(
                            expenses = expenses,
                            includePreRelease = settings.includePreReleaseUpdates,
                            updateState = updateState,
                            badgeRelease = badgeRelease,
                            logSizeBytes = logSizeBytes,
                            onCheckUpdate = { app.updateManager.checkForUpdate(manual = true) },
                            onOpenUpdateSheet = { app.updateManager.openUpdateSheet() },
                            onTogglePreRelease = { enabled ->
                                app.settingsRepository.update { it.copy(includePreReleaseUpdates = enabled) }
                                app.updateManager.onPreReleaseChannelChanged(enabled)
                            },
                            onOpenLogs = {
                                navController.navigate(Routes.SETTINGS_LOGS) { launchSingleTop = true }
                            },
                            onBack = { popBackFrom(Routes.SETTINGS_ABOUT) }
                        )
                    }

                    composable(Routes.SETTINGS_LOGS) {
                        RuntimeLogsScreen(
                            logStore = app.logStore,
                            settings = settings,
                            permissionStatus = permissionStatus,
                            onShowNotice = showNotice,
                            onBack = { popBackFrom(Routes.SETTINGS_LOGS) }
                        )
                    }

                    composable(
                        route = Routes.DETAIL,
                        arguments = listOf(navArgument("expenseId") { type = NavType.LongType })
                    ) { entry ->
                        val expenseId = entry.arguments?.getLong("expenseId") ?: -1L
                        val expense by remember(expenseId) { app.store.observeExpense(expenseId) }
                            .collectAsStateWithLifecycle(initialValue = null)

                        ExpenseDetailScreen(
                            expense = expense,
                            otherExpenses = expenses,
                            customPaymentMethods = settings.customPaymentMethods,
                            onAddCustomPaymentMethod = customOptions::addPaymentMethod,
                            onRemoveCustomPaymentMethod = customOptions::removePaymentMethod,
                            onBack = { navController.popBackStack() },
                            onSave = { txType, amountMinor, currency, merchant, p, s, itemSummary, method, note, occurredAt ->
                                app.expenseManager.updateExpense(
                                    expenseId = expenseId,
                                    transactionType = txType,
                                    amountMinor = amountMinor,
                                    currency = currency,
                                    merchant = merchant,
                                    categoryPrimary = p,
                                    categorySecondary = s,
                                    itemSummary = itemSummary,
                                    fundingAccount = method,
                                    note = note,
                                    occurredAt = occurredAt
                                )
                            },
                            onDelete = { app.expenseManager.deleteExpense(expenseId) },
                            onMergeIntoOther = { targetId ->
                                app.expenseManager.mergeTwoExpenses(sourceExpenseId = expenseId, targetExpenseId = targetId)
                            },
                            onOpenExpense = { targetId ->
                                navController.navigate(Routes.detail(targetId)) {
                                    // 合并后替换当前账单，保留来源页面及其筛选与滚动位置。
                                    popUpTo(Routes.DETAIL) { inclusive = true }
                                }
                            }
                        )
                    }

                    composable(Routes.ENTRY) {
                        fun returnToPlans(message: String) {
                            popBackFrom(Routes.ENTRY)
                            openTab(Routes.FIXED)
                            showNotice(message)
                        }
                        EntryScreen(
                            viewModel = capture,
                            expenses = expenses,
                            pinned = settings.pinnedCategories,
                            onUpdatePins = { pins -> app.settingsRepository.update { it.copy(pinnedCategories = pins) } },
                            customPaymentMethods = settings.customPaymentMethods,
                            onAddCustomPaymentMethod = customOptions::addPaymentMethod,
                            onRemoveCustomPaymentMethod = customOptions::removePaymentMethod,
                            autoLaunchPicker = launchPicker,
                            sharedImageUris = sharedImageUris,
                            onClearSharedImages = shellViewModel::clearSharedImageUris,
                            onBack = { popBackFrom(Routes.ENTRY) },
                            onSave = ::saveDraft,
                            onSavePlan = { plan ->
                                app.fixedExpenses.save(plan)
                                returnToPlans(if (plan.id == 0L) "已添加固定支出，到期后请确认入账" else "已更新固定支出")
                            },
                            onRemovePlan = { plan ->
                                app.fixedExpenses.remove(plan)
                                returnToPlans("已删除计划，已入账的账单不变")
                            }
                        )
                    }
                }

                AnimatedVisibility(
                    visible = isTopLevelRoute,
                    enter = fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)),
                    exit = fadeOut(LedgerMotion.fadeSpec()),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    val colors = MaterialTheme.colorScheme
                    val tabColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.primary, selectedTextColor = colors.primary,
                        indicatorColor = Color.Transparent
                    )
                    NavigationBar(containerColor = colors.surfaceContainer, tonalElevation = 0.dp) {
                        NavigationBarItem(
                            colors = tabColors,
                            selected = currentRoute == Routes.HOME,
                            onClick = {
                                if (navController.currentDestination?.route != Routes.HOME) {
                                    // 起始目的地可能映射到离开 Tab 的已保存栈，直接返回现有首页条目。
                                    navController.popBackStack(Routes.HOME, inclusive = false, saveState = true)
                                }
                            },
                            icon = { Icon(Icons.AutoMirrored.Rounded.ReceiptLong, contentDescription = null) },
                            label = { Text("明细") }
                        )
                        NavigationBarItem(
                            colors = tabColors,
                            selected = currentRoute == Routes.FIXED,
                            onClick = { openTab(Routes.FIXED) },
                            icon = { Icon(Icons.Rounded.Repeat, contentDescription = null) },
                            label = { Text("固定") }
                        )
                        Button(
                            onClick = { openEntry(TransactionType.EXPENSE) },
                            modifier = Modifier.height(48.dp),
                            elevation = ButtonDefaults.buttonElevation(defaultElevation = 3.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("记一笔", style = MaterialTheme.typography.titleSmall)
                        }
                        NavigationBarItem(
                            colors = tabColors,
                            selected = false,
                            enabled = false,
                            onClick = {},
                            icon = { Icon(Icons.Rounded.GridView, contentDescription = null) },
                            label = { Text("更多") }
                        )
                        NavigationBarItem(
                            colors = tabColors,
                            selected = currentRoute == Routes.STATS,
                            onClick = { openTab(Routes.STATS) },
                            icon = { Icon(Icons.Rounded.Insights, contentDescription = null) },
                            label = { Text("统计") }
                        )

                    }
                }
            }

            fixedPanel?.let { panel ->
                FixedExpenseSheet(
                    panel, app.fixedExpenses, fixedSchedule, expenses, selectedDate, now,
                    onAdd = { openEntry(TransactionType.EXPENSE, fixed = true, date = selectedDate) },
                    onEdit = { openEntry(TransactionType.EXPENSE, plan = it) },
                    onManage = { fixedPanel = null; openTab(Routes.FIXED) },
                    onPanel = { fixedPanel = it },
                    onDay = { date ->
                        fixedPanel = null
                        shellViewModel.selectDate(date)
                        if (currentRoute != Routes.HOME) navController.popBackStack(Routes.HOME, false)
                    }
                )
            }
            if (showPermissionSheet) {
                PermissionChecklistSheet(
                    status = permissionStatus,
                    onRefreshPermissions = onRefreshPermissions,
                    onDismiss = { showPermissionSheet = false }
                )
            }

            if (updateSheetVisible) {
                AppUpdateSheet(
                    state = updateState,
                    onStartDownload = { app.updateManager.startDownload() },
                    onCancelDownload = { app.updateManager.cancelDownload() },
                    onMinimizeToBackground = { app.updateManager.minimizeToBackground() },
                    onInstallNow = {
                        when (val outcome = app.updateManager.triggerInstall(context)) {
                            AppUpdateManager.InstallTriggerOutcome.InstallerLaunched -> {
                                app.updateManager.dismissSheet()
                            }
                            AppUpdateManager.InstallTriggerOutcome.PermissionRequested -> {
                                showNotice("请开启「安装未知应用」后返回继续安装")
                            }
                            AppUpdateManager.InstallTriggerOutcome.FileMissing -> {
                                showNotice("安装包缓存已失效，请重新下载")
                            }
                            is AppUpdateManager.InstallTriggerOutcome.Failed -> {
                                showNotice(outcome.reason)
                            }
                        }
                    },
                    onRetryCheck = { app.updateManager.checkForUpdate(manual = true) },
                    onIgnoreVersion = { app.updateManager.ignoreCurrentRelease() },
                    onOpenInBrowser = { url -> AppUpdateInstaller.openInBrowser(context, url) },
                    onDismiss = { app.updateManager.dismissSheet() }
                )
            }

            val bottomNavBarHeight = if (isTopLevelRoute) 80.dp else 0.dp
            SnackbarHost(
                hostState = appSnackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = bottomNavBarHeight)
                    .consumeWindowInsets(PaddingValues(bottom = bottomNavBarHeight))
                    .imePadding()
                    .padding(bottom = if (isTopLevelRoute) 8.dp else 16.dp)
            )
        }
    }
}

private class CustomOptionCallbacks(private val settingsRepository: SettingsRepository) {
    fun addPaymentMethod(value: String) = settingsRepository.update {
        it.copy(customPaymentMethods = (it.customPaymentMethods + value).distinct())
    }

    fun removePaymentMethod(value: String) = settingsRepository.update {
        it.copy(customPaymentMethods = it.customPaymentMethods.filterNot { option -> option == value })
    }
}
