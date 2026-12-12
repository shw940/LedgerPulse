package com.solstice.ledger.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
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
import com.solstice.ledger.feature.detail.CreateExpenseConfirmScreen
import com.solstice.ledger.feature.detail.ExpenseDetailScreen
import com.solstice.ledger.feature.entry.AddExpenseScreen
import com.solstice.ledger.feature.entry.CaptureDraftViewModel
import com.solstice.ledger.feature.home.HomeScreen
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
import com.solstice.ledger.feature.stats.CategoryTarget
import com.solstice.ledger.feature.stats.StatsPeriodType
import com.solstice.ledger.feature.update.AppUpdateInstaller
import com.solstice.ledger.feature.update.AppUpdateManager
import com.solstice.ledger.feature.update.AppUpdateSheet
import com.solstice.ledger.service.PermissionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

private object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val STATS = "stats"
    const val CATEGORY = "category/{primary}/{currency}/{type}/{period}/{month}/{week}/{year}"

    fun category(target: CategoryTarget) = with(target) {
        "category/${Uri.encode(primary)}/${Uri.encode(currency)}/${type.name}/${period.name}/$month/$week/$year"
    }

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
    const val ADD = "add?autoPick={autoPick}&type={type}"
    const val CREATE_CONFIRM = "create_confirm"

    val TOP_LEVEL = setOf(HOME, STATS, SETTINGS)

    fun detail(expenseId: Long) = "detail/$expenseId"
    fun add(autoPick: Boolean = false, type: TransactionType = TransactionType.EXPENSE) =
        "add?autoPick=$autoPick&type=${type.name}"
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
    val selectedMonth by shellViewModel.selectedMonth.collectAsStateWithLifecycle()
    val sharedImageUris by shellViewModel.sharedImageUris.collectAsStateWithLifecycle()
    val deepLinkExpenseId by shellViewModel.deepLinkExpenseId.collectAsStateWithLifecycle()
    val openScreenshotCapture by shellViewModel.openScreenshotCapture.collectAsStateWithLifecycle()
    val openUpdateFromNotification by shellViewModel.openUpdateFromNotification.collectAsStateWithLifecycle()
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

    LaunchedEffect(navReady, sharedImageUris, currentRoute) {
        if (navReady && sharedImageUris.isNotEmpty() && currentRoute != Routes.ADD) {
            navController.navigate(Routes.add(autoPick = false)) {
                popUpTo(Routes.HOME) { inclusive = false }
                launchSingleTop = true
            }
        }
    }
    LaunchedEffect(navReady, openScreenshotCapture) {
        if (navReady && openScreenshotCapture) {
            shellViewModel.setOpenScreenshotCapture(false)
            navController.navigate(Routes.add(autoPick = true)) { launchSingleTop = true }
        }
    }
    LaunchedEffect(navReady, deepLinkExpenseId) {
        if (navReady && deepLinkExpenseId != null) {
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
    val expenses = loadedExpenses.orEmpty()

    // 顶层三页各自拥有原生 MD3 TopAppBar 消费状态栏，此处固定底部导航栏占位边距，切页零跳动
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
                            selectedMonth = selectedMonth,
                            onSelectMonth = shellViewModel::selectMonth,
                            recordedEvents = shellViewModel.recordedEvents,
                            expenses = expenses,
                            isLoading = expensesOrNull == null,
                            pendingEvidences = pendingEvidences,
                            failedItems = failedItems,
                            hasListenerPermission = permissionStatus.notificationListenerGranted,
                            hasMonitoredApps = !settings.listenerEnabled || settings.monitoredPackages.isNotEmpty(),
                            monthlyBudgetMinor = settings.monthlyBudgetMinor,
                            onExpenseClick = { id -> navController.navigate(Routes.detail(id)) },
                            onOpenSearch = { navController.navigate(Routes.SEARCH) { launchSingleTop = true } },
                            onOpenListenerPermission = { showPermissionSheet = true },
                            onOpenMonitoredApps = {
                                navController.navigate(Routes.SETTINGS_MONITORED_APPS) { launchSingleTop = true }
                            },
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
                            onAddExpense = { navController.navigate(Routes.add()) },
                            onUpdateMonthlyBudget = { newBudget ->
                                app.settingsRepository.update { it.copy(monthlyBudgetMinor = newBudget) }
                            },
                            onDeleteExpense = { expenseId ->
                                app.expenseManager.deleteExpense(expenseId)
                            },
                            modifier = topLevelModifier
                        )
                    }

                    composable(Routes.STATS) {
                        StatsScreen(
                            selectedMonth = selectedMonth,
                            onSelectMonth = shellViewModel::selectMonth,
                            expenses = expenses,
                            onCategoryClick = { navController.navigate(Routes.category(it)) },
                            onExpenseClick = { id -> navController.navigate(Routes.detail(id)) },
                            onAddExpense = { type -> navController.navigate(Routes.add(type = type)) },
                            modifier = topLevelModifier
                        )
                    }

                    composable(Routes.CATEGORY) { entry ->
                        val target = remember(entry) {
                            val args = requireNotNull(entry.arguments)
                            CategoryTarget(
                                primary = requireNotNull(args.getString("primary")),
                                currency = requireNotNull(args.getString("currency")),
                                type = TransactionType.fromName(args.getString("type")),
                                period = StatsPeriodType.valueOf(requireNotNull(args.getString("period"))),
                                month = YearMonth.parse(args.getString("month")),
                                week = LocalDate.parse(args.getString("week")),
                                year = requireNotNull(args.getString("year")).toInt()
                            )
                        }
                        // 分类详情的月份只属于当前导航条目，不回写明细页。
                        var month by rememberSaveable { mutableStateOf(target.month) }
                        StatsScreen(
                            selectedMonth = month,
                            onSelectMonth = { month = it },
                            expenses = expenses,
                            category = target,
                            onBack = { navController.popBackStack() },
                            onExpenseClick = { id -> navController.navigate(Routes.detail(id)) }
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
                            modifier = topLevelModifier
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

                    composable(
                        route = Routes.ADD,
                        arguments = listOf(
                            navArgument("autoPick") {
                                type = NavType.BoolType
                                defaultValue = false
                            },
                            navArgument("type") {
                                type = NavType.StringType
                                defaultValue = TransactionType.EXPENSE.name
                            }
                        )
                    ) { entry ->
                        val autoPick = entry.arguments?.getBoolean("autoPick") ?: false
                        val captureViewModel: CaptureDraftViewModel = viewModel(
                            viewModelStoreOwner = entry,
                            factory = CaptureDraftViewModel.factory(
                                context.applicationContext,
                                app.expenseAiAssist::extractFromScreenshots,
                                initialType = TransactionType.fromName(entry.arguments?.getString("type"))
                            )
                        )
                        AddExpenseScreen(
                            viewModel = captureViewModel,
                            autoLaunchPicker = autoPick,
                            sharedImageUris = sharedImageUris,
                            onClearSharedImages = shellViewModel::clearSharedImageUris,
                            onBack = { navController.popBackStack() },
                            onNavigateToConfirm = {
                                navController.navigate(Routes.CREATE_CONFIRM) {
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(Routes.CREATE_CONFIRM) { entry ->
                        val addEntry = remember(entry) {
                            runCatching { navController.getBackStackEntry(Routes.ADD) }.getOrNull()
                        }
                        if (addEntry == null) {
                            LaunchedEffect(entry) {
                                if (navController.currentBackStackEntry == entry) navController.popBackStack()
                            }
                            return@composable
                        }
                        val captureViewModel: CaptureDraftViewModel = viewModel(
                            viewModelStoreOwner = addEntry,
                            factory = CaptureDraftViewModel.factory(context.applicationContext, app.expenseAiAssist::extractFromScreenshots)
                        )
                        val captureState by captureViewModel.uiState.collectAsStateWithLifecycle()
                        CreateExpenseConfirmScreen(
                            pendingDraft = captureState.pendingDraft,
                            customPaymentMethods = settings.customPaymentMethods,
                            onAddCustomPaymentMethod = customOptions::addPaymentMethod,
                            onRemoveCustomPaymentMethod = customOptions::removePaymentMethod,
                            onDraftChange = captureViewModel::updatePendingDraft,
                            onBack = { navController.popBackStack() },
                            onCommitDraft = { finalDraft ->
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
                                if (!navController.popBackStack(Routes.HOME, inclusive = false)) {
                                    navController.navigate(Routes.HOME) { launchSingleTop = true }
                                }
                            }
                        )
                    }
                }

                // 顶层 3-Tab 底部导航栏（独立覆盖层，显隐不引起内容区重排跳动）
                AnimatedVisibility(
                    visible = isTopLevelRoute,
                    enter = fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)),
                    exit = fadeOut(LedgerMotion.fadeSpec()),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = currentRoute == Routes.HOME,
                            onClick = {
                                if (navController.currentDestination?.route != Routes.HOME) {
                                    // 起始目的地可能映射到离开 Tab 的已保存栈，直接返回现有首页条目。
                                    navController.popBackStack(Routes.HOME, inclusive = false, saveState = true)
                                }
                            },
                            icon = { Icon(Icons.AutoMirrored.Rounded.ReceiptLong, contentDescription = "明细") },
                            label = { Text("明细") }
                        )
                        NavigationBarItem(
                            selected = currentRoute == Routes.STATS,
                            onClick = {
                                navController.navigate(Routes.STATS) {
                                    popUpTo(Routes.HOME) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(Icons.Rounded.Insights, contentDescription = "统计") },
                            label = { Text("统计") }
                        )
                        val showSettingsUpdateBadge = badgeRelease != null ||
                            updateState is AppUpdateUiState.Downloading ||
                            updateState is AppUpdateUiState.ReadyToInstall
                        NavigationBarItem(
                            selected = currentRoute == Routes.SETTINGS,
                            onClick = {
                                navController.navigate(Routes.SETTINGS) {
                                    popUpTo(Routes.HOME) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (showSettingsUpdateBadge) {
                                            Badge()
                                        }
                                    }
                                ) {
                                    Icon(Icons.Rounded.Tune, contentDescription = "设置")
                                }
                            },
                            label = { Text("设置") }
                        )
                    }
                }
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
