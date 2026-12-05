# Changelog

All notable changes to this project are documented here.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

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

[Unreleased]: https://github.com/crux92/tiebaSign/compare/v1.2.1...HEAD
[1.2.1]: https://github.com/crux92/tiebaSign/compare/v1.1.0...v1.2.1
[1.1.0]: https://github.com/crux92/tiebaSign/releases/tag/v1.1.0

