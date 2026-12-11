package com.solstice.ledger.domain.capture

import androidx.compose.runtime.Immutable

@Immutable
data class InstalledApp(
    val packageName: String,
    val label: String
)

@Immutable
data class MonitoredAppSections(
    val recommended: List<InstalledApp> = emptyList(),
    val others: List<InstalledApp> = emptyList()
) {
    val isEmpty: Boolean get() = recommended.isEmpty() && others.isEmpty()
}

/**
 * 监听应用选择页的分区、排序、搜索过滤与卸载清理逻辑（纯函数，便于 JVM 单测）。
 */
object MonitoredAppArranger {

    /**
     * recommended：按 AppCatalog.recommendedPackages 顺序，仅含已安装应用；
     * others：其余已安装应用，已勾选在前，组内按 labelComparator（拼音）排序。
     */
    fun arrange(
        installed: List<InstalledApp>,
        selected: Set<String>,
        labelComparator: Comparator<String>
    ): MonitoredAppSections {
        val byPackage = installed.associateBy { it.packageName }
        val recommendedSet = AppCatalog.recommendedPackages.toSet()
        val recommended = AppCatalog.recommendedPackages.mapNotNull { byPackage[it] }
        val others = installed
            .filter { it.packageName !in recommendedSet }
            .sortedWith(
                compareByDescending<InstalledApp> { it.packageName in selected }
                    .thenComparator { a, b -> labelComparator.compare(a.label, b.label) }
            )
        return MonitoredAppSections(recommended = recommended, others = others)
    }

    /** 按应用名包含匹配（忽略大小写），同时过滤推荐区与其他应用区 */
    fun filter(sections: MonitoredAppSections, query: String): MonitoredAppSections {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return sections
        return MonitoredAppSections(
            recommended = sections.recommended.filter { it.label.contains(trimmed, ignoreCase = true) },
            others = sections.others.filter { it.label.contains(trimmed, ignoreCase = true) }
        )
    }

    /** 卸载清理：返回白名单与本机已安装包名的交集 */
    fun prune(selected: Set<String>, installedPackages: Set<String>): Set<String> =
        selected.intersect(installedPackages)
}
