# Git 操作指南

本文件给出从零到发布到 GitHub 的完整步骤。**仓库已初始化并暂存，但未提交**——
所有提交、远程、推送都需要你确认后手动执行。

## 当前状态

```
已执行：git init -b main
已执行：git add -A            （97 个文件已暂存）
未执行：git commit / git remote / git push
```

验证当前状态：

```bash
git status --short          # 应显示 97 个 A（已暂存）
git diff --cached --stat    # 查看暂存内容统计
```

---

## 1. 首次提交

```bash
cd /path/to/tiebaSign

git commit -m "chore: initialize repository

Standalone Tieba daily-signing app extracted from TiebaLite.
- WebView login, 7-request signing chain, msign batch + per-forum fallback
- Room storage for accounts, runs, per-forum records, forum snapshot
- Foreground service with progress/result notifications
- Daily-first-launch auto sign, duplicate-run protection
"
```

---

## 2. 建远程仓库

### GitHub（网页）

1. 打开 <https://github.com/new>
2. **Repository name**：`tiebaSign`（或你喜欢的名字）
3. **Description**：`独立的贴吧一键签到 App`
4. **Public / Private**：按需。注意本仓库含百度协议常量，公开前确认你接受
5. **不要**勾选 "Add a README file" / ".gitignore" / "license"——
   本地已有这些文件，勾了会产生冲突
6. 点 **Create repository**

### GitHub CLI（更快）

```bash
gh repo create tiebaSign --private --source=. --remote=origin --push
```

这一条命令会建仓库、加 remote、推送。如果不想一步到底，去掉 `--push`：

```bash
gh repo create tiebaSign --private --source=. --remote=origin
```

---

## 3. 关联并推送

```bash
# 关联远程（替换 YOUR_NAME）
git remote add origin https://github.com/YOUR_NAME/tiebaSign.git

# 推送主分支并建立追踪
git push -u origin main
```

用 SSH 的话：

```bash
git remote add origin git@github.com:YOUR_NAME/tiebaSign.git
git push -u origin main
```

---

## 4. 打版本标签

`CHANGELOG.md` 里已有 `1.0.0` 和 `1.1.0` 两节，对应现有提交历史。

```bash
# 先确认要标记的提交
git log --oneline

git tag -a v1.1.0 -m "1.1.0: 关注吧列表、通知权限、防重复签到"
git push origin v1.1.0
```

之后每次发版：

```bash
# 1. 改 app/build.gradle.kts 里的 versionCode / versionName
# 2. 在 CHANGELOG.md 的 [Unreleased] 下写改动
# 3. 提交
git add -A
git commit -m "release: 1.2.0"

# 4. 打标签并推送
git tag -a v1.2.0 -m "1.2.0"
git push origin main --tags
```

---

## 5. 不要提交的东西

`.gitignore` 已覆盖，但提交前值得知道为什么：

| 路径 | 原因 |
|---|---|
| `local.properties` | 含本机 SDK 绝对路径 |
| `.keystore/` `*.jks` | 签名私钥 |
| `.sdk/` `.tools/` | `build-debug.ps1` 下载的便携工具链（350 MB） |
| `.gradle-home/` | 构建缓存（1.4 GB） |
| `build/` `app/build/` | 编译产物 |
| `dist/` | 打好的 APK |

误提交后的急救（**仅限尚未 push**）：

```bash
git rm --cached local.properties      # 从索引移除，保留工作区文件
git commit --amend --no-edit
```

已经 push 的话必须改写历史，并且**立即作废泄露的凭据**（换 keystore、改密码）。
git 的历史改写无法撤回已被他人拉取的副本。

---

## 6. 日常开发

```bash
git switch -c feat/some-feature   # 开分支
# ... 改代码 ...
git add -A
git commit -m "feat: 做了什么"

git switch main
git merge --no-ff feat/some-feature
git push
```

提交信息建议用 `feat:` / `fix:` / `chore:` / `docs:` / `refactor:` 前缀，
和 `CHANGELOG.md` 的 Added / Fixed 对应。

---

## 7. 提交前自检

```bash
./gradlew assembleDebug           # 能编译
git status --short                # 没有意外文件
git diff --cached | grep -iE 'password|secret|token'  # 无凭据
```

`scripts/verify-offline.ps1` 可以只验证资源与清单，比完整构建快得多。

---

## 常见问题

**Q: `git add` 报一堆 CRLF 警告**

`.gitattributes` 声明了换行规则，警告是正常的（Git 会在入库时转换）。
出现几十条说明批次大，不影响结果。

**Q: 想在另一台机器上继续开发**

```bash
git clone https://github.com/YOUR_NAME/tiebaSign.git
cd tiebaSign
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
export JAVA_HOME=/path/to/jdk-17
./gradlew assembleDebug
```

`local.properties` 不入库，必须自己生成。

**Q: 中文文件名显示成 `\344\270\255`**

```bash
git config core.quotepath false
```

本仓库已在初始化时设置过，克隆到新机器需要重设。

**Q: 想公开仓库但担心协议常量**

`tiebaclient!!!`、`md5`、`signmd5` 是服务端校验的固定值，不是你的凭据。
公开它们不泄露你的账号，但会让别人也能构造同类请求。自行判断。
