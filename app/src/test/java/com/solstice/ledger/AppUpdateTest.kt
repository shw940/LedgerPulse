package com.solstice.ledger

import com.solstice.ledger.domain.update.AppVersionComparator
import com.solstice.ledger.domain.update.ChangelogLine
import com.solstice.ledger.domain.update.GitHubReleaseParser
import com.solstice.ledger.domain.update.ReleaseNotesFormatter
import com.solstice.ledger.domain.update.SemVer
import com.solstice.ledger.domain.update.formatByteSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {

    @Test
    fun semVerCompare_handlesStableAndPreReleaseOrderCorrectly() {
        assertTrue(AppVersionComparator.isNewer("v1.2.0", "1.1.0"))
        assertTrue(AppVersionComparator.isNewer("1.2.1", "v1.2.0"))
        assertTrue(AppVersionComparator.isNewer("v2.0", "1.9.9"))
        assertFalse(AppVersionComparator.isNewer("v1.1.0", "1.1.0"))
        assertFalse(AppVersionComparator.isNewer("v1.0.9", "1.1.0"))

        // 预发布版本比对：1.2.0 > 1.2.0-rc.1 > 1.2.0-beta.10 > 1.2.0-beta.2 > 1.2.0-alpha.1 > 1.1.0
        assertTrue(AppVersionComparator.isNewer("v1.2.0-alpha.1", "1.1.0"))
        assertTrue(AppVersionComparator.isNewer("v1.2.0-beta.2", "1.2.0-alpha.1"))
        assertTrue(AppVersionComparator.isNewer("v1.2.0-beta.10", "1.2.0-beta.2"))
        assertTrue(AppVersionComparator.isNewer("v1.2.0-rc.1", "1.2.0-beta.10"))
        assertTrue(AppVersionComparator.isNewer("v1.2.0", "1.2.0-rc.1"))

        // 同版本号的测试版不能高于已安装的正式版
        assertFalse(AppVersionComparator.isNewer("v1.1.0-rc.1", "1.1.0"))
        // +build 元数据忽略比较差异
        assertEquals(SemVer.parseOrNull("1.2.0+20261211"), SemVer.parseOrNull("v1.2.0"))
        assertNull(SemVer.parseOrNull("not-a-version"))
    }

    @Test
    fun parseSingleRelease_selectsPreferredReleaseApkAsset() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "name": "清记 v1.2.0",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/shw940/LedgerPulse/releases/tag/v1.2.0",
              "published_at": "2026-12-11T01:00:00Z",
              "body": "## 更新内容\n- 新增版本更新功能",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://github.com/shw940/LedgerPulse/releases/download/v1.2.0/checksums.txt"
                },
                {
                  "name": "app-debug.apk",
                  "size": 4500000,
                  "browser_download_url": "https://github.com/shw940/LedgerPulse/releases/download/v1.2.0/app-debug.apk"
                },
                {
                  "name": "LedgerPulse-v1.2.0-release.apk",
                  "size": 2150400,
                  "browser_download_url": "https://github.com/shw940/LedgerPulse/releases/download/v1.2.0/LedgerPulse-v1.2.0-release.apk"
                }
              ]
            }
        """.trimIndent()

        val info = GitHubReleaseParser.parseSingleRelease(json)
        assertNotNull(info)
        assertEquals("v1.2.0", info!!.tagName)
        assertEquals("1.2.0", info.versionName)
        assertEquals("LedgerPulse-v1.2.0-release.apk", info.apkFileName)
        assertEquals(2150400L, info.apkSizeBytes)
        assertFalse(info.isPreRelease)
    }

    @Test
    fun parseLatestFromList_respectsPreReleaseToggleAndDrafts() {
        val json = """
            [
              {
                "tag_name": "v1.3.0-draft.1",
                "name": "Draft",
                "draft": true,
                "prerelease": true,
                "html_url": "https://github.com/shw940/LedgerPulse/releases/tag/v1.3.0-draft.1",
                "body": "",
                "assets": []
              },
              {
                "tag_name": "v1.1.1",
                "name": "Hotfix 1.1.1",
                "draft": false,
                "prerelease": false,
                "html_url": "https://github.com/shw940/LedgerPulse/releases/tag/v1.1.1",
                "body": "热修",
                "assets": []
              },
              {
                "tag_name": "v1.2.0-beta.2",
                "name": "Beta 2",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/shw940/LedgerPulse/releases/tag/v1.2.0-beta.2",
                "body": "尝鲜版",
                "assets": [
                  {
                    "name": "LedgerPulse-v1.2.0-beta.2-release.apk",
                    "size": 2200000,
                    "browser_download_url": "https://github.com/shw940/LedgerPulse/releases/download/v1.2.0-beta.2/LedgerPulse-v1.2.0-beta.2-release.apk"
                  }
                ]
              },
              {
                "tag_name": "v1.2.0-beta.1",
                "name": "Beta 1",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/shw940/LedgerPulse/releases/tag/v1.2.0-beta.1",
                "body": "旧尝鲜版",
                "assets": []
              }
            ]
        """.trimIndent()

        val stableOnly = GitHubReleaseParser.parseLatestFromList(json, includePreRelease = false)
        assertNotNull(stableOnly)
        assertEquals("v1.1.1", stableOnly!!.tagName)
        assertFalse(stableOnly.isPreRelease)

        val withBeta = GitHubReleaseParser.parseLatestFromList(json, includePreRelease = true)
        assertNotNull(withBeta)
        assertEquals("v1.2.0-beta.2", withBeta!!.tagName)
        assertTrue(withBeta.isPreRelease)
        assertEquals("LedgerPulse-v1.2.0-beta.2-release.apk", withBeta.apkFileName)
    }

    @Test
    fun releaseNotesFormatter_stripsMarkdownNoiseIntoStructuredLines() {
        val markdown = """
            ## ✨ 新功能
            - **应用内版本更新**：支持查看更新日志并直接下载 `APK` 安装
            - 支持开启 [GitHub Pre-release](https://github.com/shw940/LedgerPulse/releases) 测试版通道

            ---

            ### 🛠️ 优化
            1. 自动清理过期安装包缓存

            | 文件 | SHA-256 |
            | --- | --- |
            | apk | abc |
        """.trimIndent()

        val lines = ReleaseNotesFormatter.parse(markdown)
        assertEquals(
            listOf(
                ChangelogLine.Heading("✨ 新功能"),
                ChangelogLine.Bullet("应用内版本更新：支持查看更新日志并直接下载 APK 安装"),
                ChangelogLine.Bullet("支持开启 GitHub Pre-release 测试版通道"),
                ChangelogLine.Heading("🛠️ 优化"),
                ChangelogLine.Bullet("自动清理过期安装包缓存")
            ),
            lines
        )
    }

    @Test
    fun formatByteSize_formatsKbAndMbCleanly() {
        assertEquals("未知大小", formatByteSize(0L))
        assertEquals("512 KB", formatByteSize(512L * 1024L))
        assertEquals("2.1 MB", formatByteSize((2.1 * 1024 * 1024).toLong()))
    }
}
