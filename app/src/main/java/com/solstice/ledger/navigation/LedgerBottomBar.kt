package com.solstice.ledger.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.theme.FinanceBlue

@Composable
internal fun LedgerBottomBar(
    route: String?,
    settingsBadge: Boolean,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val tabColors = NavigationBarItemDefaults.colors(
        selectedIconColor = colors.primary, selectedTextColor = colors.primary, indicatorColor = Color.Transparent
    )
    val selected = if (route == Routes.FIXED) Routes.HOME else route

    @Composable
    fun RowScope.Tab(destination: String, title: String, image: ImageVector) {
        val badge = destination == Routes.SETTINGS && settingsBadge
        NavigationBarItem(
            selected = selected == destination, colors = tabColors,
            onClick = { onSelect(destination) },
            modifier = Modifier.semantics { if (badge) stateDescription = "有待处理事项" },
            icon = { BadgedBox(badge = { if (badge) Badge() }) { Icon(image, null) } },
            label = { Text(title) }
        )
    }

    NavigationBar(containerColor = colors.surfaceContainer, tonalElevation = 0.dp) {
        Tab(Routes.HOME, "明细", Icons.AutoMirrored.Rounded.ReceiptLong)
        Tab(Routes.STATS, "统计", Icons.Rounded.Insights)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            FilledIconButton(
                onClick = onAdd, modifier = Modifier.size(52.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = FinanceBlue, contentColor = Color.White)
            ) { Icon(Icons.Rounded.Add, "记一笔", Modifier.size(28.dp)) }
        }
        Tab(Routes.BUDGET, "预算", Icons.Rounded.AccountBalanceWallet)
        Tab(Routes.SETTINGS, "设置", Icons.Rounded.Settings)
    }
}
