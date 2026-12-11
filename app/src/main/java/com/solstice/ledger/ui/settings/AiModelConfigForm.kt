package com.solstice.ledger.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.domain.model.AiEndpointConfig
import com.solstice.ledger.domain.model.AiProtocol
import com.solstice.ledger.domain.model.AiSettings
import com.solstice.ledger.domain.recognition.AiEndpointResolver
import com.solstice.ledger.ui.theme.LedgerMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * DeepSeek 多模态模型配置表单（设置「AI 模型」页与首次引导共用）。
 * 保存门禁：当前草稿必须先通过 16×16 红图多模态测试（signature 一致）才能保存。
 * 提示消息通过 [onNotice] 交给外层 Scaffold 的 SnackbarHost 显示，避免随列表滚走。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiModelConfigForm(
    settings: AiSettings,
    onUpdateSettings: ((AiSettings) -> AiSettings) -> Unit,
    onFetchModels: suspend (AiEndpointConfig) -> Result<List<String>>,
    onTestMultimodalConnection: suspend (AiEndpointConfig) -> Result<String>,
    onNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val saved = settings.modelConfig
    val protocol = AiProtocol.OPENAI_COMPATIBLE
    var baseUrl by remember(saved.baseUrl) { mutableStateOf(saved.baseUrl) }
    var apiKey by remember(saved.apiKey) { mutableStateOf(saved.apiKey) }
    var modelId by remember(saved.modelId) { mutableStateOf(saved.modelId) }
    var cachedModels by remember(saved.cachedModels) { mutableStateOf(saved.cachedModels) }

    // 强校验门禁：记录最近一次通过多模态校验的配置签名
    var verifiedSignature by remember { mutableStateOf<String?>(null) }
    var lastTestError by remember { mutableStateOf<String?>(null) }

    var isFetchingModels by remember { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }
    var testJob by remember { mutableStateOf<Job?>(null) }
    var showModelPicker by remember { mutableStateOf(false) }

    val currentDraft = AiEndpointConfig(
        protocol = protocol,
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim(),
        modelId = modelId.trim(),
        cachedModels = cachedModels
    )
    val isDraftVerified = verifiedSignature != null && verifiedSignature == currentDraft.signature()
    val isSameAsSaved = currentDraft.signature() == saved.signature() && saved.isConfigured

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(LedgerMotion.sizeChange)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val resolvedPreview = remember(baseUrl, modelId) {
                val raw = baseUrl.trim()
                if (raw.isBlank() || raw.trimEnd('/') == protocol.defaultBaseUrl.trimEnd('/')) {
                    null
                } else {
                    runCatching {
                        AiEndpointResolver.resolveChatUrl(protocol, raw, modelId.ifBlank { "{model}" })
                    }.getOrNull() ?: INVALID_URL
                }
            }
            OutlinedTextField(
                value = baseUrl,
                onValueChange = {
                    baseUrl = it
                    lastTestError = null
                },
                label = { Text("Base URL") },
                placeholder = { Text(protocol.defaultBaseUrl) },
                // 仅在使用代理地址时展示最终请求地址，官方地址不打扰
                supportingText = resolvedPreview?.let { preview ->
                    { Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                },
                isError = resolvedPreview == INVALID_URL,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(LedgerMotion.sizeChange)
            )

            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = it
                    lastTestError = null
                },
                label = { Text("API Key") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = modelId,
                onValueChange = {
                    modelId = it
                    lastTestError = null
                },
                label = { Text("模型") },
                placeholder = { Text(protocol.defaultModel) },
                trailingIcon = if (cachedModels.isNotEmpty()) {
                    {
                        IconButton(
                            enabled = !isTesting,
                            onClick = { showModelPicker = true }
                        ) {
                            Icon(Icons.Rounded.ArrowDropDown, contentDescription = "选择模型")
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            FilledTonalButton(
                enabled = !isFetchingModels && !isTesting,
                onClick = {
                    scope.launch {
                        isFetchingModels = true
                        try {
                            val res = onFetchModels(currentDraft)
                            res.onSuccess { list ->
                                cachedModels = list
                                onUpdateSettings { s ->
                                    s.copy(modelConfig = s.modelConfig.copy(cachedModels = list))
                                }
                                showModelPicker = true
                            }.onFailure { err ->
                                onNotice("获取失败：${err.message}")
                            }
                        } finally {
                            isFetchingModels = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isFetchingModels) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text("获取模型列表")
            }

            // 门禁状态行（图标 + 语义色 + 文字），状态切换时淡入淡出
            val gate = when {
                isTesting -> GateState.TESTING
                isDraftVerified -> GateState.VERIFIED
                !lastTestError.isNullOrBlank() -> GateState.FAILED
                isSameAsSaved -> GateState.SAVED
                else -> GateState.NEED_TEST
            }
            AnimatedContent(
                targetState = gate to lastTestError,
                transitionSpec = {
                    fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)) togetherWith
                        fadeOut(LedgerMotion.fadeSpec()) using SizeTransform { _, _ -> LedgerMotion.sizeChange }
                },
                label = "model_gate_status"
            ) { (state, error) ->
                val color = when (state) {
                    GateState.VERIFIED, GateState.SAVED -> MaterialTheme.colorScheme.primary
                    GateState.FAILED -> MaterialTheme.colorScheme.error
                    GateState.NEED_TEST, GateState.TESTING -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state == GateState.TESTING) {
                        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        val iconEnter = if (state == GateState.VERIFIED) {
                            scaleIn(LedgerMotion.enterSpec(LedgerMotion.SHORT), initialScale = 0.6f) +
                                fadeIn(LedgerMotion.fadeSpec())
                        } else {
                            EnterTransition.None
                        }
                        Icon(
                            imageVector = when (state) {
                                GateState.VERIFIED, GateState.SAVED -> Icons.Rounded.CheckCircleOutline
                                GateState.FAILED -> Icons.Rounded.ErrorOutline
                                else -> Icons.Rounded.Info
                            },
                            contentDescription = null,
                            tint = color,
                            modifier = Modifier.size(18.dp).animateEnterExit(enter = iconEnter)
                        )
                    }
                    Text(
                        text = when (state) {
                            GateState.TESTING -> "正在发送 16×16 测试图…"
                            GateState.VERIFIED -> "测试通过，保存后生效"
                            GateState.FAILED -> error.orEmpty()
                            GateState.SAVED -> "已连接"
                            GateState.NEED_TEST -> "测试连接通过后才能保存"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = color
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !isFetchingModels,
                    onClick = {
                        if (isTesting) {
                            testJob?.cancel()
                            testJob = null
                            isTesting = false
                            lastTestError = "已取消测试"
                            return@OutlinedButton
                        }
                        val snapshot = currentDraft
                        testJob = scope.launch {
                            isTesting = true
                            lastTestError = null
                            try {
                                val res = onTestMultimodalConnection(snapshot)
                                res.onSuccess { msg ->
                                    verifiedSignature = snapshot.signature()
                                    onNotice(msg)
                                }.onFailure { err ->
                                    if (err is CancellationException) throw err
                                    verifiedSignature = null
                                    lastTestError = err.message ?: "多模态测试失败"
                                    onNotice("测试失败：${err.message}")
                                }
                            } catch (_: CancellationException) {
                                // 用户主动取消
                            } finally {
                                isTesting = false
                                testJob = null
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isTesting) "取消测试" else "测试连接")
                }

                val canSave = isDraftVerified && !isTesting
                val saveButtonColors = ButtonDefaults.buttonColors()
                val saveContainerColor by animateColorAsState(
                    targetValue = if (canSave) saveButtonColors.containerColor else saveButtonColors.disabledContainerColor,
                    animationSpec = LedgerMotion.fadeSpec(),
                    label = "model_save_container"
                )
                Button(
                    enabled = canSave,
                    onClick = {
                        onUpdateSettings { it.copy(modelConfig = currentDraft) }
                        verifiedSignature = null
                        onNotice("已保存模型配置")
                    },
                    modifier = Modifier.weight(1f),
                    colors = saveButtonColors.copy(
                        containerColor = saveContainerColor,
                        disabledContainerColor = saveContainerColor
                    )
                ) {
                    Text("保存")
                }
            }
        }
    }

    if (showModelPicker) {
        var query by remember { mutableStateOf("") }
        val filtered = remember(cachedModels, query) {
            if (query.isBlank()) cachedModels else cachedModels.filter { it.contains(query.trim(), ignoreCase = true) }
        }

        ModalBottomSheet(
            onDismissRequest = { showModelPicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Text(
                    text = "选择模型",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索模型") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .height(360.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (filtered.isEmpty()) {
                        Text(
                            text = "没有匹配的模型",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 28.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            itemsIndexed(filtered, key = { _, model -> model }) { index, model ->
                                val isSelected = model == modelId
                                ListItem(
                                    modifier = Modifier.clickable {
                                        modelId = model
                                        lastTestError = null
                                        showModelPicker = false
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    headlineContent = {
                                        Text(
                                            text = model,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    trailingContent = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "已选中",
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null
                                )
                                if (index < filtered.lastIndex) {
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class GateState { TESTING, VERIFIED, FAILED, SAVED, NEED_TEST }

private const val INVALID_URL = "地址格式无效"

/** 入口列表「AI 模型」摘要：避免模型名里已含 DeepSeek 时重复出现 */
internal fun aiModelSummary(settings: AiSettings): String {
    val config = settings.modelConfig
    if (!config.isConfigured) return "DeepSeek · 未配置"
    val model = config.modelId.trim()
    return if (model.contains("deepseek", ignoreCase = true)) {
        "$model · 已连接"
    } else {
        "DeepSeek · $model · 已连接"
    }
}
