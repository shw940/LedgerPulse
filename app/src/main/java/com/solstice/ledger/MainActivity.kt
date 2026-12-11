package com.solstice.ledger

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solstice.ledger.core.design.theme.LedgerExpressiveTheme
import com.solstice.ledger.feature.importing.BatchSourcePreprocessor
import com.solstice.ledger.navigation.AppShellViewModel
import com.solstice.ledger.navigation.LedgerAppRoot
import com.solstice.ledger.service.NotificationPermissionHelper
import com.solstice.ledger.service.PermissionStatus

class MainActivity : ComponentActivity() {

    private val shellViewModel: AppShellViewModel by lazy {
        ViewModelProvider(this)[AppShellViewModel::class.java]
    }
    private val permissionStatusState = mutableStateOf(PermissionStatus())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }
        refreshPermissions()

        val app = application as LedgerApp

        setContent {
            val appSettings by app.settingsRepository.settings.collectAsStateWithLifecycle()
            LedgerExpressiveTheme(palette = appSettings.themePalette) {
                LedgerAppRoot(
                    app = app,
                    shellViewModel = shellViewModel,
                    permissionStatus = permissionStatusState.value,
                    onRefreshPermissions = { refreshPermissions() }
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
        val action = intent.action
        if (action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null) {
                shellViewModel.setSharedImageUris(listOf(uri))
            }
        } else if (action == Intent.ACTION_SEND_MULTIPLE && intent.type?.startsWith("image/") == true) {
            val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            if (!uris.isNullOrEmpty()) {
                shellViewModel.setSharedImageUris(uris.take(5))
            }
        } else if (action == Intent.ACTION_SEND) {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null && BatchSourcePreprocessor.isSupportedFileIntent(intent.type, uri)) {
                shellViewModel.setSharedImportFileUris(listOf(uri))
            }
        } else if (action == Intent.ACTION_SEND_MULTIPLE) {
            val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            val valid = uris.orEmpty().filter { BatchSourcePreprocessor.isSupportedFileIntent(intent.type, it) }
            if (valid.isNotEmpty()) {
                shellViewModel.setSharedImportFileUris(valid)
            }
        } else if (action == Intent.ACTION_VIEW) {
            val uri = intent.data
            if (uri != null && BatchSourcePreprocessor.isSupportedFileIntent(intent.type, uri)) {
                shellViewModel.setSharedImportFileUris(listOf(uri))
            }
        }
        when (action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_VIEW -> {
                intent.action = null
                intent.data = null
                intent.removeExtra(Intent.EXTRA_STREAM)
            }
        }

        val expenseId = intent.getLongExtra(EXTRA_OPEN_EXPENSE_ID, -1L)
        if (expenseId > 0L) {
            shellViewModel.setDeepLinkExpenseId(expenseId)
            intent.removeExtra(EXTRA_OPEN_EXPENSE_ID)
        }

        if (intent.getBooleanExtra(EXTRA_OPEN_SCREENSHOT_CAPTURE, false)) {
            shellViewModel.setOpenScreenshotCapture(true)
            intent.removeExtra(EXTRA_OPEN_SCREENSHOT_CAPTURE)
        }

        if (intent.getBooleanExtra(EXTRA_OPEN_UPDATE_SHEET, false)) {
            val apkPath = intent.getStringExtra(EXTRA_UPDATE_APK_PATH)
            shellViewModel.setOpenUpdateFromNotification(true, apkPath)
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
