package com.solstice.ledger.feature.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.solstice.ledger.core.model.PendingExpenseDraft

/**
 * 快记补充信息与识图确认页：
 * - 复用详情页完全一致的收据头与 3 组精简档案；
 * - 所有字段改动仅更新内存草稿，不提前写库；点左上角返回零脏数据；
 * - 点击底部「保存记录」后才真正写入数据库并回流首页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateExpenseConfirmScreen(
    pendingDraft: PendingExpenseDraft?,
    customPaymentMethods: List<String>,
    onAddCustomPaymentMethod: (String) -> Unit,
    onRemoveCustomPaymentMethod: (String) -> Unit,
    onDraftChange: (PendingExpenseDraft) -> Unit,
    onBack: () -> Unit,
    onCommitDraft: suspend (PendingExpenseDraft) -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    var savedEdit by remember { mutableStateOf<SavedEdit?>(null) }
    var activeEditor by remember { mutableStateOf<DetailEditor?>(null) }
    var followUpEditor by remember { mutableStateOf<DetailEditor?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val detailDraft = remember(pendingDraft) { pendingDraft?.let(DetailDraft::fromPending) }

    fun updateDraft(transform: (DetailDraft) -> DetailDraft) {
        val base = pendingDraft ?: return
        val current = DetailDraft.fromPending(base)
        val next = transform(current)
        if (base.fromScreenshot && next.type != current.type) {
            scope.launch { snackbarHostState.showSnackbar("识图仅支持支出，请返回手动录入收入") }
            return
        }
        if (next != current) {
            onDraftChange(next.applyToPending(base))
            savedEdit = SavedEdit(current, next)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(if (pendingDraft?.fromScreenshot == true) "确认账单" else "补充信息") },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !isSaving) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                scrollBehavior = scrollBehavior
            )
        },
        bottomBar = {
            if (pendingDraft != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Button(
                            onClick = {
                                if (isSaving) return@Button
                                isSaving = true
                                scope.launch {
                                    try {
                                        onCommitDraft(pendingDraft)
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        isSaving = false
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar("保存失败：${e.message ?: "请重试"}")
                                    }
                                }
                            },
                            enabled = !isSaving && pendingDraft.amountMinor > 0L,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("正在保存...")
                            } else {
                                Text("保存记录")
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        if (detailDraft == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "草稿已失效",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Scaffold
        }

        DetailContentList(
            current = detailDraft,
            locked = emptySet(),
            isRefunded = false,
            refundedAmountMinor = 0L,
            savedEdit = savedEdit,
            showCurrencyMenu = activeEditor == DetailEditor.CURRENCY,
            onDismissCurrencyMenu = { activeEditor = null },
            onSelectCurrency = { code -> updateDraft { it.copy(currency = code) } },
            onOpenEditor = { editor ->
                if (editor == DetailEditor.TYPE && pendingDraft?.fromScreenshot == true) {
                    scope.launch { snackbarHostState.showSnackbar("识图仅支持支出，请返回手动录入收入") }
                } else activeEditor = editor
            },
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = innerPadding.calculateTopPadding() + 4.dp,
                bottom = innerPadding.calculateBottomPadding() + 24.dp
            )
        )
    }

    if (detailDraft != null) {
        DetailFieldEditorSheets(
            activeEditor = activeEditor,
            editingDraft = detailDraft,
            locked = emptySet(),
            customPaymentMethods = customPaymentMethods,
            onAddCustomPaymentMethod = onAddCustomPaymentMethod,
            onRemoveCustomPaymentMethod = onRemoveCustomPaymentMethod,
            onCommit = ::updateDraft,
            onDismiss = { activeEditor = null },
            onFollowUpEditor = { followUpEditor = it },
            consumeFollowUpOnTypeDismiss = {
                activeEditor = followUpEditor
                followUpEditor = null
            }
        )
    }
}
