# Changelog

All notable changes to this project are documented here.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.5.0] - 2026-12-12

### Added

- **Continuous sign-in days per forum.** Each forum row and the detail page now
  show 已签到 · 连续 N 天. The value comes from two sources, both per-forum:
  `msign` returns `sign_day_count` for the batch it handles, `sign` returns
  `cont_sign_num` for the single forum it signs. Forums outside the batch get
  their number from the per-forum call, so every signed forum ends up with a
  real value rather than a guess.

  `ForumEntity` and `SignRecordEntity` gained a non-null `contSignDays` column
  (`-1` = unknown), database goes to v5 with an additive migration on both
  tables. The column is non-null on purpose: the migration declares
  `NOT NULL DEFAULT -1`, and a nullable Kotlin field would fail Room's
  post-migration schema check at runtime.

  `saveForumSnapshot` keeps the previous value when the incoming snapshot has
  none, because the forum list is fetched from `forumGuide`, which carries no
  day count. Without that, every list refresh would erase the real number.

- **Stop button.** A 停止签到 button appears while a run is in progress.
  It sets a flag rather than cancelling the coroutine, so the engine finishes
  the current forum and then exits the loop with the forums already signed
  persisted. Cancelling outright would have dropped the whole run's records.

### Fixed

- **A rate-limited batch aborted the entire run.** `340011` used to terminate
  the run with 高峰期无法签到, which meant that once the batch endpoint refused,
  forums with no signature could never be signed — every retry hit the same
  wall.

  The code is also misread as a peak-hour condition: it appears at 01:50 too,
  after the batch has already been used once today. Its real meaning is closer
  to 「this batch cannot be signed with `msign` again right now」.

  Behaviour now: if every remaining forum is already signed, the run ends
  normally as 已签到 instead of reporting a failure; otherwise the batch is
  skipped and the per-forum loop continues. Forums already signed return
  `160002` immediately, so the fallback costs almost nothing.

- **Progress notification left behind.** `stopForeground` used
  `STOP_FOREGROUND_DETACH`, which detaches the notification from the service
  but leaves it in the shade, so 签到完成 and the result notification sat side
  by side. Now `STOP_FOREGROUND_REMOVE` plus an explicit `cancel`, and the
  result notification has a fixed id.

### Changed

- **Quiet hours.** Automatic signing is skipped between 00:00 and 01:00, the
  window where the service rejects nearly everything. Manual signing is
  unaffected.

- **Diagnostic interceptor removed.** It wrote raw responses to
  `Android/data/.../files/diag.log` while the day-count data source was being
  identified. Both sources are now confirmed, so the interceptor and its two
  wiring points are gone.

## [1.4.2] - 2026-12-06

### Added

- **吧详情页.** Tapping a forum in the home list opens a page with its avatar,
  name, level, member count and thread count, plus a button to sign that one
  forum. `SingleForumSigner` signs a single forum without running the whole
  engine, so 补签 one forum does not trigger a 187-forum pass.
- **Forum display fields.** `forumGuide` already returned `avatar`,
  `member_count`, `thread_num` and `level_name`, but `ForumEntity` persisted
  only four columns, so the detail page had nothing real to show. The four
  fields are now stored; database goes to v4 with an additive migration.
- **Coil 2.7.0** for avatar loading. Only image dependency in the project;
  2.x is the last stable line.

### Fixed

- **List showed 已签到 for forums not signed today.** `forum.serverSigned` is
  persisted, so yesterday's `true` survived into today. Only a fresh snapshot
  could clear it, and that only happened after a full signing run.

  Cold start now calls `resetDailySignState()` to clear every flag, then
  `syncForums()` to fetch the real `is_sign`. Status resolution also flipped to
  prefer the server flag over the local record; the local record is history and
  may hold yesterday's result.

  The daily claim key drives both the reset and the auto-sign trigger. One
  marker avoids the split states: reset without signing, or signing while the
  UI still shows yesterday.

- **Status text showed 经验 +N.** That number came from the sign response at the
  moment of signing, describing the past rather than the current state. The
  level bar has no real progress data either, so the number implied an accuracy
  that did not exist. Text is now 今日已签到 / 未签到, with the failure reason
  kept for failed forums.

- **Scroll position lost after returning from a forum.** Entering the detail
  page destroys the home composable tree, so `rememberLazyListState` lost its
  value and a 187-row list jumped back to the top. The position now lives in
  `HomeViewModel`, which outlives the screen switch.

- **System back gesture exited the app.** The app uses hand-written routing, not
  Navigation Compose, so without a `BackHandler` the gesture finished the
  Activity and dropped the user on the launcher. `BackHandler(onBack = onBack)`
  now routes gesture, toolbar arrow and hardware back through the same callback.

- **Detail page button wrapped onto two lines.** A fixed 88dp width could not
  fit 已签到 at large system font sizes. The button is now full width.

- **Detail page showed the forum name twice.** The toolbar title repeated the
  name already shown in the content area, and a long name filled the whole bar.
  The toolbar now carries only the back arrow; the name moved into the content
  area at `titleMedium`, free to wrap.

### Changed

- **Launcher icon flattened.** The foreground drew a second rounded rectangle at
  16% white over a flat blue background, reading as a button inside a button.
  The inner frame is gone; the background is a vertical gradient
  (#2E5BC7 → #4F8BF5) and the check is a stroked path with round caps instead of
  a filled polygon. Pre-API-26 fallbacks drop the frame too, keeping a solid
  fill since their vector drawables cannot express gradients.

- Detail page drops the separate 签到状态 card: the button itself already says
  whether the forum is signed, so the card only repeated it.

### Removed

- `ForumDetailState.statusText` and the 经验 +N formatting, now that the status
  card is gone and the button carries the state.

## [1.2.1] - 2026-12-05

### Fixed

- **Crash when signing a forum that was already signed today.** The process died with
  `TiebaApiException: 亲，你之前已经签过了` on the OkHttp dispatcher thread. Root cause
  and both fixes are described below, because the naive fix made it worse.

  `FailureResponseInterceptor` used to `throw TiebaApiException` directly. Retrofit
  resumes a `suspend` call on the OkHttp callback thread; if the coroutine has already
  completed or been cancelled, `resumeWithException` finds no receiver and the throwable
  goes straight to `Thread.uncaughtExceptionHandler`, killing the process. A `try/catch`
  at the call site cannot help — the throw does not happen on that call stack.

  The interceptor now writes `X-Tieba-Error-Code` / `X-Tieba-Error-Msg` response headers
  and never throws. Callers check the parsed bean's `errorCode` after `await()` and
  raise `TiebaApiException` **inside their own coroutine**, where `try/catch` works.

  The first attempt at this fix introduced a second crash:
  `IllegalArgumentException: Unexpected char 0x4eb2 in X-Tieba-Error-Msg value: 亲，...`.
  HTTP header values must be ASCII, so the message is now `URLEncoder`-encoded and
  decoded via `TiebaFailureMarker`.

- **Error code 340006 had contradictory meanings.** It was listed in both
  `AuthFailure.AUTH_ERROR_CODES` ("session expired") and
  `SignEngine.ALREADY_SIGNED_CODES` ("already signed today"). Signing an already-signed
  forum could therefore trigger a spurious "please log in again" banner. Removed from
  the auth list; `AuthFailure` now short-circuits on "已经签过" style messages before
  any code check.

- **Progress counter started at `1/N-50`.** After `msign` batch-signed the first batch,
  the per-forum loop used `remaining.size` as the denominator and `index` as the
  numerator, so progress restarted at 1 and the total shrank by the batch size.
  The denominator is now `msignHandled + remaining.size` and the counter continues from
  `msignHandled + index`.

- **Followed-forum pagination requested page 0.** `forumGuide` was called with
  `page_no` starting at 0 while TiebaLite starts at 1, causing a duplicated first page
  and shifted later pages. Both call sites now start at 1 and deduplicate by `forumId`
  via `LinkedHashMap`.

### Changed

- **Followed-forum list sorted by level.** Queries now use
  `ORDER BY level DESC, forumName ASC`, matching TiebaLite's signing order, so the list
  is stable across refreshes instead of following the server's unordered response.
- **Per-forum status has three tiers.** Current-run record → server `is_sign` marker →
  pending. Previously only the current run was consulted, so forums signed earlier in
  the day showed as "未签到".
- `ForumDao.insertAll` uses `onConflict = REPLACE`, and `saveForumSnapshot` deduplicates
  defensively. A duplicate `forumId` used to violate the unique index and crash the
  write path.

### Fixed (robustness)

- Persisting results, saving the forum snapshot and posting the notification are now
  each wrapped independently. Signing already succeeded at that point; a failure in any
  of these must not abort the run or swallow the result notification.
- `finally` block no longer calls `stopForegroundCompat()` unguarded.

## [1.1.0] - 2026-12-04

First public release. The repository history starts here: 1.0.0 existed only as a
local build before the project was published, so it has no tag or commit to link to.
Its feature set is included in this entry.

### Added

- Standalone extraction of the Tieba signing feature from TiebaLite.
- WebView-based Baidu login capturing `BDUSS` / `STOKEN`, exchanged for `tbs` via
  `/c/s/login`.
- Signing engine: `msign` batch first, then per-forum fallback. A failed forum is
  recorded and skipped rather than aborting the run.
- Foreground service with progress and result notifications
  (`成功 N 个吧，失败 M 个吧`).
- Daily-first-launch auto sign, guarded by an atomic `yyyyMMdd#uid` claim.
- Sign-in-state expiry detection with a one-tap re-login banner.
- Room storage for accounts, per-run summaries and per-forum records.
- Quick-settings tile and boot-completed catch-up.
- **Followed-forum list with per-forum daily status.** A new `forum` table caches the
  forum snapshot so the home screen can list every followed forum, not just the ones
  the current run touched. Each row shows name, level and today's status
  (`signed` / `already signed` / `pending` / `failed` with reason).
- **Refresh list without signing.** New "refresh" action pulls `/c/f/forum/forumGuide`
  directly instead of triggering a full signing run.
- **Notification permission handling.** On Android 13+ the app requests
  `POST_NOTIFICATIONS` once at first launch. A dismissible banner distinguishes
  "never asked", "denied" and "disabled in system settings", routing the last case to
  the system notification settings page.
- **Duplicate-run protection.** Three layers: the button is disabled while running,
  the ViewModel refuses early, and `SignRunState.tryAcquire()` provides atomic
  exclusion at the service level. Quick-settings tile shows a toast when rejected.

### Changed

- Database version 1 → 2 with an additive `MIGRATION_1_2`; existing accounts and
  signing history are preserved.
- `SignService.start()` now returns whether the run was accepted.

### Fixed

- Double `tryAcquire()` between `start()` and `onStartCommand()` would have rejected
  every first run.
- A stalled acquire no longer locks the UI in "signing" forever.

[Unreleased]: https://github.com/crux92/tiebaSign/compare/v1.4.2...HEAD
[1.4.2]: https://github.com/crux92/tiebaSign/compare/v1.2.1...v1.4.2
[1.2.1]: https://github.com/crux92/tiebaSign/compare/v1.1.0...v1.2.1
[1.1.0]: https://github.com/crux92/tiebaSign/releases/tag/v1.1.0
