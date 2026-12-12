# 界面回归检查

| 规则 | 由什么检查 |
| --- | --- |
| 定期支出从明细右上角进入。月历图例不跳转，设置页不重复放入口，空列表不弹月度安排。 | `EntryInteractionTest` 中的月历、设置和定期支出交互测试 |
| 新建账单只用底栏「记一笔」。统计总览和分类详情在空周期也保留折线图。 | `EntryInteractionTest` 和 `StatsInteractionTest` 的空列表与周期切换测试 |
| 月历热度只计入账支出。定期支出按日期标记，选中日期后保留热度和标记。 | `CalendarDayTest` 和 `EntryInteractionTest` |
| 页面进入、返回和切换标签时，旧内容不能透过新页面。检查转场中间帧。 | `PageTransitionTest` |
