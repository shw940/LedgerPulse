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
    <img src="./docs/images/ledger.png" width="31%" alt="明细页，展示月度收支、预算进度和每日账单">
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
  <sub>明细 · 支出趋势 · 分类详情　｜　<a href="https://github.com/shw940/LedgerPulse/releases/tag/v1.5.0">v1.5.0</a> 示例账本</sub>
</p>

## 快速上手

清记支持 **Android 8.0 及以上版本**。在 [Releases](https://github.com/shw940/LedgerPulse/releases) 中展开对应版本的 **Assets**，下载以 `.apk` 结尾的安装包。日常使用推荐[正式版](https://github.com/shw940/LedgerPulse/releases/latest)。

> 底部快记和新版统计已在 [v1.5.0 正式版](https://github.com/shw940/LedgerPulse/releases/tag/v1.5.0) 上线。已有用户可在「设置 → 关于」检查更新，无需开启「接收测试版」。

### 先记一笔

首次启动时可以跳过模型配置和通知授权。手动记账、查看明细和统计都能离线使用。

以下步骤适用于当前源码版本，已发布的 1.5 版仍使用底部快记。

1. 点底部的 **＋ 记一笔** 打开编辑页，选择支出或收入，输入金额。点币种可切换，点计算器可做加减运算。
2. 点击记录时间可修改日期和时分。新建账单时分类为空。点「请选择分类」，选一级分类，再点展开的二级分类或「仅选」大类。
3. 按需填写商户和备注。点 **保存** 回到对应日期的明细，记错了可以撤销。

### 记录固定支出

在支出下选择 **固定支出**，设置起始时间与每天、每周或每月的重复频率，保存后可在底栏的 **固定** 查看、编辑或暂停计划。每月按起始日重复，当月没有这一天时取月末，之后仍按原来的日期安排。

计划到期后，点 **核对** 确认入账，也可以关联当天同币种、同金额的已有支出，或跳过本期。只有实际入账的记录计入统计。选择过去的起始时间时，之前各期也需要确认。

### 按需开启自动记账

在「设置 → AI 模型」填入服务地址（Base URL）、API Key 和模型名称，点「测试连接」，通过后保存。服务需兼容 OpenAI Chat Completions 接口，识图还需要模型支持图片输入。

| 想要的功能 | 如何设置 |
| --- | --- |
| 从付款通知记账 | 在「设置 → 自动记账」开启「自动监听记账」，授予通知使用权，并在「监听应用」中勾选来源。 |
| 接收银行动账短信 | 在「设置 → 自动记账」开启「银行短信直收」，按系统提示授予接收短信权限。 |
| 从截图记账 | 在「记一笔 → 支出」中点「识图」，或从相册分享图片到清记。每次最多选 5 张同一笔消费的截图，核对草稿后保存。识别出的分类可以修改，未识别出分类时需手动选择。 |

**1.5 系列只自动记录支出。** 收入请手动录入。多张截图用于补充同一笔支出的信息，不支持批量导入账单文件。

## 同一笔消费收到多条提醒，怎么算？

一份外卖原价 32 元，优惠 4 元，支付平台扣款 28 元，银行又发来一条 28 元的短信。如果凭证能相互印证，并且只有一笔消费符合条件，清记会把这些提醒归到一起，支出记 **28 元**。

| 情况 | 清记如何处理 |
| --- | --- |
| 可能重复 | 核对不同来源的商户、币种、支付渠道、实付金额和交易时间。可靠时间相差不超过 5 分钟且匹配唯一时才自动合并，不依赖订单号。 |
| 金额不一致 | 有明确的优惠和实付依据时按实付记录。依据不足或涉及手动确认过的金额时，保留原账，暂缓第二笔。 |
| 收到退款 | 能唯一匹配近 30 天内的原消费时，部分退款抵减支出，全额退款冲销原账。无法确认的退款留待核对。 |

在「明细 → 待处理」中可以重试识别失败的通知。核对金额时，可选择保留原金额、采用新金额、手动填写、另记一笔或忽略新凭证。

## 从月度支出查到一笔账

- **看收支和预算**　明细页汇总当月支出、收入、结余和预算进度。按天浏览，或按商户、分类和备注搜索。
- **找出消费高峰**　在统计页切换周、月、年，点选或拖动折线查看金额，再点金额查看对应账单。只有总览的月视图与明细页同步月份。
- **查看分类明细**　点「餐饮」后，原位显示餐饮趋势和账单。再选「外卖」，只筛选下方列表，图表仍显示全部餐饮支出。可以按金额或时间排序，返回总览时恢复原来的日期和浏览位置。

## 数据与隐私

账单、结构化凭证和记账记忆保存在本机，清记没有云端账本同步。**卸载应用或清除应用数据会删除本机账本。**

| 使用场景 | 数据去向 |
| --- | --- |
| 手动记账、搜索、统计 | 在本机完成，无需配置 AI 模型。 |
| 通知或短信识别 | 本机先过滤消息。识别时会向你配置的模型服务发送相关消息的标题、正文、来源和时间，以及候选账单摘要、相关记账记忆和偏好设置。识别失败时，原文可能暂存在本机，供稍后重试。 |
| 截图识别 | 所选图片、记账记忆和偏好设置会发送给你配置的视觉模型。分享前请检查图片中是否含有无关的个人信息。 |
| 应用更新 | 应用向 GitHub Releases 查询版本，从发布页下载安装包。 |

请选用你信任的模型服务。已有的商户和分类偏好可在「设置 → 记账记忆」查看或清除。支付信息仍可用于自动查重，旧账单的摘要和支付数据保留在底层，不作为搜索条件。

## 本地构建

项目使用 **Kotlin、Jetpack Compose、Material 3 和 Room**。准备 JDK 17 和 Android SDK Platform 34，通过 `ANDROID_HOME` 或根目录 `local.properties` 中的 `sdk.dir` 指定 SDK 路径。仓库已包含 Gradle Wrapper。

```bash
git clone https://github.com/shw940/LedgerPulse.git
cd LedgerPulse

# 可选，取消下一行的注释即可构建截图对应的版本
# git switch --detach v1.5.0

# 运行单元测试和静态检查
./gradlew :app:testDebugUnitTest :app:lintDebug

# 构建调试包
./gradlew :app:assembleDebug
```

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

遇到漏记、重复记账或界面异常，欢迎[提交 Issue](https://github.com/shw940/LedgerPulse/issues/new)。请附上清记版本、手机型号、Android 版本、复现步骤和预期结果。示例请使用虚构数据，截图请遮挡姓名、账号、交易信息和密钥。
