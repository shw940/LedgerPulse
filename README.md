# 清记（LedgerPulse）

基于 **Kotlin + Jetpack Compose + Room + Material Design 3** 构建的原生 Android AI 自动记账应用。

清记的核心理念是 **「先沉淀结构化交易凭证，再做跨应用语义关联」**：同一笔消费触发的多条通知或银行短信（如商户订单通知、微信/支付宝扣款提醒、银行动账短信）不会被机械记成多笔重复账单，而是经过本地去重与预过滤、DeepSeek 自主记账 Agent 决策及本地守卫校验，自动归集为 **1 笔完整账单 + 多条互补凭证**。

---

## 核心特性

### 1. 跨应用交易关联管线
- **并发零竞态**：采用「并行 AI 识别提取 + 串行 `Mutex` 去重与关联落库」，即使多条支付通知毫秒级同时到达也不会重复建单。
- **自动合并窗口与静默保护**：首条凭证创建后在固定 2 分钟窗口内自动关联补全；人工修改过的字段会自动锁定，后续凭证合并不会覆盖已确认字段；仅实际发生合并时发送单次汇总提醒。
- **灵活兜底管理**：支持对误合并凭证进行拆分、对两笔账单进行手动合并，以及处理待确认队列。

### 2. DeepSeek 专属自主记账 Agent
- **Tool Calling 与前缀缓存**：固定静态 `system` 提示词与 `tools` 定义以最大化命中服务端前缀缓存（Context Caching），支持最多 3 轮并行只读工具调用（`search_recent_expenses`、`lookup_memory`）并收敛至终结动作（建单、合并、退款抵扣、忽略或交由用户确认）。
- **复杂账务场景覆盖**：
  - 延迟到达的银行动账短信（2 小时窗口反查补全）；
  - 优惠立减/满减导致的实付金额差额修正；
  - 30 天内退款的净额抵扣与全额冲销；
  - 本人账户内部转账、信用卡还款等非消费事件的静默忽略。
- **本地静默自学习记忆**：基于用户过往修正记录自动沉淀个人商户与分类偏好（`user_memories`），越用越贴合个人记账习惯。

### 3. 多入口收支采集
- **系统通知监听**：按应用白名单监听（默认不勾选，支持按本机已装应用自由勾选并自动清理已卸载项）+ 本地关键词预过滤、系统重推精准去重，以及可选的前台保活服务。
- **银行短信直收（可选）**：支持 `RECEIVE_SMS` 监听银行动账短信，100% 本地拦截验证码，并与通知渠道执行 30 秒跨通道正文去重。
- **主动识图与两步草稿确认**：支持 Android Photo Picker（无需相册权限）、系统 Share Sheet 分享单张或多张图片直达、通知栏快捷磁贴（`QuickSettings Tile`）；原图仅在内存中编码识别，绝不落盘保存；手动记一笔与识图均走「基础输入/识图 → 确认页核对/补充（支持非零附加费与负数优惠抵扣对平实付）→ 点击保存落库」两步流，中途返回零脏数据。
- **AI 批量导入（全能零依赖）**：支持多张截图/超长账单图自动带重叠纵向切片、微信 UTF-8 / 支付宝 GBK `.csv` / `.txt`、原生零依赖 `.xlsx` 解析与 Android 原生 `PdfRenderer` `.pdf` 渲染；支持从微信/银行/文件管理器直接「分享 / 打开方式 → 清记」唤起，内置实时分批进度、失败批次单批重试、批内与跨库双层判重、内部转账/还款折叠恢复与预览单条微调后原子入库。
- **手动记一笔**：内置 20 个支出大类与 8 个收入大类，配备容器形变毛玻璃二级分类浮卡与多币种支持（`CNY` / `USD` / `HKD` / `EUR` / `JPY` / `GBP`）。

### 4. 隐私优先与离线容错
- **纯本地架构**：所有账单、凭证与学习记忆均存储于本地 Room 数据库，无云端账号与服务端同步。
- **正常识别零原文留存**：结构化入库后不保留原始通知/短信文本或截图文件。
- **断网/超时队列重试**：AI 接口异常时仅暂存至本地失败队列供手动一键重试，处理成功后立即物理删除暂存原文。

### 5. 统计分析、版本更新与 Material Design 3 体验
- **精简 3-Tab 架构**：**明细 / 统计 / 设置**，采用 Edge-to-Edge 沉浸布局、Material You 动态色与多套内置语义主题色板。
- **明细与预算**：月度预算进度条与日均可花提示、左右滑动切换月份、左滑删除与 Snackbar 撤销、全文检索；详情页采用「先看后改」点击即编、自动保存。
- **多维统计**：支持周 / 月 / 年视角，提供折线图、柱状图、月度热力图、分类 / 商户 / 单笔排行及年度 12 个月收支表，所有图表均支持点击下钻查看对应明细。
- **应用内版本更新**：直连 GitHub Releases 检查更新（冷启动 24 小时冷却静默检查 +「设置 → 关于」随时手动检查，支持「接收测试版 Pre-release」通道切换与忽略指定版本）；MD3 底部抽屉展示格式化更新日志与下载进度，支持后台续传、同版本安装包本地缓存复用、`FileProvider` 拉起系统安装器以及浏览器下载兜底。
- **视觉与交互规范**：详见 [DESIGN.md](./DESIGN.md)。

---

## 技术栈

| 模块 | 技术选型 |
| --- | --- |
| 语言与平台 | Kotlin 1.9.24 · Android (`minSdk 26` / `targetSdk 34` / `compileSdk 34`) |
| UI 与动效 | Jetpack Compose (BOM `2024.09.03`) · Material 3 · Navigation Compose |
| 本地持久化 | Room `2.6.1` (KSP) · SharedPreferences |
| 异步与网络 | Kotlin Coroutines `1.8.1` · OkHttp `4.12.0` |
| 构建与测试 | Gradle `8.7` · AGP `8.5.2` · JUnit 4 · Coroutines Test |

---

## 项目结构

```text
app/src/main/java/com/solstice/ledger/
├── data/
│   ├── apps/          # 本机可启动应用查询、MIUI 应用列表权限检测与白名单卸载清理
│   ├── db/            # Room 数据库、实体与 DAO（账单、凭证、记忆、失败队列等）
│   ├── importing/     # 批量导入图片/长图切片与 PDF 预处理器
│   ├── reminder/      # 合并窗口汇总提醒调度
│   ├── repository/    # LedgerStore 与 SettingsRepository
│   └── update/        # GitHub Releases 更新检查、后台 APK 下载与 FileProvider 安装
├── domain/
│   ├── agent/         # DeepSeek 自主记账 Agent 与 Tool Calling Schema
│   ├── analytics/     # 周期统计计算与账单搜索引擎
│   ├── capture/       # 推荐应用清单、应用白名单判定/排序、通知去重与本地关键词预过滤
│   ├── importing/     # CSV/XLSX 零依赖解析、批内跨库判重与批量导入引擎
│   ├── management/    # 账单编辑、合并、拆分与字段锁定管理
│   ├── matching/      # 核心交易管线（TransactionPipeline）与候选筛选
│   ├── memory/        # 用户记账习惯自学习模块
│   ├── model/         # 领域模型、分类体系与金额/时间格式化
│   ├── recognition/   # 多协议接口解析（OpenAI / Gemini / Anthropic）与 AI 识别器
│   └── update/        # SemVer 版本比对、GitHub Release 解析与更新日志清洗
├── service/           # 通知监听、银行短信接收、前台保活与快捷磁贴服务
└── ui/
    ├── capture/       # 手动记一笔与识图记账页
    ├── components/    # 通用 MD3 组件、动效组件与权限检查弹窗
    ├── detail/        # 账单详情页、新建确认页与按项编辑底部抽屉
    ├── home/          # 明细首页、月度预算弹窗与月份选择器
    ├── importing/     # AI 批量导入选源、进度与审核页
    ├── onboarding/    # 首次启动 4 步引导页
    ├── search/        # 账单搜索页
    ├── settings/      # 设置首页、自动记账、AI 模型、记忆、外观与关于二级页
    ├── stats/         # 统计页、图表组件与下钻列表
    ├── theme/         # 颜色体系、语义色、字体、圆角与动效规范
    └── update/        # MD3 版本更新与进度安装底部抽屉
```

---

## 本地构建与测试

### 环境要求
- **JDK**：17
- **Android SDK**：API 34（可通过根目录 `local.properties` 配置 `sdk.dir` 或设置环境变量 `ANDROID_HOME`）
- **Release 签名**：复制 `keystore.properties.example` 为 `keystore.properties`（已 gitignore）并填入正式密钥库路径与密码，或通过环境变量 `LEDGERPULSE_KEYSTORE_PATH` / `LEDGERPULSE_STORE_PASSWORD` / `LEDGERPULSE_KEY_ALIAS` / `LEDGERPULSE_KEY_PASSWORD` 注入

### 常用命令

```bash
# 运行单元测试
./gradlew testDebugUnitTest

# 构建 Debug APK
./gradlew assembleDebug

# 构建 Release APK（已开启 R8 代码与资源压缩）
./gradlew assembleRelease
```

产物输出路径：
- Debug APK：`app/build/outputs/apk/debug/app-debug.apk`
- Release APK：`app/build/outputs/apk/release/app-release.apk`

---

## 快速上手

1. 安装并启动应用后，跟随首次引导页配置 **AI 模型接口与 API Key**（默认适配 DeepSeek OpenAI 兼容协议，支持自定义 Base URL 与模型连通性/多模态检测）。
2. 按需授予 **通知使用权**并在「设置 → 自动记账 → 监听应用」中勾选需要监听的支付或银行应用，如需接收银行动账短信可在「设置 → 自动记账」中开启短信监听。
3. 也可通过右下角按钮手动记一笔，或从系统相册/截屏工具直接「分享图片到清记」完成多图识别入账。
