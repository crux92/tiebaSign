# 开发与构建

给要改代码或自行编译的人。只想装 APK 的话不需要看这份。

## 构建

### 前置

- JDK 17（**必须是 JDK，不能是 JRE**——缺 `javac` 时 Gradle 报 `No Java compiler found`）
- Android SDK：`platforms;android-36` + `build-tools;36.0.0`

### 常规构建

```bash
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

export JAVA_HOME=/path/to/jdk-17        # Windows: $env:JAVA_HOME = "C:\path\to\jdk-17"

./gradlew assembleDebug                 # app/build/outputs/apk/debug/
./gradlew assembleRelease               # 未配 keystore 时回退 debug 签名
```

### 没有完整 SDK 时

`scripts/build-debug.ps1` 在工程内自建可移植工具链，适合没有 Android Studio 的机器：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build-debug.ps1
```

依次完成：定位 JDK 17 → 定位已下载的 Gradle → 下载 `platform-36` 与 `build-tools-36`
（用 JDK 内置 TLS，绕开 PowerShell/curl 的 schannel 问题）→ 在 `./.sdk` 组装 SDK 布局
→ 生成 `./.keystore/debug.keystore` → 用工程内 `GRADLE_USER_HOME` 执行构建。

### 只验证资源与清单

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-offline.ps1 `
    -Sdk /path/to/build-tools
```

跑 `aapt2 compile` + `aapt2 link`，再核对 Kotlin 源码里每个 `R.xxx.yyy` 都能在生成的
`R.java` 中找到。**能证明**资源与清单合法、引用闭合；**不能证明** Kotlin 能编译。

## 版本组合

| 组件 | 版本 | 说明 |
|---|---|---|
| Gradle | 8.14.5 | 与上游 TiebaLite 一致 |
| AGP | 8.13.2 | **不要单独升 Gradle 9.x**，AGP 8.x 不支持 |
| Kotlin | 2.3.21 | Compose Compiler 已并入 Kotlin 插件 |
| KSP | 2.3.8 | 必须与 Kotlin 严格匹配 |
| JDK | 17 | AGP 8.13 要求 17+ |
| minSdk / target | 24 / 36 | |

仓库顺序：阿里云镜像在前、官方源在后。Gradle 按声明顺序尝试，不可达的仓库要等完整
连接超时；镜像命中后不再碰官方源，多列没有成本。能直连时把 `google()` / `mavenCentral()`
移到最前即可。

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

- **数据不额外请求**。头像、成员数、主题数、等级名都来自 `forumGuide`，已在冷启动
  同步时存进 `forum` 表，进页面零延迟
- **单吧签到**用 `SingleForumSigner`，只签这一个吧，不跑整轮引擎
- 签到成功后调 `markForumSigned` 更新 `serverSigned`，返回首页列表立即反映
- 不显示帖子内容：定位只是签到，加帖子列表会把体积和复杂度拉回去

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

状态文案不显示「经验 +N」：那个值来自签到成功那一刻的响应，是历史快照，不代表当前
状态。用户只需要知道「今日已签到」还是「未签到」。

## 已知取舍

1. **不做定时签到。** 用「每天首次打开 App 自动签」替代：冷启动时用 DataStore 的原子
   `edit` 抢占 `yyyyMMdd#uid` 键，抢到才发起，所以同一天多次打开、快速双启动、多账号
   都不会重复。要真正的定时可挂 `AlarmManager`，但注意原版 `initAutoSign` 的 `>=`
   判断在「当天时刻已过」时不会排到明天。

2. **OAID 传空。** 未接 MSA OAID SDK，`oaid` 参数固定输出
   `{"v":"","sc":-200,"sup":0,"isTrackLimited":0}`，与原版在无 OAID 设备上一致。

3. **明文 HTTP。** `http://c.tieba.baidu.com/`，服务端按 Host 分流，改 https 会失败。

4. **签名密钥硬编码。** `tiebaclient!!!` 是服务端校验的固定值，不是泄露的凭据。

5. **多账号不并发。** 数据层支持多账号，但 `SignEngine` 有 `Mutex`，同一时刻只跑一个任务。

6. **详情页不显示等级进度条。** `forumGuide` 只返回 `level_id`（等级数字），没有经验值和
   升级阈值，画进度条只能臆造比例。真实进度要走 protobuf 的 `getforumdetail`，会引入
   Wire 依赖（体积 +约 2MB）。当前只显示 `Lv.N` 文字。

7. **唯一图片依赖是 Coil。** 只用于吧头像，取 2.7.0（2.x 最后一个稳定版）；3.x API 有
   breaking change，在这个用途上没有收益。

## 命名约定

项目名统一用 **`tiebaSign`**（大写 S），对应：

| 位置 | 值 |
|---|---|
| 目录名 | `tiebaSign` |
| `settings.gradle.kts` | `rootProject.name = "tiebaSign"` |
| `applicationId` / Java 包 | `cn.crux92.tiebasign`（全小写，域名反写惯例） |
| 数据库文件 | `tebasign.db`（**刻意保持旧拼写**，见下） |

数据库名 `tebasign.db` 与项目名拼写不一致是**有意为之**：v1.1.0 的 APK 已用它建库，
改名会让已安装用户读不到自己已有的账号和签到历史。要改必须配套写一个「把旧库文件
重命名为新名」的迁移逻辑，不值得为此冒丢数据的风险。

## 构建脚本注记

`gradle.properties` 和 `gradle-wrapper.properties` 里的注释一律用英文。这两个文件在
部分编辑器/终端下按本地代码页读写，中文注释会被截断成乱码并吞掉后面的键值行——
曾导致 `distributionBase` 被并进注释行。

不要在这些文件里写 `org.gradle.java.home`，那会把仓库钉死在一台机器上。用 `JAVA_HOME`
或命令行 `-Dorg.gradle.java.home=...`。

不要设 `core.autocrlf=true`：它会和 `.gitattributes` 的 `eol=lf` 打架，导致每次 checkout
后文件被改写、`git status` 永远显示有改动。本仓库已设 `core.autocrlf=false`，换行统一
交给 `.gitattributes` 管理。

## 网络层设计约束（改代码前必读）

这部分是踩过坑总结的，改动前请先理解原因，否则很容易重新引入崩溃。

### 拦截器不能抛异常

`FailureResponseInterceptor` **只写响应头，不抛异常**。

原因：Retrofit 的 `suspend` 接口在 OkHttp 的回调线程上恢复协程。如果协程此刻已经结束
或被取消，`resumeWithException` 找不到接收者，异常会直接交给线程的
`uncaughtExceptionHandler` —— 进程崩溃。调用方的 `try/catch` 完全接不住，因为根本不在
同一个调用栈上。

线上真实崩溃栈：

```
FATAL EXCEPTION: OkHttpClient Dispatcher
TiebaApiException: 亲，你之前已经签过了
  at FailureResponseInterceptor.intercept
  at okhttp3.internal.connection.RealCall
```

正确做法：拦截器把 `error_code` / `error_msg` 写进响应头，由调用方在 `await()` 之后检查
Bean 的 `errorCode` 字段，**在自己的协程里抛**。

### HTTP 头只能是 ASCII

错误消息（如「亲，你之前已经签过了」）写进响应头前必须 URL 编码，否则 OkHttp 抛
`IllegalArgumentException: Unexpected char 0x4eb2` —— 同样发生在 OkHttp 线程，同样崩溃。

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

release 包的类名被 R8 混淆成 `c5.c` 这种形式。排查时先用 `mapping.txt` 查，再对应回
源码，否则堆栈完全不可读。

## 发版流程

```bash
# 1. 改 app/build.gradle.kts 的 versionCode / versionName
#    versionCode 必须单调递增，否则覆盖安装会失败
# 2. 在 CHANGELOG.md 的 [Unreleased] 下写改动，然后改成对应版本号
# 3. 同步 README 的版本与体积
# 4. 构建并验证签名指纹与上一版一致（否则无法覆盖安装）

./gradlew assembleRelease

# 5. 提交
git add -A
git commit -m "release: 1.4.2"

# 6. 打标签并推送
git tag -a v1.4.2 -m "1.4.2: 一句话说清这版做了什么"
git push origin main --follow-tags
```

`--follow-tags` 只推 annotated tag，`git tag -a` 创建的就是这种。轻量标签要单独推。

**tag 正文只写一行。** 格式 `<版本号>: <一句话>`，例如
`1.4.2: 吧详情页与单吧签到，修正每日状态误判`。

tag 正文和 Release 正文是两个东西：tag 是 `git log --decorate`、`git show`、各种 GUI 里
紧挨着提交显示的那行标题，写长了每次都要挤掉提交信息；Release 正文才是给用户看的完整说明，
放在 `dist/RELEASE_NOTES-x.y.z.md` 里。早期把 CHANGELOG 整段复制进 tag 正文，
结果一屏里全是重复文字，这也是把 tag 收成一行、Release 保持完整的原因。

发布到 GitHub Releases：

```bash
gh release create v1.4.2 app/build/outputs/apk/release/app-release.apk \
  --title "1.4.2" \
  --notes-file dist/RELEASE_NOTES-1.4.2.md
```

**Release 正文控制在一屏内。** 结构固定为：一句总述 → 要点列表 → 安装 → 已知限制 /
未验证 → SHA256 → 指向 CHANGELOG 的链接。

不要做这三件事：

- **不复述 CHANGELOG。** 每条一两句说清「改了什么、用户能感觉到什么」，根因分析、
  代码路径、ASCII 流程图都归 CHANGELOG 和 DEVELOPMENT.md。1.4.2 和 1.2.1 的初版正文
  分别有 3.4 KB 和 3.8 KB，已经是 CHANGELOG 的完整拷贝
- **不写一堆 `### 修复：xxx` 子标题。** 六七个小节撑出的目录比内容还长，改用粗体行首
- **不省略 SHA256 和安装命令。** 这是用户下载后真正要用的两样东西

更新已发布 Release 的正文（APK 和 tag 都不动）：

```bash
gh api -X PATCH repos/crux92/tiebaSign/releases/<release_id> --input patch.json
# patch.json 内容是 {"body": "..."}，用 -F body=@file 会被换行坑，直接传 JSON 更稳
```

`release_id` 用 `gh api repos/crux92/tiebaSign/releases` 查，不是 tag 名。
正文里带反引号和中文，写 JSON 时务必用 UTF-8 无 BOM 落盘，否则 GitHub 上显示乱码。

## 不要提交的东西

`.gitignore` 已覆盖大部分，人工确认这几点：

- `local.properties`（含本机 SDK 路径）
- `.gradle-home/`、`.sdk/`、`.keystore/`（构建工具链与签名）
- `app/build/`、`dist/*.apk`（产物，`dist/*.md` 要入库）
- `.tools/`（本机的证书与临时工具）

签名文件 **绝不能入库**。当前 release 用的是工程内生成的 debug keystore，
只用于自用安装，不适合上架任何应用商店。

