package com.solstice.ledger.core.model

import androidx.compose.runtime.Immutable
import java.util.Locale

object AppUpdateConfig {
    const val GITHUB_OWNER = "shw940"
    const val GITHUB_REPO = "LedgerPulse"
    const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
    const val RELEASES_LIST_API_URL = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases?per_page=10"
    const val RELEASES_WEB_URL = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases"
    const val AUTO_CHECK_INTERVAL_MILLIS = 24L * 60L * 60L * 1000L
}

@Immutable
data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkFileName: String?,
    val apkSizeBytes: Long,
    val isPreRelease: Boolean,
    val publishedAt: String
) {
    val displayTag: String
        get() = AppVersionComparator.normalizeTag(tagName.ifBlank { versionName })
}

@Immutable
sealed interface AppUpdateUiState {
    val release: ReleaseInfo? get() = null
    val currentVersion: String get() = ""
    data object Idle : AppUpdateUiState

    data class Checking(
        val manual: Boolean
    ) : AppUpdateUiState

    data class UpToDate(
        override val currentVersion: String,
        val checkedAt: Long
    ) : AppUpdateUiState

    data class Available(
        override val release: ReleaseInfo,
        override val currentVersion: String,
        val cachedApkPath: String? = null
    ) : AppUpdateUiState

    data class Downloading(
        override val release: ReleaseInfo,
        override val currentVersion: String,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateUiState {
        val progressFraction: Float?
            get() = if (totalBytes > 0L) {
                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }
    }

    data class ReadyToInstall(
        override val release: ReleaseInfo,
        override val currentVersion: String,
        val apkFilePath: String
    ) : AppUpdateUiState

    data class Error(
        val message: String,
        override val release: ReleaseInfo? = null,
        override val currentVersion: String = "",
        val fallbackUrl: String = AppUpdateConfig.RELEASES_WEB_URL
    ) : AppUpdateUiState
}

/**
 * SemVer 2.0.0 语义化版本解析与比对（兼容 v 前缀、两段版本号、Pre-release 后缀与 +build 元数据）
 */
data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList()
) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)

        // 正式版 > 同版本号的预发布版
        if (preRelease.isEmpty() && other.preRelease.isEmpty()) return 0
        if (preRelease.isEmpty()) return 1
        if (other.preRelease.isEmpty()) return -1

        val count = minOf(preRelease.size, other.preRelease.size)
        for (i in 0 until count) {
            val left = preRelease[i]
            val right = other.preRelease[i]
            if (left == right) continue
            val leftNum = left.toLongOrNull()
            val rightNum = right.toLongOrNull()
            return when {
                leftNum != null && rightNum != null -> leftNum.compareTo(rightNum)
                leftNum != null -> -1 // SemVer: 数字标识符优先级低于字母标识符
                rightNum != null -> 1
                else -> left.lowercase(Locale.ROOT).compareTo(right.lowercase(Locale.ROOT))
            }
        }
        return preRelease.size.compareTo(other.preRelease.size)
    }

    companion object {
        private val SEMVER_REGEX = Regex(
            pattern = """^[vV]?(\d+)(?:\.(\d+))?(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$"""
        )

        fun parseOrNull(raw: String?): SemVer? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val match = SEMVER_REGEX.matchEntire(trimmed) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
            val patch = match.groupValues[3].ifEmpty { "0" }.toIntOrNull() ?: return null
            val preRaw = match.groupValues[4]
            val preTokens = if (preRaw.isBlank()) {
                emptyList()
            } else {
                preRaw.split('.').map { it.trim() }.filter { it.isNotEmpty() }
            }
            return SemVer(major = major, minor = minor, patch = patch, preRelease = preTokens)
        }
    }
}

object AppVersionComparator {
    fun isNewer(remoteVersion: String, currentVersion: String): Boolean {
        val remote = SemVer.parseOrNull(remoteVersion) ?: return false
        val current = SemVer.parseOrNull(currentVersion) ?: return false
        return remote > current
    }

    fun normalizeVersionName(raw: String): String {
        val trimmed = raw.trim()
        return trimmed.removePrefix("v").removePrefix("V")
    }

    fun normalizeTag(raw: String): String {
        val cleaned = normalizeVersionName(raw)
        return if (cleaned.isBlank()) "" else "v$cleaned"
    }
}

@Immutable
sealed interface ChangelogLine {
    data class Heading(val text: String) : ChangelogLine
    data class Bullet(val text: String) : ChangelogLine
    data class Paragraph(val text: String) : ChangelogLine
}

/**
 * 将 GitHub Release Markdown 文本清洗为适合原生 MD3 展示的结构化条目，剥离原始符号噪声。
 */
object ReleaseNotesFormatter {
    private val HEADING_REGEX = Regex("""^#{1,6}\s+(.+)$""")
    private val BULLET_REGEX = Regex("""^\s*[-*•+]\s+(.+)$""")
    private val ORDERED_REGEX = Regex("""^\s*\d+\.\s+(.+)$""")
    private val HORIZONTAL_RULE_REGEX = Regex("""^\s*([-*_]){3,}\s*$""")
    private val MARKDOWN_LINK_REGEX = Regex("""\[([^]]+)]\([^)]+\)""")
    private val BOLD_OR_ITALIC_REGEX = Regex("""(\*\*|__|~~)""")
    private val INLINE_CODE_REGEX = Regex("""`([^`]+)`""")
    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")

    fun parse(markdown: String): List<ChangelogLine> {
        if (markdown.isBlank()) return emptyList()
        val result = mutableListOf<ChangelogLine>()
        var inCodeBlock = false
        for (rawLine in markdown.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```")) {
                inCodeBlock = !inCodeBlock
                continue
            }
            if (inCodeBlock || trimmed.isEmpty() || HORIZONTAL_RULE_REGEX.matches(trimmed)) {
                continue
            }
            // 跳过签名/校验表格或纯元数据分割行
            if (trimmed.startsWith("|") && trimmed.endsWith("|")) {
                continue
            }
            val headingMatch = HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                val cleaned = cleanInline(headingMatch.groupValues[1])
                if (cleaned.isNotBlank()) result += ChangelogLine.Heading(cleaned)
                continue
            }
            val bulletMatch = BULLET_REGEX.matchEntire(rawLine) ?: ORDERED_REGEX.matchEntire(rawLine)
            if (bulletMatch != null) {
                val cleaned = cleanInline(bulletMatch.groupValues[1])
                if (cleaned.isNotBlank()) result += ChangelogLine.Bullet(cleaned)
                continue
            }
            val cleaned = cleanInline(trimmed.removePrefix(">").trim())
            if (cleaned.isNotBlank()) {
                result += ChangelogLine.Paragraph(cleaned)
            }
        }
        return result
    }

    private fun cleanInline(raw: String): String {
        return raw
            .replace(HTML_TAG_REGEX, "")
            .replace(MARKDOWN_LINK_REGEX, "$1")
            .replace(INLINE_CODE_REGEX, "$1")
            .replace(BOLD_OR_ITALIC_REGEX, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "未知大小"
    val kb = bytes / 1024.0
    if (kb < 1024.0) {
        return String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
    }
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.1f MB", mb)
}
