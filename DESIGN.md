# 清记（LedgerPulse）界面设计规范（DESIGN.md）

## 1. 品牌标识与正统 Google Material Design 3（MD3）体系
- **应用名与图标**：应用名为 **清记**；桌面图标采用 Google Wallet 风格几何叠卡自适应图标（暖金 / 晴空蓝 / 翠绿三层卡片 + 深松青弧形凹口主袋），内置 Android 13+ Material You `<monochrome>` 单色主题图标及配套 24dp 状态栏叠卡小图标。
- **核心设计原则**：
  - **一个信息只出现一次**：删掉与列表/图表重复的「N 笔」药丸、「头号分类」指标格、环形图冗余图例与「总览」重复数字。
  - **一屏只回答一个问题**：首页管本月支出/预算与流水，统计页管周/月/年分析与 12 个月收支表，设置页按入口分层。
  - **常用操作少一步**：手动记一笔保存后回首页 + 轻量高亮与 Snackbar；详情页默认只读、点哪行改哪行自动保存。
  - **卡片只套一层**：杜绝头卡内部再套灰色圆角底框；用留白、字号与细竖线建立层次。
- **语义色与色彩调和（`ui/theme/SemanticColors.kt`）**：
  - **固定收支语义色**：收入一律使用经主色轻度调和（色相最多旋转 15°）的翠绿（`LedgerSemanticColors.income()`），不再使用 `colorScheme.tertiary`（避免动态紫色主题下收入变玫红与支出/告警打架）；支出与结余使用 `onSurface` 中性色（负结余只靠「−」号表达）；`error` 红色仅保留给超预算、失败横幅等真正需要警示的状态。
  - **20 支出 / 8 收入分类柔和色**：`categoryAccentColors` 全部经过 `LedgerSemanticColors.harmonize(color, primary)` 调和，保证在清透金融蓝 / 清记松石青 / 暖纸鼠尾草 / 跟随系统动态色及深色模式下和谐不刺眼。
- **标准 MD3 圆角与字号阶梯**：
  - 圆角：`extraSmall = 4dp`、`small = 8dp`、`medium = 12dp`、`large = 16dp`（分组容器、FAB、币种菜单）、`extraLarge = 28dp`（底部抽屉、方案 A 焦点卡与计算器 Dock 顶圆角）；胶囊按钮与搜索条使用 `CircleShape`。
  - 字号收敛为主 4 档：`displaySmall`（主金额）/ `titleMedium` / `bodyMedium` / `labelMedium`，数字开启等宽（`tnum`）。

## 2. 统一动效规范（`ui/theme/Motion.kt` & `MotionComponents.kt`）
- **原则**：日常高频点击即时响应（≤ 300ms），动效只用来解释因果、方向与状态变化，不做装饰性漂浮/晃动或入场数钱动画；优先在 `graphicsLayer` / Draw 阶段插值避免逐帧重组。
- **统一缓动与时长**：MD3 `Emphasized` / `EmphasizedDecelerate` / `EmphasizedAccelerate` / `Standard`，时长 `SHORT = 150ms`、`MEDIUM = 300ms`、`LONG = 450ms`。
- **关键动效映射**：
  - 金额变化：`AnimatedMoneyText`（420ms 平滑滚动数值，首次出现不滚动）。
  - 月份/周期翻页：`DirectionalSlideContent`（按时间前后方向左右滑入）。
  - 列表增删与重排：`LazyColumn` `Modifier.animateItem(placementSpec = LedgerMotion.itemPlacement)`。
  - 图表与进度：折线/柱状图与均值线 300ms `Emphasized` 生长插值，环形图扇区外扩用 `LedgerMotion.indicator` 弹簧，预算与排行进度条 `animateFloatAsState`。
  - 二级页导航：设置二级页与首次引导采用 Shared Axis X 左右共享轴转场；按压反馈使用无回弹 `pressScaleEffect`。
  - 记一笔二级分类：**方案 A 容器形变 + GPU 焦外毛玻璃**（`AddExpenseScreen.kt`），点击任意一级圆形图标从真实屏幕坐标物理弹簧形变为居中磨砂卡，背景宫格在 `graphicsLayer` 内微缩 `0.93x` + Android 12+ 原生 GPU `RenderEffect` 模糊，二级细类错峰弹簧弹入。

## 3. 页面架构与原生 MD3 组件规范
- **3-Tab 底部导航**：精简为 **明细 / 统计 / 设置**（移除冗余的「总览」Tab，将预算并入明细头卡、年度 12 个月收支表并入统计「年」视图、记账档案移至设置「关于」）。明细与统计（月视图）共享全局当前月份 `LedgerPeriodState.selectedMonth`。
- **明细页（Home）**：
  - 顶栏标题为当前月份 `yyyy年M月 ▾`（点击弹 `MonthPickerSheet`，非当月显示「回本月」），右侧仅在缺监听权限时展示告警入口 + 搜索图标；列表区支持横向滑动翻月。
  - 单层纯白 `surfaceContainer` 月度头卡：本月支出（大字滚动）→ 单行「收入 │ 结余」→ 预算进度条（剩余与日均可花 / 超支标红 / 点击修改）或未设时「设置月预算」。
  - 失败与待确认账单紧接头卡置顶（超过 3 条可折叠）。
  - 账单行去重（`ExpenseRowText`）：标题优先显示商户，商户空或与一级分类重名时显示二级分类（二级也空才显示一级）；副标题仅显示 `HH:mm · 支付方式`（不再重复分类）。支持左滑删除（`SwipeToDismissBox`）+ 乐观隐藏 + Snackbar「已删除 · 撤销」延迟真删。
  - `ExtendedFloatingActionButton` 位于 `HomeScreen` 的 `Scaffold` 内，列表下滚收起为图标、上滚/到顶自动展开。
- **记一笔（AddExpense）**：
  - 去掉「其他」大类，支出 20 个一级大类（5×4）/ 收入 8 个一级大类（2×4）直接平铺可上下滑动翻页，配合方案 A 容器形变浮卡选择二级细类。
  - 币种胶囊按 `MoneyFormatters.currencyChipLabel` 去重（`¥ CNY`、`$ USD`、`HK$`、`€ EUR`、`JP¥`、`£ GBP`），弹出统一 16dp 圆角 `CurrencyDropdownMenu`（等宽符号 + 中文名 + ISO 简码 + 勾选态）。
  - 手动记一笔保存后切至对应月份并回流明细首页，新账单行高亮闪一次并弹 Snackbar「已记录 −¥xx · 撤销」；识图记账（多图联合识别）仍跳转详情页核对。
- **统计页（Stats）**：
  - 顶栏标题「统计」，右侧紧凑放置「回本期」（按需）、多币种切换（按需）与「支出 ▾ / 收入 ▾」下拉切换（取消原 `PrimaryTabRow`）；下方单行整合周期翻页与 `周 / 月 / 年` 分段切换。
  - 摘要区去掉「N 笔 · N 天」与「上期无支出」药丸，保留总金额 + 一行环比轻字 + 3 列并排指标（日均 / 笔数 / 最大一笔），**全页统一日均口径**（总额 ÷ 已过天数；年视图趋势气泡标为「月均」）。
  - 趋势区支持折线 / 柱状 / 月度热力图；构成区去掉环形图下冗余图例，直接衔接 3 维排行（`分类 / 商户 / 单笔`，排序按钮轻量化）；年视图附「12 个月收支表」；全部图表元素均支持点开 `StatsDrillDown` 底部抽屉查看对应账单；无数据时展示简洁空状态。
- **详情页（Detail — 先看后改）**：
  - 默认只读展示：收据焦点头卡（点击金额可编辑金额与币种）+ 4 个分组只读档案（基本信息 / 商品信息 / 支付信息 / 备注信息），顶栏 ⋮ 菜单收口「合并到其他账单 / 删除」。
  - 点击任意字段弹出对应 `ModalBottomSheet` 单独编辑，点选型（分类 / 平台 / 支付方式）选完即自动保存，输入型点「完成」自动保存并轻提示「已保存」，去除底部固定「保存更改」栏。
- **设置页（Settings）与首次启动引导（Onboarding）**：
  - 设置首页改为 5 项入口列表（自动记账 / AI 模型 / 记账记忆 / 外观 / 关于）+ 右侧实时摘要；缺少必需权限时顶部展示 `errorContainer` 引导横幅，权限齐全时静默隐藏；点击各项以 Shared Axis X 进入独立二级页（模型配置保留 16×16 红图多模态测试门禁，关于页展示记账天数与累计笔数）。
  - 全新安装（无历史账单且未配置 API Key）启动 3 步 `OnboardingScreen`（欢迎 → AI 模型 → 通知权限，均支持稍后跳过）；老用户自动跳过且首帧无闪烁。

## 4. 业务与系统约束
- **隐藏内部实现**：默认全应用关键词过滤、无演练模式、账单详情与记账页隐藏「订单号」与「关联凭证」、单凭证不显示计数（仅关联 ≥ 2 条时显示）、2 分钟合并周期内不展示额外文字、仅实际发生合并时发 1 次汇总通知、彻底无线上/账号功能。
- **DeepSeek 专属自主记账 Agent**：通知监听为主 + 可选 `RECEIVE_SMS` 银行短信直收，100% 本地拦截验证码并执行 30 秒跨通道短信正文去重；静态 `system + tools` 吃满 DeepSeek 磁盘前缀缓存，支持最多 3 轮并行 Tool Calling（`search_recent_expenses` + `lookup_memory`），覆盖延迟银行短信（2 小时反查）、优惠差额修正实付、30 天退款净额抵扣/全额冲销、本人账户内部转账/信用卡还款静默忽略与本地静默自学习记忆（`user_memories`）。
- **Edge-to-Edge 系统栏单次消费**：外层不叠加 `statusBarsPadding()`，顶级 3 页由各自 `TopAppBar` 消费一次状态栏，`Scaffold` 设为 `WindowInsets(0, 0, 0, 0)` 并由根层统一预留 `navigationBarsPadding() + 80.dp` 导航栏高度，切换无跳动。
