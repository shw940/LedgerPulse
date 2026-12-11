package com.solstice.ledger

import android.app.Application
import com.solstice.ledger.data.apps.InstalledAppSource
import com.solstice.ledger.data.db.LedgerDatabase
import com.solstice.ledger.data.reminder.AndroidReminderScheduler
import com.solstice.ledger.data.repository.LedgerStore
import com.solstice.ledger.data.repository.RoomLedgerStore
import com.solstice.ledger.data.repository.SettingsRepository
import com.solstice.ledger.data.update.AppUpdateManager
import com.solstice.ledger.domain.agent.DeepSeekAccountingAgent
import com.solstice.ledger.domain.importing.BatchImportEngine
import com.solstice.ledger.domain.management.ExpenseManager
import com.solstice.ledger.domain.matching.TransactionPipeline
import com.solstice.ledger.domain.recognition.MultiProtocolAiRecognizer
import com.solstice.ledger.domain.recognition.TransactionRecognizer
import com.solstice.ledger.service.KeepAliveService
import com.solstice.ledger.service.NotificationPermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LedgerApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var store: LedgerStore
        private set
    lateinit var recognizer: TransactionRecognizer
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
        settingsRepository = SettingsRepository(this)
        val db = LedgerDatabase.getInstance(this)
        store = RoomLedgerStore(db)

        val aiClient = MultiProtocolAiRecognizer(
            settingsProvider = { settingsRepository.current },
            memoriesProvider = { store.getAllMemories() }
        )
        recognizer = aiClient

        reminderScheduler = AndroidReminderScheduler(
            context = this,
            store = store,
            scope = appScope
        )

        val accountingAgent = DeepSeekAccountingAgent(
            chatClient = aiClient,
            store = store,
            settingsProvider = { settingsRepository.current }
        )

        pipeline = TransactionPipeline(
            store = store,
            recognizer = recognizer,
            settingsProvider = { settingsRepository.current },
            reminderScheduler = reminderScheduler,
            agent = accountingAgent
        )

        expenseManager = ExpenseManager(
            store = store,
            recognizer = recognizer,
            reminderScheduler = reminderScheduler
        )

        batchImportEngine = BatchImportEngine(
            store = store,
            recognizer = recognizer
        )

        updateManager = AppUpdateManager(
            context = this,
            settingsRepository = settingsRepository,
            scope = appScope
        )

        installedAppSource = InstalledAppSource(this)
        appScope.launch {
            installedAppSource.pruneUninstalled(settingsRepository)
        }

        // 若系统已授予通知使用权但服务尚未绑定（如覆盖安装后），自动请求系统重绑
        NotificationPermissionHelper.requestRebindIfPermitted(this)

        if (settingsRepository.current.keepAliveEnabled) {
            runCatching { KeepAliveService.start(this) }
        }
    }
}
