package com.solstice.ledger

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.solstice.ledger.data.importing.BatchSourcePreprocessor
import com.solstice.ledger.data.update.AppUpdateInstaller
import com.solstice.ledger.data.update.AppUpdateManager
import com.solstice.ledger.domain.model.LedgerTimeFormatters
import com.solstice.ledger.domain.model.MoneyFormatters
import com.solstice.ledger.domain.update.AppUpdateUiState
import com.solstice.ledger.service.NotificationPermissionHelper
import com.solstice.ledger.service.PermissionStatus
import com.solstice.ledger.ui.capture.AddExpenseScreen
import com.solstice.ledger.ui.components.LedgerPeriodState
import com.solstice.ledger.ui.components.PermissionChecklistSheet
import com.solstice.ledger.ui.detail.CreateExpenseConfirmScreen
import com.solstice.ledger.ui.detail.ExpenseDetailScreen
import com.solstice.ledger.ui.detail.PendingExpenseDraft
import com.solstice.ledger.ui.home.BatchImportedEvent
import com.solstice.ledger.ui.home.HomeScreen
import com.solstice.ledger.ui.home.LedgerUiEvents
import com.solstice.ledger.ui.home.RecordedExpenseEvent
import com.solstice.ledger.ui.importing.BatchImportScreen
import com.solstice.ledger.ui.onboarding.OnboardingScreen
import com.solstice.ledger.ui.search.SearchScreen
import com.solstice.ledger.ui.settings.SettingsScreen
import com.solstice.ledger.ui.stats.StatsScreen
import com.solstice.ledger.ui.theme.LedgerExpressiveTheme
import com.solstice.ledger.ui.theme.LedgerMotion
import com.solstice.ledger.ui.update.AppUpdateSheet
import kotlinx.coroutines.launch
import java.time.YearMonth

class MainActivity : ComponentActivity() {

    private val sharedImageUrisState = mutableStateOf<List<Uri>>(emptyList())
    private val sharedImportFileUrisState = mutableStateOf<List<Uri>>(emptyList())
    private val deepLinkExpenseIdState = mutableStateOf<Long?>(null)
    private val openScreenshotCaptureState = mutableStateOf(false)
    private val openUpdateFromNotificationState = mutableStateOf<Pair<Boolean, String?>>(false to null)
    private val permissionStatusState = mutableStateOf(PermissionStatus())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        handleIncomingIntent(intent)
        refreshPermissions()

        val app = application as LedgerApp

        setContent {
            val appSettings by app.settingsRepository.settings.collectAsStateWithLifecycle()
            LedgerExpressiveTheme(palette = appSettings.themePalette) {
                LedgerAppRoot(
                    app = app,
                    permissionStatus = permissionStatusState.value,
                    onRefreshPermissions = { refreshPermissions() },
                    sharedImageUris = sharedImageUrisState.value,
                    onClearSharedImages = { sharedImageUrisState.value = emptyList() },
                    sharedImportFileUris = sharedImportFileUrisState.value,
                    onClearSharedImportFiles = { sharedImportFileUrisState.value = emptyList() },
                    deepLinkExpenseId = deepLinkExpenseIdState.value,
                    onClearDeepLinkExpense = { deepLinkExpenseIdState.value = null },
                    openScreenshotCapture = openScreenshotCaptureState.value,
                    onClearOpenScreenshotCapture = { openScreenshotCaptureState.value = false },
                    openUpdateFromNotification = openUpdateFromNotificationState.value,
                    onClearOpenUpdateFromNotification = { openUpdateFromNotificationState.value = false to null }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as LedgerApp).updateManager.setAppInForeground(true)
    }

    override fun onStop() {
        super.onStop()
        (application as LedgerApp).updateManager.setAppInForeground(false)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        (application as LedgerApp).updateManager.onActivityResumed(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun refreshPermissions() {
        val status = NotificationPermissionHelper.readStatus(this)
        permissionStatusState.value = status
        if (status.notificationListenerGranted) {
            NotificationPermissionHelper.requestRebindIfPermitted(this)
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null) {
                sharedImageUrisState.value = listOf(uri)
            }
        } else if (intent.action == Intent.ACTION_SEND_MULTIPLE && intent.type?.startsWith("image/") == true) {
            val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            if (!uris.isNullOrEmpty()) {
                sharedImageUrisState.value = uris.take(5)
            }
        } else if (intent.action == Intent.ACTION_SEND) {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null && BatchSourcePreprocessor.isSupportedFileIntent(intent.type, uri)) {
                sharedImportFileUrisState.value = listOf(uri)
            }
        } else if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            val valid = uris.orEmpty().filter { BatchSourcePreprocessor.isSupportedFileIntent(intent.type, it) }
            if (valid.isNotEmpty()) {
                sharedImportFileUrisState.value = valid
            }
        } else if (intent.action == Intent.ACTION_VIEW) {
            val uri = intent.data
            if (uri != null && BatchSourcePreprocessor.isSupportedFileIntent(intent.type, uri)) {
                sharedImportFileUrisState.value = listOf(uri)
            }
        }

        val expenseId = intent.getLongExtra(EXTRA_OPEN_EXPENSE_ID, -1L)
        if (expenseId > 0L) {
            deepLinkExpenseIdState.value = expenseId
            intent.removeExtra(EXTRA_OPEN_EXPENSE_ID)
        }

        if (intent.getBooleanExtra(EXTRA_OPEN_SCREENSHOT_CAPTURE, false)) {
            openScreenshotCaptureState.value = true
            intent.removeExtra(EXTRA_OPEN_SCREENSHOT_CAPTURE)
        }

        if (intent.getBooleanExtra(EXTRA_OPEN_UPDATE_SHEET, false)) {
            val apkPath = intent.getStringExtra(EXTRA_UPDATE_APK_PATH)
            openUpdateFromNotificationState.value = true to apkPath
            intent.removeExtra(EXTRA_OPEN_UPDATE_SHEET)
            intent.removeExtra(EXTRA_UPDATE_APK_PATH)
        }
    }

    companion object {
        const val EXTRA_OPEN_EXPENSE_ID = "extra_open_expense_id"
        const val EXTRA_OPEN_SCREENSHOT_CAPTURE = "extra_open_screenshot_capture"
        const val EXTRA_OPEN_UPDATE_SHEET = "extra_open_update_sheet"
        const val EXTRA_UPDATE_APK_PATH = "extra_update_apk_path"
    }
}

private object Routes {
    const val HOME = "home"
    const val STATS = "stats"
    const val SETTINGS = "settings"
    const val SEARCH = "search"
    const val BATCH_IMPORT = "batch_import"
    const val DETAIL = "detail/{expenseId}"
    const val ADD = "add?autoPick={autoPick}"
    const val CREATE_CONFIRM = "create_confirm"

    val TOP_LEVEL = setOf(HOME, STATS, SETTINGS)

    fun detail(expenseId: Long) = "detail/$expenseId"
    fun add(autoPick: Boolean = false) = "add?autoPick=$autoPick"
}

@Composable
private fun LedgerAppRoot(
    app: LedgerApp,
    permissionStatus: PermissionStatus,
    onRefreshPermissions: () -> Unit,
    sharedImageUris: List<Uri>,
    onClearSharedImages: () -> Unit,
    sharedImportFileUris: List<Uri>,
    onClearSharedImportFiles: () -> Unit,
    deepLinkExpenseId: Long?,
    onClearDeepLinkExpense: () -> Unit,
    openScreenshotCapture: Boolean,
    onClearOpenScreenshotCapture: () -> Unit,
    openUpdateFromNotification: Pair<Boolean, String?>,
    onClearOpenUpdateFromNotification: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateSnackbarHostState = remember { SnackbarHostState() }
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    var showPermissionSheet by remember { mutableStateOf(false) }
    var pendingCreateDraft by remember { mutableStateOf<PendingExpenseDraft?>(null) }

    val settings by app.settingsRepository.settings.collectAsStateWithLifecycle()
    val updateState by app.updateManager.state.collectAsStateWithLifecycle()
    val updateSheetVisible by app.updateManager.sheetVisible.collectAsStateWithLifecycle()
    val badgeRelease by app.updateManager.badgeRelease.collectAsStateWithLifecycle()
    val expensesOrNull by remember { app.store.observeExpenses() }
        .collectAsStateWithLifecycle(initialValue = null)
    val pendingEvidences by remember { app.store.observePendingEvidences() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val failedItems by remember { app.store.observeFailedNotifications() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    // 一旦进入首次启动引导，保持引导会话直到用户完成或跳过（防止在第二步保存 API Key 时被提前踢出）
    var onboardingSessionActive by rememberSaveable { mutableStateOf(false) }

    val loadedExpenses = expensesOrNull
    val shouldStartOnboarding = !settings.onboardingCompleted &&
        loadedExpenses != null &&
        loadedExpenses.isEmpty() &&
        !settings.modelConfig.isConfigured

    LaunchedEffect(
        settings.onboardingCompleted,
        settings.modelConfig.isConfigured,
        loadedExpenses,
        onboardingSessionActive
    ) {
        if (settings.onboardingCompleted) {
            onboardingSessionActive = false
        } else if (loadedExpenses != null && !onboardingSessionActive) {
            if (loadedExpenses.isNotEmpty() || settings.modelConfig.isConfigured) {
                app.settingsRepository.update { it.copy(onboardingCompleted = true) }
            } else {
                onboardingSessionActive = true
            }
        }
    }

    val showOnboarding = !settings.onboardingCompleted && (onboardingSessionActive || shouldStartOnboarding)
    val waitingOnboardingCheck = !settings.onboardingCompleted &&
        !onboardingSessionActive &&
        !settings.modelConfig.isConfigured &&
        loadedExpenses == null
    val navReady = !showOnboarding && !waitingOnboardingCheck

    LaunchedEffect(navReady, sharedImageUris) {
        if (navReady && sharedImageUris.isNotEmpty()) {
            navController.navigate(Routes.add(autoPick = false)) { launchSingleTop = true }
        }
    }
    LaunchedEffect(navReady, sharedImportFileUris) {
        if (navReady && sharedImportFileUris.isNotEmpty()) {
            navController.navigate(Routes.BATCH_IMPORT) { launchSingleTop = true }
        }
    }
    LaunchedEffect(navReady, openScreenshotCapture) {
        if (navReady && openScreenshotCapture) {
            onClearOpenScreenshotCapture()
            navController.navigate(Routes.add(autoPick = true)) { launchSingleTop = true }
        }
    }
    LaunchedEffect(navReady, deepLinkExpenseId) {
        if (navReady && deepLinkExpenseId != null) {
            val targetId = deepLinkExpenseId
            onClearDeepLinkExpense()
            navController.navigate(Routes.detail(targetId)) { launchSingleTop = true }
        }
    }
    LaunchedEffect(navReady) {
        if (navReady) {
            app.updateManager.maybeAutoCheckOnLaunch()
        }
    }
    LaunchedEffect(navReady, openUpdateFromNotification) {
        if (navReady && openUpdateFromNotification.first) {
            val apkPath = openUpdateFromNotification.second
            onClearOpenUpdateFromNotification()
            app.updateManager.handleNotificationTap(context, apkPath)
        }
    }
    LaunchedEffect(app.updateManager) {
        app.updateManager.readySnackbarEvents.collect { release ->
            val result = updateSnackbarHostState.showSnackbar(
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
            when {
                waitingOnboardingCheck -> {
                    // 等待首帧数据库查询结果再决定是否显示引导，避免闪烁
                }

                showOnboarding -> {
                    OnboardingScreen(
                        settings = settings,
                        permissionStatus = permissionStatus,
                        onUpdateSettings = { transform -> app.settingsRepository.update(transform) },
                        onFetchModels = { config -> app.recognizer.fetchModels(config) },
                        onTestMultimodalConnection = { config -> app.recognizer.testMultimodalConnection(config) },
                        onOpenPermissionSheet = { showPermissionSheet = true },
                        onRefreshPermissions = onRefreshPermissions,
                        onFinish = { onboardingSessionActive = false }
                    )
                }

                else -> {
                    NavHost(
                        navController = navController,
                        startDestination = Routes.HOME,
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
                        composable(Routes.HOME) {
                            HomeScreen(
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
                                    navController.navigate(Routes.SETTINGS) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                onMergePending = { evidenceId, targetId ->
                                    app.expenseManager.resolvePendingMerge(evidenceId, targetId)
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
                                expenses = expenses,
                                onExpenseClick = { id -> navController.navigate(Routes.detail(id)) },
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
                            val memories by remember { app.store.observeMemories() }
                                .collectAsStateWithLifecycle(initialValue = emptyList())

                            SettingsScreen(
                                settings = settings,
                                permissionStatus = permissionStatus,
                                memories = memories,
                                onDeleteMemory = { id -> app.store.deleteMemory(id) },
                                onClearMemories = { app.store.clearAllMemories() },
                                onRefreshPermissions = onRefreshPermissions,
                                onOpenPermissionSheet = { showPermissionSheet = true },
                                onUpdateSettings = { transform -> app.settingsRepository.update(transform) },
                                onFetchModels = { config -> app.recognizer.fetchModels(config) },
                                onTestMultimodalConnection = { config -> app.recognizer.testMultimodalConnection(config) },
                                modifier = topLevelModifier,
                                expenses = expenses,
                                onOpenBatchImport = {
                                    navController.navigate(Routes.BATCH_IMPORT) { launchSingleTop = true }
                                },
                                updateState = updateState,
                                badgeRelease = badgeRelease,
                                onCheckUpdate = { app.updateManager.checkForUpdate(manual = true) },
                                onOpenUpdateSheet = { app.updateManager.openUpdateSheet() },
                                onTogglePreRelease = { enabled ->
                                    app.settingsRepository.update { it.copy(includePreReleaseUpdates = enabled) }
                                    app.updateManager.onPreReleaseChannelChanged(enabled)
                                }
                            )
                        }

                        composable(Routes.BATCH_IMPORT) {
                            BatchImportScreen(
                                modelConfigured = settings.modelConfig.isConfigured,
                                incomingFileUris = sharedImportFileUris,
                                onClearIncomingFiles = onClearSharedImportFiles,
                                engine = app.batchImportEngine,
                                onOpenModelConfig = {
                                    navController.navigate(Routes.SETTINGS) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                    }
                                },
                                onBack = { navController.popBackStack() },
                                onImportCommitted = { result ->
                                    result.latestOccurredAt?.let { ts ->
                                        LedgerPeriodState.selectedMonth.value =
                                            YearMonth.from(LedgerTimeFormatters.toLocalDate(ts))
                                    }
                                    LedgerUiEvents.emitBatchImported(
                                        BatchImportedEvent(
                                            importedCount = result.importedCount,
                                            latestOccurredAt = result.latestOccurredAt
                                        )
                                    )
                                    navController.navigate(Routes.HOME) {
                                        popUpTo(Routes.HOME) { inclusive = true }
                                        launchSingleTop = true
                                    }
                                }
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
                                customPurchasePlatforms = settings.customPurchasePlatforms,
                                customPaymentMethods = settings.customPaymentMethods,
                                onAddCustomPlatform = { added ->
                                    app.settingsRepository.update { cur ->
                                        cur.copy(customPurchasePlatforms = (cur.customPurchasePlatforms + added).distinct())
                                    }
                                },
                                onRemoveCustomPlatform = { removed ->
                                    app.settingsRepository.update { cur ->
                                        cur.copy(customPurchasePlatforms = cur.customPurchasePlatforms.filterNot { it == removed })
                                    }
                                },
                                onAddCustomPaymentMethod = { added ->
                                    app.settingsRepository.update { cur ->
                                        cur.copy(customPaymentMethods = (cur.customPaymentMethods + added).distinct())
                                    }
                                },
                                onRemoveCustomPaymentMethod = { removed ->
                                    app.settingsRepository.update { cur ->
                                        cur.copy(customPaymentMethods = cur.customPaymentMethods.filterNot { it == removed })
                                    }
                                },
                                onBack = { navController.popBackStack() },
                                onSave = { txType, amountMinor, currency, merchant, p, s, items, platform, method, orderNo, note, occurredAt ->
                                    app.expenseManager.updateExpense(
                                        expenseId = expenseId,
                                        transactionType = txType,
                                        amountMinor = amountMinor,
                                        currency = currency,
                                        merchant = merchant,
                                        categoryPrimary = p,
                                        categorySecondary = s,
                                        items = items,
                                        purchasePlatform = platform,
                                        paymentChannel = "",
                                        fundingAccount = method,
                                        orderNo = orderNo,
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
                                        popUpTo(Routes.HOME)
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
                                }
                            )
                        ) { entry ->
                            val autoPick = entry.arguments?.getBoolean("autoPick") ?: false
                            AddExpenseScreen(
                                autoLaunchPicker = autoPick,
                                sharedImageUris = sharedImageUris,
                                onClearSharedImages = onClearSharedImages,
                                onBack = { navController.popBackStack() },
                                onRecognizeScreenshots = { images ->
                                    app.pipeline.extractScreenshotsPreview(images)
                                },
                                onProceedToConfirm = { draft ->
                                    pendingCreateDraft = draft
                                    navController.navigate(Routes.CREATE_CONFIRM) {
                                        launchSingleTop = true
                                    }
                                }
                            )
                        }

                        composable(Routes.CREATE_CONFIRM) {
                            CreateExpenseConfirmScreen(
                                pendingDraft = pendingCreateDraft,
                                customPurchasePlatforms = settings.customPurchasePlatforms,
                                customPaymentMethods = settings.customPaymentMethods,
                                onAddCustomPlatform = { added ->
                                    app.settingsRepository.update { cur ->
                                        cur.copy(customPurchasePlatforms = (cur.customPurchasePlatforms + added).distinct())
                                    }
                                },
                                onRemoveCustomPlatform = { removed ->
                                    app.settingsRepository.update { cur ->
                                        cur.copy(customPurchasePlatforms = cur.customPurchasePlatforms.filterNot { it == removed })
                                    }
                                },
                                onAddCustomPaymentMethod = { added ->
                                    app.settingsRepository.update { cur ->
                                        cur.copy(customPaymentMethods = (cur.customPaymentMethods + added).distinct())
                                    }
                                },
                                onRemoveCustomPaymentMethod = { removed ->
                                    app.settingsRepository.update { cur ->
                                        cur.copy(customPaymentMethods = cur.customPaymentMethods.filterNot { it == removed })
                                    }
                                },
                                onDraftChange = { updated -> pendingCreateDraft = updated },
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
                                            items = finalDraft.items,
                                            purchasePlatform = finalDraft.purchasePlatform,
                                            paymentChannel = finalDraft.paymentChannel,
                                            fundingAccount = finalDraft.fundingAccount,
                                            orderNo = finalDraft.orderNo,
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
                                            items = finalDraft.items,
                                            purchasePlatform = finalDraft.purchasePlatform,
                                            paymentChannel = finalDraft.paymentChannel,
                                            fundingAccount = finalDraft.fundingAccount,
                                            orderNo = finalDraft.orderNo,
                                            note = finalDraft.note,
                                            occurredAt = finalDraft.occurredAt
                                        )
                                    }
                                    pendingCreateDraft = null
                                    LedgerPeriodState.selectedMonth.value =
                                        YearMonth.from(LedgerTimeFormatters.toLocalDate(finalDraft.occurredAt))
                                    LedgerUiEvents.emitRecorded(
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
                                scope.launch {
                                    updateSnackbarHostState.showSnackbar("请开启「安装未知应用」后返回继续安装")
                                }
                            }
                            AppUpdateManager.InstallTriggerOutcome.FileMissing -> {
                                scope.launch {
                                    updateSnackbarHostState.showSnackbar("安装包缓存已失效，请重新下载")
                                }
                            }
                            is AppUpdateManager.InstallTriggerOutcome.Failed -> {
                                scope.launch {
                                    updateSnackbarHostState.showSnackbar(outcome.reason)
                                }
                            }
                        }
                    },
                    onRetryCheck = { app.updateManager.checkForUpdate(manual = true) },
                    onIgnoreVersion = { app.updateManager.ignoreCurrentRelease() },
                    onOpenInBrowser = { url -> AppUpdateInstaller.openInBrowser(context, url) },
                    onDismiss = { app.updateManager.dismissSheet() }
                )
            }

            SnackbarHost(
                hostState = updateSnackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = if (isTopLevelRoute) 88.dp else 16.dp)
            )
        }
    }
}
