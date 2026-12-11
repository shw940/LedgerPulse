package com.solstice.ledger.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * 统一触感反馈封装：通过 View.performHapticFeedback 触发并遵从系统全局触感开关。
 */
@Stable
class LedgerHaptics(private val view: View) {
    /** 扫过图表数据点等轻量刻度反馈 */
    fun tick() {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** 记一笔数字键盘等按键轻触反馈 */
    fun keyTap() {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** 左滑删除等越过交互阈值时的确认反馈 */
    fun threshold() {
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    /** 输入被拒（如小数已满两位）时的拒绝反馈 */
    fun reject() {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(constant)
    }
}

@Composable
fun rememberLedgerHaptics(): LedgerHaptics {
    val view = LocalView.current
    return remember(view) { LedgerHaptics(view) }
}
