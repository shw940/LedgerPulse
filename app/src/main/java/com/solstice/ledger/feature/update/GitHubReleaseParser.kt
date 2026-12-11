package com.solstice.ledger.feature.update

import org.json.JSONArray
import org.json.JSONObject
import com.solstice.ledger.core.model.AppUpdateConfig
import com.solstice.ledger.core.model.AppVersionComparator
import com.solstice.ledger.core.model.ReleaseInfo
import com.solstice.ledger.core.model.SemVer

/**
 * GitHub Releases API 响应解析器（纯 Kotlin，支持 JVM 单测）
 */
object GitHubReleaseParser {

    fun parseSingleRelease(json: String): ReleaseInfo? {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return parseReleaseObject(obj)
    }

    /**
     * 解析 `/releases?per_page=10` 列表：
     * - 忽略 draft 草稿
     * - 若 includePreRelease == false，忽略 prerelease
     * - 按语义化版本号选取最高版本（避免热修旧分支发布时间晚于新版本导致回退）
     */
    fun parseLatestFromList(json: String, includePreRelease: Boolean): ReleaseInfo? {
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return null
        val candidates = mutableListOf<Pair<SemVer, ReleaseInfo>>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft", false)) continue
            val isPre = obj.optBoolean("prerelease", false)
            if (isPre && !includePreRelease) continue
            val info = parseReleaseObject(obj) ?: continue
            val semVer = SemVer.parseOrNull(info.tagName) ?: SemVer.parseOrNull(info.versionName) ?: continue
            candidates += semVer to info
        }
        return candidates.maxByOrNull { it.first }?.second
    }

    private fun parseReleaseObject(obj: JSONObject): ReleaseInfo? {
        if (obj.optBoolean("draft", false)) return null
        val tagName = obj.optString("tag_name").trim()
        if (tagName.isBlank()) return null

        val versionName = AppVersionComparator.normalizeVersionName(tagName)
        val title = obj.optString("name").trim().ifBlank { AppVersionComparator.normalizeTag(tagName) }
        val body = obj.optString("body").trim()
        val htmlUrl = obj.optString("html_url").trim().ifBlank { AppUpdateConfig.RELEASES_WEB_URL }
        val isPreRelease = obj.optBoolean("prerelease", false) ||
            (SemVer.parseOrNull(tagName)?.preRelease?.isNotEmpty() == true)
        val publishedAt = obj.optString("published_at").trim()

        val apkAsset = pickApkAsset(obj.optJSONArray("assets"))

        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            title = title,
            releaseNotes = body,
            htmlUrl = htmlUrl,
            apkDownloadUrl = apkAsset?.downloadUrl,
            apkFileName = apkAsset?.fileName,
            apkSizeBytes = apkAsset?.sizeBytes ?: 0L,
            isPreRelease = isPreRelease,
            publishedAt = publishedAt
        )
    }

    private data class ApkAsset(
        val fileName: String,
        val downloadUrl: String,
        val sizeBytes: Long
    )

    private fun pickApkAsset(assets: JSONArray?): ApkAsset? {
        if (assets == null || assets.length() == 0) return null
        val apkAssets = mutableListOf<ApkAsset>()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").trim()
            val url = asset.optString("browser_download_url").trim()
            val size = asset.optLong("size", 0L).coerceAtLeast(0L)
            if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                apkAssets += ApkAsset(fileName = name, downloadUrl = url, sizeBytes = size)
            }
        }
        if (apkAssets.isEmpty()) return null
        // 优先选择 LedgerPulse 官方 release 包
        return apkAssets.firstOrNull {
            it.fileName.startsWith("LedgerPulse", ignoreCase = true) &&
                it.fileName.contains("release", ignoreCase = true)
        } ?: apkAssets.firstOrNull {
            it.fileName.startsWith("LedgerPulse", ignoreCase = true)
        } ?: apkAssets.first()
    }
}
