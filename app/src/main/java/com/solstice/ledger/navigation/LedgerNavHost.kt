package com.solstice.ledger.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import com.solstice.ledger.core.model.PendingExpenseDraft
import com.solstice.ledger.feature.budget.BudgetScreen
import com.solstice.ledger.feature.entry.EntryScreen
import com.solstice.ledger.feature.entry.CaptureEntryUiState
import com.solstice.ledger.feature.home.FixedExpenseScreen
import com.solstice.ledger.core.store.FixedPlan
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.solstice.ledger.LedgerApp
import com.solstice.ledger.core.design.PermissionChecklistSheet
import com.solstice.ledger.core.design.SharedAxisSlide
import com.solstice.ledger.core.design.slideAndFadeIn
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.AppUpdateUiState
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.feature.detail.ExpenseDetailScreen
import com.solstice.ledger.feature.entry.CaptureDraftViewModel
import com.solstice.ledger.feature.home.HomeScreen
import com.solstice.ledger.core.store.DueExpense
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val STATS = "stats"
    const val BUDGET = "budget"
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

    val TOP_LEVEL = setOf(HOME, STATS, BUDGET, SETTINGS)

    fun detail(expenseId: Long) = "detail/$expenseId"

}

@Composable
internal fun LedgerNavHost(
    navController: NavHostController,
    startDestination: String,
    builder: NavGraphBuilder.() -> Unit
) {
    val slide = with(LocalDensity.current) { SharedAxisSlide.roundToPx() }
    fun enter(from: String?, to: String?, direction: Int) =
        if (from in Routes.TOP_LEVEL && to in Routes.TOP_LEVEL) LedgerMotion.swapIn
        else slideAndFadeIn(direction * slide)

    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = Modifier.fillMaxSize(),
        enterTransition = { enter(initialState.destination.route, targetState.destination.route, 1) },
        popEnterTransition = { enter(initialState.destination.route, targetState.destination.route, -1) },
        exitTransition = { LedgerMotion.swapOut },
        popExitTransition = { LedgerMotion.swapOut },
        builder = builder
    )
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
    var statsType by rememberSaveable { mutableStateOf(TransactionType.EXPENSE) }
    var fixedMonth by rememberSaveable(selectedMonth) { mutableStateOf(selectedMonth) }
    var budgetCurrency by rememberSaveable { mutableStateOf("CNY") }
    var budgetMonth by rememberSaveable { mutableStateOf<YearMonth?>(null) }
    var review by remember { mutableStateOf<DueExpense?>(null) }
    var now by remember { mutableStateOf(LocalDateTime.now().withSecond(0).withNano(0)) }
    val today = now.toLocalDate()
    val thisMonth = YearMonth.from(today)
    LaunchedEffect(thisMonth) {
        if (budgetMonth == thisMonth) budgetMonth = null
    }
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

    val settings by app.settingsRepository.settings.collectAsStateWithLifecycle()
    val budgets = app.settingsRepository.budgets
    val budgetBook by budgets.book.collectAsStateWithLifecycle()
    val updateState by app.updateManager.state.collectAsStateWithLifecycle()
    val updateSheetVisible by app.updateManager.sheetVisible.collectAsStateWithLifecycle()
    val badgeRelease by app.updateManager.badgeRelease.collectAsStateWithLifecycle()
    val expensesOrNull by remember { app.store.observeExpenses() }
        .collectAsStateWithLifecycle(initialValue = null)
    val memories by remember { app.store.observeMemories() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val visibleMemories = remember(memories) { memories.filterNot { it.type == MemoryType.OWN_CARD_LAST4 } }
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
    fun openFromHome(route: String) {
        val current = navController.currentDestination?.route
        if (current == route) return
        if (route == Routes.HOME) {
            navController.popBackStack(Routes.HOME, inclusive = false, saveState = current in Routes.TOP_LEVEL)
            return
        }
        navController.navigate(route) {
            popUpTo(Routes.HOME) { saveState = current in Routes.TOP_LEVEL }
            launchSingleTop = true
            restoreState = route in Routes.TOP_LEVEL
        }
    }

    fun openEntry(
        type: TransactionType, pick: Boolean = false, fixed: Boolean = false,
        date: LocalDate? = null, plan: FixedPlan? = null, currency: String = "CNY"
    ) {
        review = null
        val entryDate = date ?: if (currentRoute == Routes.HOME && !pick && sharedImageUris.isEmpty()) {
            selectedDate.takeIf { it < today }
        } else null
        val millis = entryDate?.atTime(LocalTime.now())?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
        capture.start(if (plan != null) CaptureEntryUiState.edit(plan) else CaptureEntryUiState.newEntry(
            type, millis ?: System.currentTimeMillis(), fixed, currency
        ))
        launchPicker = pick
        navController.navigate(Routes.ENTRY) { launchSingleTop = true }
    }

    fun addEntry() {
        when (currentRoute) {
            Routes.FIXED -> {
                val start = if (fixedSchedule.plans.isEmpty() || fixedMonth == YearMonth.from(today)) today
                    else fixedMonth.atDay(minOf(selectedDate.dayOfMonth, fixedMonth.lengthOfMonth()))
                openEntry(TransactionType.EXPENSE, fixed = true, date = start)
            }
            Routes.STATS -> openEntry(statsType)
            Routes.BUDGET -> openEntry(TransactionType.EXPENSE, currency = budgetCurrency)
            else -> openEntry(TransactionType.EXPENSE)
        }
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
            review = null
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

    val showBottomBar = currentRoute in Routes.TOP_LEVEL || currentRoute == Routes.FIXED
    val settingsBadge = badgeRelease != null || updateState is AppUpdateUiState.Downloading ||
        updateState is AppUpdateUiState.ReadyToInstall ||
        (settings.listenerEnabled && (!permissionStatus.notificationListenerGranted || settings.monitoredPackages.isEmpty()))
    suspend fun saveDraft(finalDraft: PendingExpenseDraft) {
        val newId = app.pipeline.saveDraft(finalDraft)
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
                LedgerNavHost(navController, startRoute) {
                    composable(Routes.ONBOARDING) {
                        OnboardingScreen(
                            settings = settings,
                            installedAppSource = app.installedAppSource,
                            settingsRepository = app.settingsRepository,
                            permissionStatus = permissionStatus,
                            onUpdateSettings = app.settingsRepository::update,
                            onFetchModels = app.aiTransport::fetchModels,
                            onTestMultimodalConnection = app.aiTransport::testMultimodalConnection,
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
                            onOpenPlans = { openFromHome(Routes.FIXED) },
                            onReviewFixed = { review = it },
                            onSelectMonth = shellViewModel::selectMonth,
                            recordedEvents = shellViewModel.recordedEvents,
                            expenses = expenses,
                            isLoading = expensesOrNull == null,
                            pendingEvidences = pendingEvidences,
                            failedItems = failedItems,
                            budgetBook = budgetBook,
                            onOpenBudget = { currency ->
                                budgetMonth = selectedMonth.takeUnless { it == thisMonth }
                                budgetCurrency = currency
                                openFromHome(Routes.BUDGET)
                            },
                            onExpenseClick = { id -> navController.navigate(Routes.detail(id)) },
                            onOpenSearch = { navController.navigate(Routes.SEARCH) { launchSingleTop = true } },
                            onReadSources = { id ->
                                app.store.getEvidencesForExpense(id).map { it.sourceName() }.distinct()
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
                            month = fixedMonth,
                            onBack = { popBackFrom(Routes.FIXED) },
                            expenses = expenses,
                            onMonthChange = { fixedMonth = it },
                            onExpenseClick = { id -> navController.navigate(Routes.detail(id)) },
                            onRestore = { decision ->
                                scope.launch {
                                    try {
                                        app.fixedExpenses.restore(decision)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        showNotice("恢复失败，请重试")
                                    }
                                }
                            },
                            onReview = { review = it },
                            onEdit = { openEntry(TransactionType.EXPENSE, plan = it) },
                            modifier = topLevelModifier
                        )
                    }

                    composable(Routes.STATS) {
                        StatsScreen(
                            selectedMonth = minOf(selectedMonth, YearMonth.from(today)),
                            onSelectMonth = shellViewModel::selectMonth,
                            expenses = expenses,
                            onExpenseClick = { id -> navController.navigate(Routes.detail(id)) },
                            type = statsType,
                            onTypeChange = { statsType = it },
                            modifier = topLevelModifier
                        )
                    }

                    composable(Routes.BUDGET) {
                        BudgetScreen(
                            book = budgetBook,
                            expenses = expenses,
                            schedule = fixedSchedule,
                            now = now,
                            month = budgetMonth ?: thisMonth,
                            currency = budgetCurrency,
                            onMonth = { month -> budgetMonth = month.takeUnless { it == thisMonth } },
                            onCurrency = { budgetCurrency = it },
                            onChange = budgets::edit,
                            onReview = { review = it },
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
                            settings = settings,
                            permissionStatus = permissionStatus,
                            memoryCount = visibleMemories.size,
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
                            onUpdateSettings = app.settingsRepository::update,
                            onNotice = showNotice,
                            onBack = { popBackFrom(Routes.SETTINGS_AUTO_CAPTURE) }
                        )
                    }

                    composable(Routes.SETTINGS_MONITORED_APPS) {
                        MonitoredAppsSettingsScreen(
                            installedAppSource = app.installedAppSource,
                            settingsRepository = app.settingsRepository,
                            selectedPackages = settings.monitoredPackages,
                            onBack = { popBackFrom(Routes.SETTINGS_MONITORED_APPS) }
                        )
                    }

                    composable(Routes.SETTINGS_AI_MODEL) {
                        AiModelSettingsScreen(
                            settings = settings,
                            onUpdateSettings = app.settingsRepository::update,
                            onFetchModels = app.aiTransport::fetchModels,
                            onTestMultimodalConnection = app.aiTransport::testMultimodalConnection,
                            onNotice = showNotice,
                            onBack = { popBackFrom(Routes.SETTINGS_AI_MODEL) }
                        )
                    }

                    composable(Routes.SETTINGS_MEMORY) {
                        MemorySettingsScreen(
                            memories = visibleMemories,
                            canClearMemories = memories.isNotEmpty(),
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
                        val evidences by remember(expenseId) { app.store.observeEvidencesForExpense(expenseId) }
                            .collectAsStateWithLifecycle(initialValue = emptyList())

                        ExpenseDetailScreen(
                            expense = expense,
                            evidences = evidences,
                            otherExpenses = expenses,
                            onBack = { navController.popBackStack() },
                            onSave = { txType, amountMinor, currency, merchant, p, s, note, occurredAt ->
                                app.expenseManager.updateExpense(
                                    expenseId = expenseId,
                                    transactionType = txType,
                                    amountMinor = amountMinor,
                                    currency = currency,
                                    merchant = merchant,
                                    categoryPrimary = p,
                                    categorySecondary = s,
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
                            openFromHome(Routes.FIXED)
                            showNotice(message)
                        }
                        EntryScreen(
                            viewModel = capture,
                            autoLaunchPicker = launchPicker,
                            sharedImageUris = sharedImageUris,
                            onClearSharedImages = shellViewModel::clearSharedImageUris,
                            onBack = { popBackFrom(Routes.ENTRY) },
                            onSave = ::saveDraft,
                            onSavePlan = { plan ->
                                app.fixedExpenses.save(plan)
                                if (plan.id == 0L) fixedMonth = YearMonth.from(plan.start())
                                returnToPlans(if (plan.id == 0L) "已添加定期支出" else "已更新定期支出")
                            },
                            onRemovePlan = { plan ->
                                app.fixedExpenses.remove(plan)
                                returnToPlans("已删除计划")
                            }
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showBottomBar,
                    enter = LedgerMotion.swapIn,
                    exit = LedgerMotion.swapOut,
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    LedgerBottomBar(currentRoute, settingsBadge, ::openFromHome, ::addEntry)
                }
            }

            review?.let { due ->
                FixedExpenseSheet(
                    due, app.fixedExpenses, fixedSchedule, expenses, now,
                    onEdit = { openEntry(TransactionType.EXPENSE, plan = it) },
                    onDismiss = { review = null },
                    onDay = { date ->
                        review = null
                        if (currentRoute != Routes.BUDGET) {
                            shellViewModel.selectDate(date)
                            if (currentRoute != Routes.HOME) navController.popBackStack(Routes.HOME, false)
                        }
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

            val bottomNavBarHeight = if (showBottomBar) 80.dp else 0.dp
            SnackbarHost(
                hostState = appSnackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = bottomNavBarHeight)
                    .consumeWindowInsets(PaddingValues(bottom = bottomNavBarHeight))
                    .imePadding()
                    .padding(bottom = if (showBottomBar) 8.dp else 16.dp)
            )
        }
    }
}
