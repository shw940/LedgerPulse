# 界面回归检查

| 规则 | 由什么检查 |
| --- | --- |
| 定期支出从明细右上角进入。月历图例不跳转，设置页不重复放入口，空列表不弹月度安排。 | `EntryInteractionTest` 中的月历、设置和定期支出交互测试 |
| 新建账单只用底栏「记一笔」。统计总览和分类详情在空周期也保留折线图。 | `EntryInteractionTest` 和 `StatsInteractionTest` 的空列表与周期切换测试 |
| 月历热度只计入账支出。定期支出按日期标记，选中日期后保留热度和标记。 | `CalendarDayTest` 和 `EntryInteractionTest` |
| 明细与搜索不显示凭证数量。详情中多条记录收起时合并来源名称，展开后保留各条记录，仅在金额或币种有差异时分别显示金额。 | `RecordSourcesTest` |
| 页面进入、返回和切换标签时，旧内容不能透过新页面。检查转场中间帧。 | `PageTransitionTest` |

## 发布 APK

- 发布前递增 `app/build.gradle.kts` 中的 `versionCode`，让 `versionName` 与目标版本一致。测试版推送 `vX.Y.Z-beta.N` 标签，正式版将发布提交同步到 `main` 并推送 `vX.Y.Z` 标签。
- 由 `.github/workflows/android.yml` 完成签名和发布。等待标签对应的运行成功，核对 GitHub Release 类型、APK 和 `SHA256SUMS`。不要另建同名 Release。
- 只验证打包时，在 `main` 手动运行 Android 工作流，不创建新标签。签名材料只保留在受限的 `release` 环境和本地备份中。
