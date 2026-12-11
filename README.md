# 清记（LedgerPulse）

基于 **Kotlin + Jetpack Compose + Room + Material Design 3** 构建的原生 Android AI 自动记账应用。

同一笔消费可能同时触发商户订单通知、支付提醒和银行动账短信。清记先在本地过滤、去重，再由 DeepSeek 记账 Agent 查询已有账单，决定新建或关联。关联成功后，多份结构化凭证归入同一笔账单。

---

## 核心特性

### 1. 跨应用交易关联管线

- `TransactionPipeline` 先在独立的互斥锁内检查并记录通知指纹。通过去重的事件进入 **串行的 DeepSeek Agent 闭环**，查库、决策、本地校验和事务落库共用一把 `Mutex`。下一条事件可以查到上一条已提交的结果。
- **人工修改的字段会锁定**，后续自动关联时保留已确认的值。首条凭证创建后的 2 分钟内发生普通合并时，应用会在窗口结束后发送一次汇总提醒。
- **待确认的凭证**可以关联到已有账单、单独建单或忽略。两笔已保存的账单也可以在详情页手动合并。

### 2. DeepSeek 专属自主记账 Agent

- **每条事件最多进行 3 轮模型调用**。同一轮可并行查询近期账单（`search_recent_expenses`）和用户记忆（`lookup_memory`）。Agent 选定建单、合并、退款抵扣、忽略或交由用户确认后，管线执行对应动作。固定的 `system` 提示词与 `tools` 定义可复用服务端前缀缓存。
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

`LedgerApp` 统一装配依赖。自动记账 Agent、截图识别和批量导入共用 OpenAI 兼容协议。业务提取器各自暴露窄接口，`ExpenseAiAssist` 负责单笔截图识别与账单合并，`BatchTransactionExtractor` 从一批文本或图片中提取多笔记录。

界面使用轻量 ViewModel 管理状态。`CaptureDraftViewModel` 管理录入草稿，`BatchImportViewModel` 管理导入进度与审核，`AppShellViewModel` 在导航层共享所选月份和记账完成事件。

```text
app/src/main/java/com/solstice/ledger/
├── LedgerApp.kt       # 应用依赖装配与通知点击入口
├── MainActivity.kt    # Android 入口、分享接收与导航宿主
├── core/
│   ├── ai/            # OpenAI 兼容客户端、工具调用、截图识别与账单合并
│   ├── apps/          # 本机应用查询、推荐清单、监听白名单与排序
│   ├── design/        # 共用 Compose 组件、模型配置表单与权限清单
│   │   └── theme/     # 主题色、字体、形状与动效规范
│   ├── ledger/        # 账单编辑、合并、字段保护与提醒调度
│   ├── media/         # 图片缩放与转码
│   ├── model/         # 账单、凭证、草稿、管线结果及更新状态
│   └── store/         # LedgerStore 契约、Room 实现、偏好设置与记忆学习
├── feature/
│   ├── autocapture/   # 通知预过滤、去重、DeepSeek Agent 与交易管线
│   ├── detail/        # 账单详情、字段编辑与新建确认
│   ├── entry/         # 手动录入、识图草稿与计算器
│   ├── home/          # 明细首页、月度预算与月份选择
│   ├── importing/     # 账单文件预处理、批量提取、判重、审核与入库
│   ├── onboarding/    # 首次启动引导
│   ├── search/        # 账单搜索引擎与搜索页
│   ├── settings/      # 自动记账、模型、记忆、外观与关于页面
│   ├── stats/         # 统计计算、图表、排行与下钻明细
│   └── update/        # GitHub Releases 检查、下载、安装与更新抽屉
├── navigation/        # 页面路由、共享月份与跨页面事件
└── service/           # 通知监听、短信接收、前台保活、快捷磁贴与权限辅助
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
