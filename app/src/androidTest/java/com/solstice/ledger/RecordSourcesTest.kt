package com.solstice.ledger

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.solstice.ledger.core.design.ExpenseListItem
import com.solstice.ledger.core.design.theme.LedgerExpressiveTheme
import com.solstice.ledger.core.model.*
import com.solstice.ledger.feature.detail.RecordSources
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RecordSourcesTest {
    @get:Rule val compose = createComposeRule()
    private val time = LocalDateTime.of(2026, 12, 13, 16, 6).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val source = TransactionEvidence(
        id = 1, expenseId = 1, sourceType = EvidenceSourceType.NOTIFICATION,
        sourceAppPackage = "test.shop", sourceAppName = "美团", eventFingerprint = "first",
        amountMinor = 4070, occurredAt = time, receivedAt = time + 3000,
        matchStatus = EvidenceMatchStatus.CREATED_NEW
    )

    @Test fun bothListStylesKeepTheMerchantAndOmitEvidenceBadges() {
        val bill = Expense(id = 1, amountMinor = 4070, merchant = "美团 App 小象超市",
            categoryPrimary = "购物", categorySecondary = "超市", occurredAt = time,
            createdAt = time, updatedAt = time, matchWindowExpiresAt = time, evidenceCount = 4)
        compose.setContent {
            LedgerExpressiveTheme {
                Column {
                    ExpenseListItem(bill) {}
                    ExpenseListItem(bill, withDate = true) {}
                }
            }
        }
        compose.onAllNodesWithText(bill.merchant).assertCountEquals(2)
        compose.onNodeWithText("凭证", substring = true).assertDoesNotExist()
    }

    @Test fun emptyAndSingleSourcesDoNotOfferExpansion() {
        val items = mutableStateOf(emptyList<TransactionEvidence>())
        compose.setContent { LedgerExpressiveTheme { Column { RecordSources(items.value, time) } } }
        compose.onNodeWithText("记录来源").assertDoesNotExist()
        compose.runOnIdle { items.value = listOf(source) }
        compose.onNodeWithText("记录来源").assertHasNoClickAction()
        compose.onNodeWithText("美团").assertIsDisplayed()
        compose.runOnIdle { items.value = listOf(source.copy(sourceAppName = "", sourceType = EvidenceSourceType.MANUAL)) }
        compose.onNodeWithText("手动输入").assertIsDisplayed()
        compose.onNodeWithText(source.sourceAppPackage).assertDoesNotExist()
    }

    @Test fun summaryDeduplicatesNamesWhileExpansionKeepsAllReceipts() {
        val bank = source.copy(id = 3, sourceAppName = "银行", receivedAt = time + 7000)
        val items = listOf(source, source.copy(id = 2, sourceAppName = "微信", receivedAt = time + 5000),
            bank, bank.copy(id = 4, sourceType = EvidenceSourceType.SMS, receivedAt = time + 12000))
        compose.setContent { LedgerExpressiveTheme { Column { RecordSources(items, time) } } }
        val toggle = compose.onNodeWithText("记录来源")
        compose.onNodeWithText("美团、微信、银行").assertIsDisplayed()
        compose.onNodeWithText("16:06:03").assertDoesNotExist()
        toggle.performClick()
        compose.onAllNodesWithText("银行").assertCountEquals(2)
        compose.onNodeWithText("短信").assertIsDisplayed()
        compose.onNodeWithText("¥40.70").assertDoesNotExist()
        val rows = listOf("16:06:03", "16:06:05", "16:06:07", "16:06:12").map {
            compose.onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue(rows.zipWithNext().all { (first, second) -> first < second })
        toggle.performClick()
        compose.onNodeWithText("16:06:12").assertDoesNotExist()
    }

    @Test fun showsEachOriginalAmountIfAmountsOrCurrenciesDiffer() {
        val second = source.copy(id = 2, sourceAppName = "微信", amountMinor = 4500)
        val items = mutableStateOf(listOf(source, second))
        compose.setContent { LedgerExpressiveTheme { Column { RecordSources(items.value, time) } } }
        compose.onNodeWithText("记录来源").performClick()
        compose.onNodeWithText("¥40.70").assertIsDisplayed()
        compose.onNodeWithText("¥45.00").assertIsDisplayed()
        compose.runOnIdle { items.value = listOf(source, second.copy(currency = "USD", amountMinor = 4070)) }
        compose.onNodeWithText("¥40.70").assertIsDisplayed()
        compose.onNodeWithText("$40.70").assertIsDisplayed()
    }
}
