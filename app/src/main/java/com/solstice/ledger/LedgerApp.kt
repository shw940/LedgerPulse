package com.solstice.ledger

import android.app.Application
import android.content.Intent
import com.solstice.ledger.core.ai.ExpenseAiAssist
import com.solstice.ledger.core.ai.ExpenseAiAssistImpl
import com.solstice.ledger.core.ai.OpenAiChatTransport
import com.solstice.ledger.core.ai.OpenAiCompatibleClient
import com.solstice.ledger.core.apps.InstalledAppSource
import com.solstice.ledger.core.ledger.AndroidReminderScheduler
import com.solstice.ledger.core.ledger.ExpenseManager
import com.solstice.ledger.core.log.AndroidLogSupport
import com.solstice.ledger.core.log.AppLogger
import com.solstice.ledger.core.log.RollingLogStore
import com.solstice.ledger.core.store.LedgerDatabase
import com.solstice.ledger.core.store.LedgerStore
import com.solstice.ledger.core.store.RoomLedgerStore
import com.solstice.ledger.core.store.SettingsRepository
import com.solstice.ledger.feature.autocapture.NotificationDecisionEngine
import com.solstice.ledger.feature.autocapture.TransactionPipeline
import com.solstice.ledger.feature.importing.BatchAiExtractor
import com.solstice.ledger.feature.importing.BatchImportEngine
import com.solstice.ledger.feature.update.AppUpdateManager
import com.solstice.ledger.service.KeepAliveService
import com.solstice.ledger.service.NotificationPermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LedgerApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var logStore: RollingLogStore
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var store: LedgerStore
        private set
    lateinit var aiTransport: OpenAiChatTransport
        private set
    lateinit var expenseAiAssist: ExpenseAiAssist
        private set
    lateinit var reminderScheduler: AndroidReminderScheduler
        private set
    lateinit var pipeline: TransactionPipeline
        private set
    lateinit var expenseManager: ExpenseManager
        private set
    lateinit var batchImportEngine: BatchImportEngine
        private set
    lateinit var updateManager: AppUpdateManager
        private set
    lateinit var installedAppSource: InstalledAppSource
        private set

    override fun onCreate() {
        super.onCreate()
        logStore = AndroidLogSupport.initialize(this)
        settingsRepository = SettingsRepository(this)
        val db = LedgerDatabase.getInstance(this)
        store = RoomLedgerStore(db)

        val aiClient = OpenAiCompatibleClient(settingsProvider = { settingsRepository.current })
        aiTransport = aiClient
        expenseAiAssist = ExpenseAiAssistImpl(
            transport = aiClient,
            settingsProvider = { settingsRepository.current },
            memoriesProvider = { store.getAllMemories() }
        )
        val batchExtractor = BatchAiExtractor(
            transport = aiClient,
            settingsProvider = { settingsRepository.current },
            memoriesProvider = { store.getAllMemories() }
        )

        reminderScheduler = AndroidReminderScheduler(
            context = this,
            store = store,
            scope = appScope,
            openExpenseIntentFactory = { expenseId ->
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(MainActivity.EXTRA_OPEN_EXPENSE_ID, expenseId)
                }
            }
        )

        val decisionEngine = NotificationDecisionEngine(
            transport = aiClient,
            settingsProvider = { settingsRepository.current }
        )

        pipeline = TransactionPipeline(
            store = store,
            decisionEngine = decisionEngine,
            settingsProvider = { settingsRepository.current },
            reminderScheduler = reminderScheduler
        )

        expenseManager = ExpenseManager(
            store = store,
            reminderScheduler = reminderScheduler
        )

        batchImportEngine = BatchImportEngine(
            store = store,
            extractor = batchExtractor
        )

        updateManager = AppUpdateManager(
            context = this,
            settingsRepository = settingsRepository,
            scope = appScope,
            openUpdateIntentFactory = { apkPath ->
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(MainActivity.EXTRA_OPEN_UPDATE_SHEET, true)
                    if (!apkPath.isNullOrBlank()) {
                        putExtra(MainActivity.EXTRA_UPDATE_APK_PATH, apkPath)
                    }
                }
            }
        )

        installedAppSource = InstalledAppSource(this)
        appScope.launch {
            installedAppSource.pruneUninstalled(settingsRepository)
        }

        // 若系统已授予通知使用权但服务尚未绑定（如覆盖安装后），自动请求系统重绑
        NotificationPermissionHelper.requestRebindIfPermitted(this)

        val settings = settingsRepository.current
        AppLogger.i("App", "启动版本=${updateManager.currentVersionName()} 监听=${settings.listenerEnabled} " +
            "监听应用数=${settings.monitoredPackages.size} 短信直收=${settings.smsDirectListenEnabled} " +
            "保活=${settings.keepAliveEnabled} AI已配置=${settings.modelConfig.isConfigured}")
        if (settings.keepAliveEnabled) {
            runCatching { KeepAliveService.start(this) }
                .onFailure { AppLogger.w("KeepAlive", "保活启动失败", it) }
        }
    }
}
