package com.solstice.ledger

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.solstice.ledger.core.store.FixedSchedule
import com.solstice.ledger.feature.home.FixedExpenseScreen
import com.solstice.ledger.navigation.LedgerNavHost
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth

class PageTransitionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun plansCoverThePreviousPageDuringPushAndPop() {
        verifyTransition("fixed") {
            val now = LocalDateTime.of(2026, 12, 13, 9, 0)
            FixedExpenseScreen(
                FixedSchedule(), now, YearMonth.from(now), emptyList(),
                onMonthChange = {}, onReview = {}, onEdit = {}, onBack = {}, onExpenseClick = {}, onRestore = {}
            )
        }
    }

    @Test fun switchingTabsDoesNotBlendTwoScreens() {
        verifyTransition("stats") { Box(Modifier.fillMaxSize().background(Color.Blue)) }
    }

    @Test fun budgetTabDoesNotBlendTwoScreens() {
        verifyTransition("budget") { Box(Modifier.fillMaxSize().background(Color.Blue)) }
    }

    @Test fun settingsTabDoesNotBlendTwoScreens() {
        verifyTransition("settings") { Box(Modifier.fillMaxSize().background(Color.Blue)) }
    }

    // 黑色底板上分别渲染红、蓝两页。检查空白区域和顶栏，避免只测动画结束后的静态界面。
    private fun verifyTransition(route: String, destination: @Composable () -> Unit) {
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            MaterialTheme(colorScheme = lightColorScheme(surface = Color.Blue)) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    LedgerNavHost(nav, "home") {
                        composable("home") { Box(Modifier.fillMaxSize().background(Color.Red)) }
                        composable(route) { destination() }
                    }
                }
            }
        }
        compose.waitForIdle()
        val view = compose.activity.findViewById<android.view.View>(android.R.id.content)
        val frame = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val x = frame.width * 3 / 4
        val topY = (32 * view.resources.displayMetrics.density).toInt()
        val bodyY = frame.height * 4 / 5

        fun checkFrame(label: String) {
            compose.runOnIdle { view.draw(canvas) }
            val red = android.graphics.Color.red(frame.getPixel(x, bodyY))
            val blue = android.graphics.Color.blue(frame.getPixel(x, topY))
            assertTrue("$route $label 出现叠影，旧页=$red 新页=$blue", red < 4 || blue < 4)
        }

        fun advance(frames: Int, label: String) {
            repeat(frames) {
                compose.mainClock.advanceTimeByFrame()
                checkFrame("$label 第 ${it + 1} 帧")
            }
        }

        compose.mainClock.autoAdvance = false
        try {
            checkFrame("起始页")
            assertTrue(android.graphics.Color.red(frame.getPixel(x, bodyY)) > 245)
            compose.runOnIdle { nav.navigate(route) }
            advance(24, "进入")
            assertTrue("新页面必须铺满背景", android.graphics.Color.blue(frame.getPixel(x, bodyY)) > 245)
            compose.runOnIdle { nav.popBackStack() }
            advance(24, "返回")
            assertTrue(android.graphics.Color.red(frame.getPixel(x, bodyY)) > 245)

            compose.runOnIdle { nav.navigate(route) }
            advance(10, "再次进入")
            compose.runOnIdle { nav.popBackStack() }
            advance(32, "中途返回")
            assertTrue(android.graphics.Color.red(frame.getPixel(x, bodyY)) > 245)
        } finally {
            compose.mainClock.autoAdvance = true
            frame.recycle()
        }
    }
}
