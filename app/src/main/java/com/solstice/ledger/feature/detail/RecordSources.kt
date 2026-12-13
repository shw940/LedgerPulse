package com.solstice.ledger.feature.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionEvidence

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun RecordSources(evidences: List<TransactionEvidence>, occurredAt: Long) {
    val first = evidences.firstOrNull() ?: return
    val multiple = evidences.size > 1
    var expanded by rememberSaveable(first.expenseId, multiple) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val summary = remember(evidences) { evidences.map { it.sourceName() }.distinct().joinToString("、") }
    val toggle = if (multiple) Modifier
        .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
        .clickable(role = Role.Button, onClickLabel = if (expanded) "收起来源" else "展开来源") {
            expanded = !expanded
        } else Modifier

    Row(Modifier.fillMaxWidth().then(toggle).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Layers, null, tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("记录来源", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
            if (!expanded) Text(summary, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                maxLines = if (multiple) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        }
        if (multiple) {
            Spacer(Modifier.width(6.dp))
            Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
        }
    }

    AnimatedVisibility(expanded, enter = fadeIn(LedgerMotion.enterSpec()), exit = fadeOut(LedgerMotion.fadeSpec())) {
        val reveal = remember { BringIntoViewRequester() }
        val showAmounts = evidences.any { it.amountMinor != first.amountMinor || it.currency != first.currency }
        LaunchedEffect(transition.currentState, showAmounts, evidences.size) {
            if (transition.currentState == EnterExitState.Visible) reveal.bringIntoView()
        }
        val day = LedgerTimeFormatters.toLocalDate(occurredAt)
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(reveal).padding(start = 56.dp, end = 16.dp, bottom = 12.dp)) {
            // 数据库按接收时间、ID 排序。只在收起时合并名称，展开后保留每次记录。
            for (item in evidences) {
                val sameDay = LedgerTimeFormatters.toLocalDate(item.receivedAt) == day
                val time = if (sameDay) LedgerTimeFormatters.formatTimeWithSeconds(item.receivedAt)
                    else LedgerTimeFormatters.formatDateTime(item.receivedAt)
                SourceLine(item, time, showAmounts)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceLine(item: TransactionEvidence, time: String, showAmount: Boolean) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val (icon, type) = when (item.sourceType) {
        EvidenceSourceType.NOTIFICATION -> Icons.Rounded.NotificationsNone to "应用通知"
        EvidenceSourceType.SMS -> Icons.Rounded.Sms to "短信"
        EvidenceSourceType.SCREENSHOT -> Icons.Rounded.Image to "截图"
        EvidenceSourceType.MANUAL -> Icons.Rounded.EditNote to "手动输入"
        EvidenceSourceType.BATCH_IMPORT -> Icons.Rounded.FileDownload to "导入"
    }
    val name = item.sourceName()
    Row(Modifier.fillMaxWidth().heightIn(min = 38.dp).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(17.dp), tint = muted)
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.bodyMedium)
            if (name != item.sourceType.label && !name.endsWith(type)) {
                Text(type, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
        Column(Modifier.widthIn(max = 114.dp), horizontalAlignment = Alignment.End) {
            Text(time, style = MaterialTheme.typography.bodySmall, color = muted)
            if (showAmount) Text(MoneyFormatters.formatAmount(item.amountMinor, item.currency),
                style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.End)
        }
    }
}
