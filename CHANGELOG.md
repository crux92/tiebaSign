# Changelog

All notable changes to this project are documented here.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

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

[Unreleased]: https://github.com/crux92/tiebaSign/compare/v1.1.0...HEAD
[1.1.0]: https://github.com/crux92/tiebaSign/releases/tag/v1.1.0

