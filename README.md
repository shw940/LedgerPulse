<p align="center">
  <img src="./docs/images/logo.svg" width="84" height="84" alt="清记应用图标">
</p>
<h1 align="center">清记 · LedgerPulse</h1>
<p align="center">
  Android 个人记账应用，支持手动快记、自动识别支出和分类统计。<br>
  账本保存在手机上，无需注册账号。
</p>
<p align="center">
  <a href="https://github.com/shw940/LedgerPulse/releases/latest"><strong>下载正式版</strong></a> ·
  <a href="https://github.com/shw940/LedgerPulse/releases">所有版本</a> ·
  <a href="#快速上手">快速上手</a> ·
  <a href="#本地构建">本地构建</a> ·
  <a href="https://github.com/shw940/LedgerPulse/issues">问题反馈</a>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/images/ledger-dark.png">
    <img src="./docs/images/ledger.png" width="31%" alt="明细页，展示月度收支、预算进度、支出热力日历和当天账单">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/images/trends-dark.png">
    <img src="./docs/images/trends.png" width="31%" alt="统计总览，展示月支出趋势和分类排行">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/images/category-dark.png">
    <img src="./docs/images/category.png" width="31%" alt="餐饮分类，展示正餐、外卖和饮品的占比与账单">
  </picture>
</p>
<p align="center">
  <sub>明细 · 支出趋势 · 分类详情　｜　<a href="https://github.com/shw940/LedgerPulse/releases/tag/v1.6.0">v1.6.0</a> 示例账本</sub>
</p>

## 快速上手

支持 **Android 8.0 及以上**。在[正式版下载页](https://github.com/shw940/LedgerPulse/releases/latest)的 **Assets** 中下载 APK。已安装的用户可在「设置 → 关于」检查更新。

### 手动记账

手动记账、明细和统计都可离线使用。首次启动可跳过模型配置和通知授权。

1. 点底栏中央的 **＋**，选支出或收入，输入金额。可切换币种、修改时间或用计算器做加减法。
2. 点 **请选择分类**，选大类后再选子类，或点「仅选」保留大类。商户和备注可留空。
3. 点 **保存** 回到对应日期。记错了可撤销。

### 定期支出

点明细页右上角的循环日历图标，打开「定期支出」。在这里点底栏的 **＋**，会预选「定期支出」。设置起始时间，在「重复频率」输入数字并选天、周或月，例如每 3 天、每 2 周或每 3 个月。

修改频率后仍从原起始日计算。按月重复遇到短月时取月末，之后恢复原日期。例如 1 月 31 日起每 3 个月一次，接下来是 4 月 30 日、7 月 31 日。新建时若起始日早于今天，过去的各期也需确认。

- **月度安排**　点月份切换日期范围。到期后点「核对」，可确认入账、关联当天同币种同金额的支出，或跳过本期。点已跳过的记录可恢复。
- **全部计划**　点计划可修改、暂停或删除。保存计划不会生成账单，修改计划不影响历史账单。

### 预算

点底栏的 **预算**，选择月份和币种。点顶部金额设置月预算，点「添加分类」给大类或子类设限。可以只设置分类预算。各项限额独立，币种之间不换算。

- **可支配金额** 等于月预算减去已入账支出和待确认、未到期的定期支出。每日可用按含今天在内的剩余天数计算。橙色表示计入预留后预计超支，红色表示实际支出已超过预算。
- **定期支出** 会同时预留总预算和对应的分类额度。同一笔外卖计入餐饮和外卖的进度，总预算只扣一次。自动记账发现同额账单时仍保留预留，点该期支出核对并关联后释放。跳过当期也会释放预留。
- **生效月份** 可以选本月或未来月份。单月调整只对所选月份生效，长期调整自动沿用。已有单月设置优先，点「恢复沿用」可取消例外。历史月份只读。

明细页只展示当前汇总币种的预算状态，点金额进入预算页。没有设置月度总额时，仍可使用分类预算和核对预留。

### 自动记账与识图

在「设置 → AI 模型」填入 Base URL、API Key 和模型名，测试通过后保存。服务需兼容 OpenAI Chat Completions，模型需支持图片输入。

| 来源 | 设置或操作 |
| --- | --- |
| 付款通知 | 在「设置 → 自动记账」开启「自动监听记账」，授予通知使用权，再勾选「监听应用」。 |
| 银行短信 | 在同一页开启「银行短信直收」，授予接收短信权限。 |
| 截图 | 在「＋ → 支出」点「识图」，或从相册分享图片。一次最多选 5 张同一笔消费的截图，核对分类和金额后保存。 |

自动记账只记录支出，收入需手动录入。截图保存为独立账单，不自动合并。暂不支持批量导入。

## 查重与退款

例如外卖原价 32 元，优惠 4 元，支付平台和银行分别提醒扣款 28 元。两条消息能唯一匹配同一笔消费时，只记 **28 元**。

- **查重**　核对商户、币种、渠道、实付金额和时间。不同来源的交易时间相差不超过 5 分钟且匹配唯一时，才自动合并。
- **金额冲突**　有明确优惠依据时按实付记录。依据不足或金额已手动确认时，原账不变。在「明细 → 待处理」可保留原金额、采用新金额、手动填写、另记一笔或忽略凭证。识别失败的通知也可在这里重试。
- **退款**　能唯一匹配近 30 天的原消费时，部分退款抵减支出，全额退款冲销原账。其他退款留待核对。

## 明细与统计

**明细** 按天列出账单，汇总当月收支、结余和预算。可按商户、分类和备注搜索。

点开账单，在「基本信息」末尾查看 **记录来源**。多条记录默认合并同名来源，展开后按接收时间排列。金额或币种不一致时，会逐条显示原始金额。

月历上，日期底色越深，代表当天已入账的支出越多。颜色按当月支出的币种和日常金额分四档，收入不影响颜色。日期右上角的循环日历图标标记定期支出，橙色表示待确认，灰色表示未到期，浅灰色表示已入账。点日期可看当天明细。

**统计** 支持周、月、年视图，只有总览的月视图与明细同步月份。点按或拖动折线查看金额，点金额查看账单。没有记录时，折线保持在零位。进入大类后，选择子类只筛选列表，图表仍显示整个大类。列表可按金额或时间排序，返回时保留浏览位置。

## 数据与隐私

账单、凭证和记账记忆只保存在本机，不同步到云端。**卸载应用或清除应用数据会删除本机账本。**

| 使用场景 | 数据去向 |
| --- | --- |
| 手动记账、搜索、统计 | 在本机完成，无需配置 AI 模型。 |
| 通知或短信识别 | 本机先过滤消息，再把标题、正文、来源、时间、候选账单摘要、相关记忆和偏好发给所选模型。失败时原文可能暂存在本机，供重试。 |
| 截图识别 | 所选图片、记账记忆和偏好设置会发送给你配置的视觉模型。分享前请检查图片中是否含有无关的个人信息。 |
| 应用更新 | 应用向 GitHub Releases 查询版本，从发布页下载安装包。 |

请选用可信的模型服务。在「设置 → 记账记忆」可查看或清除偏好。旧账单的摘要和支付信息不参与搜索，支付信息仍可用于查重。

## 自动构建与发布

[Android 工作流](https://github.com/shw940/LedgerPulse/actions/workflows/android.yml) 在分支推送和拉取请求时运行单元测试、Lint 并编译 Android 测试包。普通检查不使用签名密钥。

| 触发方式 | 结果 |
| --- | --- |
| 在 `main` 选择 **Run workflow** | 构建和签名。带 `-signed` 后缀的产物保留 7 天，不发布 Release |
| 推送新标签，如 `v1.6.1-beta.1` | 发布 GitHub 预发行版，保留当前正式版 |
| 推送新标签，如 `v1.6.1` | 发布 GitHub 正式版并设为 Latest |

发布前在 [app/build.gradle.kts](./app/build.gradle.kts) 递增 `versionCode`，设置不带 `v` 的 `versionName` 并提交。给该提交打上 `v` 加版本名的标签并推送。正式版还需将发布提交合入 `main`。标签与包版本不一致时流程会停止。工作流生成更新说明并上传 APK 和 `SHA256SUMS`，无需再手动创建 Release。

<details>
<summary><strong>维护签名环境</strong></summary>

签名任务使用原仓库的 `release` 环境，仅允许 `main` 分支和版本标签。环境中保存以下四项 Secrets。

- `LEDGERPULSE_KEYSTORE_BASE64` 为原始 JKS 文件的 Base64 编码。
- `LEDGERPULSE_STORE_PASSWORD`、`LEDGERPULSE_KEY_ALIAS`、`LEDGERPULSE_KEY_PASSWORD` 对应本地签名配置。

签名任务在单独的运行器上处理未签名 APK，不检出源码。工作流校验包名、版本、签名证书和文件摘要。请保留原密钥的离线备份，并限制谁能更改工作流、推送到 `main` 或创建版本标签。

</details>

## 本地构建

项目使用 **Kotlin、Jetpack Compose、Material 3 和 Room**。准备 JDK 17 和 Android SDK Platform 34，通过 `ANDROID_HOME` 或根目录 `local.properties` 中的 `sdk.dir` 指定 SDK 路径。仓库已包含 Gradle Wrapper。

```bash
git clone https://github.com/shw940/LedgerPulse.git
cd LedgerPulse

./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

如需构建示例截图对应的版本，构建前运行 `git switch --detach v1.6.0`。

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。Windows 下请将 `./gradlew` 换成 `gradlew.bat`。

<details>
<summary><strong>构建签名版 APK</strong></summary>

将 [keystore.properties.example](./keystore.properties.example) 复制为项目根目录下的 `keystore.properties`，填入自己的签名信息。也可以通过以下环境变量配置，环境变量优先。

| 环境变量 | 用途 |
| --- | --- |
| `LEDGERPULSE_KEYSTORE_PATH` | 密钥库路径 |
| `LEDGERPULSE_STORE_PASSWORD` | 密钥库密码 |
| `LEDGERPULSE_KEY_ALIAS` | 密钥别名 |
| `LEDGERPULSE_KEY_PASSWORD` | 密钥密码 |

运行 `./gradlew :app:assembleRelease`。签名配置完整时，产物位于 `app/build/outputs/apk/release/app-release.apk`。

请勿提交密钥库、密码或 API Key。自行签名的安装包无法直接覆盖使用不同签名的已安装版本，建议用模拟器或独立测试设备调试。

</details>

<details>
<summary><strong>源码导航</strong></summary>

| 模块 | 入口 |
| --- | --- |
| 应用与导航 | [LedgerApp.kt](./app/src/main/java/com/solstice/ledger/LedgerApp.kt) · [navigation](./app/src/main/java/com/solstice/ledger/navigation) |
| 页面与组件 | [feature](./app/src/main/java/com/solstice/ledger/feature) · [core/design](./app/src/main/java/com/solstice/ledger/core/design) · [设计说明](./DESIGN.md) |
| 识别与查重 | [core/ai](./app/src/main/java/com/solstice/ledger/core/ai) · [交易处理](./app/src/main/java/com/solstice/ledger/feature/autocapture/TransactionPipeline.kt) · [匹配规则](./app/src/main/java/com/solstice/ledger/feature/autocapture/ExpenseMatchPolicy.kt) |
| 存储与测试 | [core/store](./app/src/main/java/com/solstice/ledger/core/store) · [单元测试](./app/src/test/java/com/solstice/ledger) |

</details>

## 问题反馈

[提交问题](https://github.com/shw940/LedgerPulse/issues/new)时请附清记版本、机型、Android 版本、复现步骤和预期结果。使用虚构数据，遮挡截图中的姓名、账号、交易信息和密钥。
