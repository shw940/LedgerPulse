# 清记（LedgerPulse）

基于 **Kotlin + Jetpack Compose + Room + Material Design 3** 构建的原生 Android AI 自动记账应用。

清记自动识别支出，收入由用户手动录入。商户通知、支付提醒与银行短信可能来自同一笔消费，清记用本机账单和凭证核对，证据不足的第二笔暂缓入账。

---

## 核心特性

### 1. 跨应用交易关联管线

- `TransactionPipeline` 在本机检查通知指纹、筛选近期候选账单。识别完成后在同一事务中复核最新账单并写入，防止两条通知同时入账。
- **人工修改的字段会锁定**，后续自动关联时保留已确认的值。首条凭证创建后的 2 分钟内发生普通合并时，应用会在窗口结束后发送一次汇总提醒。
- **待确认**保留疑似重复的第二张凭证。金额不一致时，可以保留原金额、采用新金额、手动填写、另记一笔或忽略。已保存的两笔支出仍可在详情页手动合并。

### 2. 支出查重与退款

- 不提取或依赖订单号。来源互补、商户具体、支付渠道相符、币种与实付一致、可靠时间相差不超过 5 分钟，且仅有一笔符合时才自动合并。按实际时间差处理跨午夜通知。
- **金额核对与退款**
  - 凭证能核实优惠前金额与实付金额时，按实付入账，原价和实付的到达顺序不影响结果。
  - 金额差异无法解释或手动确认过的金额将被改写时，原账保持不变，用户在明细页核对。
  - 退款只在明确对应近 30 天内唯一原消费时自动抵扣，部分退款减少原支出，全额退款冲销原支出。无法唯一匹配、超额或疑似重复的退款交由用户核对，不能自动记为收入。
  - 本人账户内部转账、信用卡还款等非消费事件不入账。
- **本地静默自学习记忆**：基于用户过往修正记录自动沉淀个人商户与分类偏好（`user_memories`），越用越贴合个人记账习惯。

### 3. 账单录入
- **系统通知监听**：按应用白名单监听（默认不勾选，支持按本机已装应用自由勾选并自动清理已卸载项）+ 本地关键词预过滤、系统重推精准去重，以及可选的前台保活服务。
- **银行短信直收（可选）**：支持 `RECEIVE_SMS` 监听银行动账短信，100% 本地拦截验证码，并与通知渠道执行 30 秒跨通道正文去重。
- **单笔支出识图**支持系统选图、图片分享和快捷磁贴。最多五张图片用于同一笔支出，核对草稿后保存。收入请在「记一笔」中手动填写。
- 不再接收账单文件或批量导入。历史账单及凭证来源保持不变。
- **手动记一笔**：内置 20 个支出大类与 8 个收入大类，配备容器形变毛玻璃二级分类浮卡与多币种支持（`CNY` / `USD` / `HKD` / `EUR` / `JPY` / `GBP`）。

### 4. 隐私优先与离线容错
- **纯本地架构**：所有账单、凭证与学习记忆均存储于本地 Room 数据库，无云端账号与服务端同步。
- **正常识别零原文留存**：结构化入库后不保留原始通知/短信文本或截图文件。
- **断网/超时队列重试**：AI 接口异常时仅暂存至本地失败队列供手动一键重试，处理成功后立即物理删除暂存原文。

### 5. 统计分析、版本更新与 Material Design 3 体验
- **精简 3-Tab 架构**：**明细 / 统计 / 设置**，采用 Edge-to-Edge 沉浸布局、Material You 动态色与多套内置语义主题色板。
- **明细与预算**：月度预算进度条与日均可花提示、左右滑动切换月份、左滑删除与 Snackbar 撤销、全文检索；详情页采用「先看后改」点击即编、自动保存。
- **统计主页**按周、月、年展示本期金额、均值、笔数、趋势折线和分类排行。日期可直接选择，只有主页的月视图与明细页同步。点选或拖动折线查看日期和金额，点金额查看对应账单。
- **分类详情**点击分类进入独立页面，单独选择日期，按金额或时间排列账单。二级分类筛选显示各项占比，只过滤列表，保留一级分类总额和趋势。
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

`LedgerApp` 统一装配依赖。通知和短信由 `NotificationDecisionEngine` 识别，`ExpenseMatchPolicy` 复核自动合并条件。单笔截图由 `ExpenseAiAssist` 识别，用户确认后写入账本。

`CaptureDraftViewModel` 管理录入草稿，`AppShellViewModel` 在导航层共享所选月份和记账完成事件。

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
