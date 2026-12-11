package com.solstice.ledger.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 先播放 ModalBottomSheet 下滑收起动画，待完全不可见后再执行 [then]（提交改动或置空显示状态）。
 */
@OptIn(ExperimentalMaterial3Api::class)
fun CoroutineScope.hideSheetThen(state: SheetState, then: () -> Unit) {
    launch { state.hide() }.invokeOnCompletion {
        if (!state.isVisible) then()
    }
}
