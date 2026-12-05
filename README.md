# 贴吧签到（tiebaSign）

从 [TiebaLite](https://github.com/HuanCheng65/TiebaLite) 剥离出来的**独立贴吧签到 App**。
只做一件事：登录一次，之后每天把关注的吧签一遍，告诉你成功几个、失败几个。

- 包名 `cn.crux92.tiebasign`，与原版互不冲突，可共存安装
- 体积 1.71 MB（release，R8 混淆后）
- 最低 Android 7.0（API 24），目标 API 36
- 当前版本 **1.4.2**，变更见 [CHANGELOG.md](CHANGELOG.md)

> **非官方客户端。** 所有请求与官方客户端保持一致，不含任何绕过风控的自动化手段。
> 仅限个人账号自用。

## 能力

| 有 | 没有 |
|---|---|
| 网页登录（BDUSS / STOKEN） | 浏览帖子、吧页面内容 |
| 关注吧列表 + 每个吧的今日状态 | 发帖、回复 |
| 一键签到（`msign` 批量 + 逐个回落） | 图片、视频、表情 |
| 单个吧失败跳过并记录原因 | 多账号并发签到 |
| **吧详情页**（头像、成员数、主题数、单吧签到） | 定时任务（`AlarmManager`） |
| 每日首次打开自动签 | 主题商店 |
| 登录态失效检测 + 一键重登 | 广告、埋点 |
| 快捷磁贴、开机补签 | — |
| 通知权限引导 | — |

## 快速开始

### 前置

- JDK 17（**必须是 JDK，不能是 JRE**——`javac` 缺失会让 Gradle 报 `No Java compiler found`）
- Android SDK：`platforms;android-36` + `build-tools;36.0.0`

### 构建

```bash
# 1. 告诉 Gradle SDK 在哪（Android Studio 会自动生成此文件）
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

# 2. 确保 JAVA_HOME 指向 JDK 17
export JAVA_HOME=/path/to/jdk-17        # Windows: $env:JAVA_HOME = "C:\path\to\jdk-17"

# 3. 构建
./gradlew assembleDebug                 # 产物 app/build/outputs/apk/debug/
./gradlew assembleRelease               # 未配 keystore 时回退 debug 签名
```

### 没有完整 SDK 时

`scripts/build-debug.ps1` 会在工程内自建一套可移植工具链，适合没有 Android Studio
的机器（沙箱、CI、干净的 Windows）：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build-debug.ps1
```

它依次完成：定位 JDK 17 → 定位已下载的 Gradle → 下载 `platform-36` 与
`build-tools-36`（用 JDK 内置 TLS，绕开 PowerShell/curl 的 schannel 问题）→
在 `./.sdk` 组装标准 SDK 布局 → 生成 `./.keystore/debug.keystore` →
用工程内的 `GRADLE_USER_HOME` 执行构建。

产物落在 `app/build/outputs/apk/debug/app-debug.apk`。构建目录都已在 `.gitignore` 中排除。

### 只验证资源与清单

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-offline.ps1 `
    -Sdk /path/to/build-tools
```

跑 `aapt2 compile` + `aapt2 link`，再交叉核对 Kotlin 源码里每个 `R.xxx.yyy`
都能在生成的 `R.java` 中找到。**能证明**资源与清单合法、引用闭合；
**不能证明** Kotlin 能编译。

## 目录结构

```
.
├── app/
│   ├── src/main/
│   │   ├── java/cn/crux92/tiebasign/
│   │   │   ├── core/
│   │   │   │   ├── device/      设备指纹（cuid / c3_aid / OAID / 屏幕）
│   │   │   │   ├── helios/      百度 helios 哈希算法（原样移植，勿改）
│   │   │   │   ├── net/         Retrofit + 7 个接口 + 拦截器链
│   │   │   │   └── sign/        签到引擎、单吧签到、状态机、错误分类
│   │   │   ├── data/            Room（账号/批次/明细/关注吧）+ DataStore
│   │   │   ├── service/         前台服务、快捷磁贴、开机接收器
│   │   │   └── ui/              Compose：首页 / 吧详情 / 登录 / 设置
│   │   └── res/
│   └── schemas/                 Room 导出 schema（入库，用于校验迁移）
├── scripts/
│   ├── build-debug.ps1
│   └── verify-offline.ps1
├── gradle/libs.versions.toml    版本目录
└── CHANGELOG.md
```

## 签到流程

```
登录（WebView）
  └─ CookieManager 抓 BDUSS / STOKEN
       └─ POST /c/s/login              → tbs（24h 过期，每次签到前重取）
            └─ POST /c/f/forum/forumGuide（翻页）→ 关注吧列表
                 └─ POST /c/f/forum/getforumlist → msign 门槛与单批上限
                      ├─ POST /c/c/forum/msign   → 批量签
                      └─ POST /c/c/forum/sign    → 逐个签（失败跳过）
                           └─ 落库 → 通知「成功 N 个吧，失败 M 个吧」
```

关键设计：**单个吧失败不中断整轮**。失败只记一条 `FAILED` 记录（含错误码和原因），
继续下一个，最后汇总。只有「登录态刷新失败」「拉列表失败」这类无意义继续的情况
才会整体终止。

## 吧详情页

点首页列表里的吧名进入，只展示吧的信息和签到入口：

```
← 逆水寒ol

[真实头像]  逆水寒ol
            Lv.14  日以继日
            245.3万成员 · 8.2万主题

[           签到           ]
```

- **数据不额外请求**。头像、成员数、主题数、等级名都来自 `forumGuide`，
  已在冷启动同步时存进 `forum` 表，进页面零延迟
- **单吧签到**用 `SingleForumSigner`，只签这一个吧，不跑整轮引擎
- 签到成功后调 `markForumSigned` 更新 `serverSigned`，返回首页列表立即反映
- 不显示帖子内容：本 App 的定位只是签到，加帖子列表会把体积和复杂度拉回去

## 每日状态与冷启动

首页状态以**服务端的 `is_sign` 为准**，不是本地记录。

`forum.serverSigned` 是持久化字段，昨天的 `true` 会残留到今天。所以每日首次
冷启动会：

```
抢占 yyyyMMdd#uid
  ├─ resetDailySignState()  清空所有吧的 serverSigned
  ├─ syncForums()           拉 forumGuide，填回服务端真实 is_sign
  └─ 若开启自动签 → SignService.start()
```

一个标记同时驱动重置和签到触发，避免「重置了但没签」「签了但界面是昨天的」这类不一致。

状态判定优先级：**服务端 `is_sign` > 本轮记录 > 未签到**。本地 `sign_record` 是历史，
可能含昨天结果，只在服务端没给标记时兜底。

状态文案不显示「经验 +N」：那个值来自签到成功那一刻的响应，是历史快照，
不代表当前状态。用户只需要知道「今日已签到」还是「未签到」。

## 版本组合

| 组件 | 版本 | 说明 |
|---|---|---|
| Gradle | 8.14.5 | 与上游 TiebaLite 一致 |
| AGP | 8.13.2 | **不要单独升 Gradle 9.x**，AGP 8.x 不支持 |
| Kotlin | 2.3.21 | Compose Compiler 已并入 Kotlin 插件 |
| KSP | 2.3.8 | 必须与 Kotlin 严格匹配 |
| JDK | 17 | AGP 8.13 要求 17+ |
| minSdk / target | 24 / 36 | |

仓库顺序：阿里云镜像在前、官方源在后。Gradle 按声明顺序尝试，不可达的仓库要等
完整连接超时；镜像命中后不再碰官方源，多列没有成本。能直连时把
`google()` / `mavenCentral()` 移到最前即可。

## 已知取舍

1. **不做定时签到。** 用「每天首次打开 App 自动签」替代：冷启动时用 DataStore
   的原子 `edit` 抢占 `yyyyMMdd#uid` 键，抢到才发起，所以同一天多次打开、
   快速双启动、多账号都不会重复。要真正的定时可挂 `AlarmManager`，但注意原版
   `initAutoSign` 的 `>=` 判断在「当天时刻已过」时不会排到明天。

2. **OAID 传空。** 未接 MSA OAID SDK，`oaid` 参数固定输出
   `{"v":"","sc":-200,"sup":0,"isTrackLimited":0}`，与原版在无 OAID 设备上一致。

3. **明文 HTTP。** `http://c.tieba.baidu.com/`，服务端按 Host 分流，改 https 会失败。

4. **签名密钥硬编码。** `tiebaclient!!!` 是服务端校验的固定值，不是泄露的凭据。

5. **多账号不并发。** 数据层支持多账号，但 `SignEngine` 有 `Mutex`，
   同一时刻只跑一个任务。

6. **详情页不显示等级进度条。** `forumGuide` 只返回 `level_id`（等级数字），
   没有经验值和升级阈值，画进度条只能臆造比例。真实进度要走 protobuf 的
   `getforumdetail`，会引入 Wire 依赖（体积 +约 2MB）。当前只显示 `Lv.N` 文字。

7. **唯一图片依赖是 Coil。** 只用于吧头像，取 2.7.0（2.x 最后一个稳定版）；
   3.x API 有 breaking change，在这个用途上没有收益。

## 构建脚本注记

`gradle.properties` 和 `gradle-wrapper.properties` 里的注释一律用英文。
这两个文件在部分编辑器/终端下按本地代码页读写，中文注释会被截断成乱码并吞掉
后面的键值行——曾导致 `distributionBase` 被并进注释行。

不要在这些文件里写 `org.gradle.java.home`，那会把仓库钉死在一台机器上。
用 `JAVA_HOME` 或命令行 `-Dorg.gradle.java.home=...`。

不要设 `core.autocrlf=true`：它会和 `.gitattributes` 的 `eol=lf` 打架，导致每次
checkout 后文件被改写、`git status` 永远显示有改动。本仓库已设 `core.autocrlf=false`，
换行统一交给 `.gitattributes` 管理。

### 命名约定

项目名统一用 **`tiebaSign`**（大写 S），对应：

| 位置 | 值 |
|---|---|
| 目录名 | `tiebaSign` |
| `settings.gradle.kts` | `rootProject.name = "tiebaSign"` |
| `applicationId` / Java 包 | `cn.crux92.tiebasign`（全小写，域名反写惯例） |
| 数据库文件 | `tebasign.db`（**刻意保持旧拼写**，见下） |

数据库名 `tebasign.db` 与项目名拼写不一致是**有意为之**：v1.1.0 的 APK 已用它建库，
改名会让已安装用户读不到自己已有的账号和签到历史。要改必须配套写一个
「把旧库文件重命名为新名」的迁移逻辑，不值得为此冒丢数据的风险。

## 网络层设计约束（改代码前必读）

这部分是踩过坑总结出来的，改动前请先理解原因，否则很容易重新引入崩溃。

### 拦截器不能抛异常

`FailureResponseInterceptor` **只写响应头，不抛异常**。

原因：Retrofit 的 `suspend` 接口在 OkHttp 的回调线程上恢复协程。如果协程此刻已经
结束或被取消，`resumeWithException` 找不到接收者，异常会直接交给线程的
`uncaughtExceptionHandler` —— 进程崩溃。调用方的 `try/catch` 完全接不住，
因为根本不在同一个调用栈上。

线上真实崩溃栈：

```
FATAL EXCEPTION: OkHttpClient Dispatcher
TiebaApiException: 亲，你之前已经签过了
  at FailureResponseInterceptor.intercept
  at okhttp3.internal.connection.RealCall
```

正确做法是：拦截器把 `error_code` / `error_msg` 写进响应头，
由调用方在 `await()` 之后检查 Bean 的 `errorCode` 字段，**在自己的协程里抛**。

### HTTP 头只能是 ASCII

错误消息（如「亲，你之前已经签过了」）写进响应头前必须 URL 编码。
否则 OkHttp 抛 `IllegalArgumentException: Unexpected char 0x4eb2` ——
同样发生在 OkHttp 线程，同样崩溃。

还原用 `TiebaFailureMarker.errorMessageOf()`。

### 各接口的 error_code 类型不一致

| Bean | 类型 |
|---|---|
| `SignResultBean` / `MSignBean` / `LoginBean` / `InitNickNameBean` | `String?` |
| `ForumGuideBean` | `Int` |
| `GetForumListBean` | `String` |

拦截器用 `JsonParser` 读原始 JSON，不用固定类型反序列化，否则会漏判。

### 340006 不表示登录失效

它表示「今天已签」。曾同时出现在 `AuthFailure.AUTH_ERROR_CODES` 和
`SignEngine.ALREADY_SIGNED_CODES` 里，导致签一个已签的吧会误弹「请重新登录」。

`AuthFailure` 现在会先看文案（「已经签过」类）再查错误码。

## 排查真机问题

```bash
# 崩溃栈（R8 混淆后的栈需要 mapping.txt 还原）
adb logcat -d -b crash

# 还原混淆栈（build/outputs/mapping/release/mapping.txt）
# 例：c5.c → cn.crux92.tiebasign.core.net.interceptor.FailureResponseInterceptor
```

release 包的类名被 R8 混淆成 `c5.c` 这种形式。排查时先用 `mapping.txt` 查，
再对应回源码，否则堆栈完全不可读。

## 许可

本项目以 **GNU General Public License v3.0** 授权，全文见 [LICENSE](LICENSE)。

这不是自选：本项目派生自 [TiebaLite](https://github.com/HuanCheng65/TiebaLite)，
而它同样是 GPL-3.0。以下内容直接移植或改写自上游，必须保持同一许可：

| 位置 | 派生内容 |
|---|---|
| `core/helios/` | Base32 / Hasher / XXHash / CRC32（逐行移植，约 865 行） |
| `core/device/UIDUtil.kt` | `cuid` / `c3_aid` 生成算法 |
| `core/net/interceptor/` | 拦截器链设计与 `tiebaclient!!!` 签名算法 |
| `core/sign/SignEngine.kt` | 签到流程（改写自 `SingleAccountSigner`） |

完整的来源、上游作者与派生范围见 [NOTICE](NOTICE)。

### 对使用者的实际影响

GPL-3.0 是**传染性**许可。如果你分发基于本项目的修改版：

- 必须以 GPL-3.0 开源你的修改
- 必须提供完整源码
- 必须保留版权声明

自己使用、不对外分发，则不受这些约束。

### 上游的附加意愿

TiebaLite 的 README 声明「本软件及源码仅供学习交流使用，严禁用于商业用途」。
这不是 GPL 的法律条款（GPL 本身允许商用），但作为对原作者的尊重，本项目沿用这一声明。

## 免责

非官方客户端，与百度公司无任何关联，不含任何破解或绕过风控的手段。
仅供个人账号的每日签到。使用本工具产生的任何后果（包括但不限于账号异常、签到失败）
由使用者自行承担。
