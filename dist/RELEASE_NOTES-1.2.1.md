## 1.2.1

修掉一个会让 App 直接闪退的问题，并纠正了四处数据展示错误。

### 修复：签到已签过的吧会导致 App 闪退

这是本次最重要的修复。现象是点「一键签到」后 App 直接退回桌面，`logcat` 里是：

```
FATAL EXCEPTION: OkHttpClient Dispatcher
TiebaApiException: 亲，你之前已经签过了
```

**根因**：网络层拦截器在 OkHttp 的回调线程上直接 `throw` 业务异常。Retrofit 的 `suspend`
接口在这个线程上恢复协程，如果协程此时已经结束或被取消，异常没有接收者，会直接交给
线程的 `uncaughtExceptionHandler` —— 进程当场崩溃。调用方写的 `try/catch` 接不住，
因为根本不在同一个调用栈上。

**改法**：拦截器不再抛异常，改为把错误码写进响应头；由调用方在自己的协程里检查并抛出。
这样异常只可能出现在 `await()` 处，一定能被捕获。

顺带记一笔：这个修复的第一版又引入了新崩溃 ——
`IllegalArgumentException: Unexpected char 0x4eb2 in X-Tieba-Error-Msg value: 亲，你之前已经签过了`。
HTTP 头只允许 ASCII，中文必须编码后才能放进去。

### 修复：错误码 340006 含义冲突

它在 `AuthFailure` 里被当作「登录失效」，在 `SignEngine` 里被当作「今天已签」。
结果是签一个已签过的吧，会错误弹出「请重新登录」横幅。已从登录失效列表移除，
并让「已经签过」类文案优先短路。

### 修复：签到进度从 `1/N-50` 开始

`msign` 批量签完第一批后，逐个签的循环用「剩余数量」当分母、「序号」当分子，
导致进度重新从 1 开始，总数还少了批量签的那部分。现在分母是本轮实际处理的全部吧，
计数也接着批量签的数量往下走。

### 修复：翻页从第 0 页开始

`forumGuide` 的 `page_no` 从 0 起，而 TiebaLite 从 1 起。这会导致第一页重复请求、
后续页码整体偏移，关注列表可能漏吧或重复。两处调用点都改为从 1 开始，
并按 `forumId` 去重。

### 改进：列表排序与状态判定

- **关注吧按等级排序**：`ORDER BY level DESC, forumName ASC`，与 TiebaLite 一致，
  刷新后顺序不再跳动
- **状态判定改为三层**：本轮结果 → 服务端 `is_sign` 标记 → 未签到。之前只看本轮记录，
  导致今天早些时候签过的吧显示为「未签到」
- **写入加上冲突保护**：`@Insert(onConflict = REPLACE)` + 防御性去重。
  重复的 `forumId` 会撞唯一索引，之前会让写库直接抛异常

### 其他

- 落库、保存快照、发通知三者各自独立包裹异常，任一步失败都不影响签到结果
- `finally` 里的前台服务停止调用加了保护

---

### 安装

| 文件 | 大小 | 包名 |
|---|---|---|
| `tiebaSign-1.2.1-release.apk` | 1.62 MB | `cn.crux92.tiebasign` |
| `tiebaSign-1.2.1-debug.apk` | 20.16 MB | `cn.crux92.tiebasign.debug` |

```
adb install -r tiebaSign-1.2.1-release.apk
```

从 1.1.0 覆盖安装即可，登录态和签到历史都保留（数据库 schema 未变）。

### 已验证

- OnePlus 9R / Android 14 真机实测：点「一键签到」不再闪退，进程稳定存活
- `logcat -b crash` 为空
- 187 个关注吧全部正确显示「今日已签」

**未验证**：进度计数修复（`1/N-50` → 正确值）。测试账号的 187 个吧当天已全部签完，
走的是「全部跳过」分支，没有进入逐个签到循环。需要等次日重置或换未签到的账号才能确认。

### SHA256

```
80BA37C7494DACE8BDA51A60636E4ED6722BF91EB742496CD2FB1C8A712BE4A8  tiebaSign-1.2.1-release.apk
C0C66E0FB3848C18947271EAD56B2D008A421052102C7133AFDE777C9BFF7DFF  tiebaSign-1.2.1-debug.apk
```
