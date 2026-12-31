# 构建与测试

## 前提

以下四项不在仓库内，缺任何一项都会在特定任务上失败：

- JDK 必须是 HotSpot 或 JBR（JDK 21+）。OpenJ9 缺少 `jdk.jfr.Event`，运行 KSP 时会抛 `NoClassDefFoundError`
- `local.properties` 提供 release 签名配置（已 gitignore）
- `core/material3/material-color-utilities` 是 git submodule，未初始化时 `:material3:compileDebugKotlin` 报 `Unresolved reference 'dynamiccolor'`
- 文档检查使用全局安装的 `markdownlint-cli2`（不在仓库依赖内）

## 构建

```powershell
$env:JAVA_HOME='<path-to-hotspot-jdk>'; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"
.\gradlew.bat :app:assembleGithubDebug :app:assembleGithubRelease
```

App 有 `distribution` 维度的 product flavor（`github` / `play`），本分支日常只使用 `github` 渠道（`play` 仅用于上架 Google Play）。

产物位于 `app/build/outputs/apk/github/debug/` 与 `app/build/outputs/apk/github/release/`，包含 universal 与分 ABI 包。debug 的 `applicationId` 是 `top.lemoneko.rakkihub.debug`，release 是 `top.lemoneko.rakkihub`，两者与官方版 `me.rerere.rikkahub` 均不同，可以共存安装。

## 版本号

`versionCode` 与 `versionName` 由 `app/build.gradle.kts` 从 git 推导：`versionCode = upstreamVersionCode + 提交数`，`versionName = <upstreamVersionName>-custom.<提交数>+<短 SHA>`（基线常量见 `app/build.gradle.kts` 中的 `upstreamVersionCode` / `upstreamVersionName`）。提交数取 `git rev-list --count HEAD`，不加 dirty 后缀。浅克隆（`--depth=1`）会导致提交数失真，需要完整历史；构建环境必须可找到 `git` 可执行文件。

## 测试

```powershell
$env:JAVA_HOME='<path-to-hotspot-jdk>'; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"
.\gradlew.bat test --continue --console=plain
```

`test` 覆盖所有模块，`app` 会按 `github`/`play` × `debug`/`release` 组合执行。Windows 下若遇 Kotlin 编译器守护进程绑定回环端口被系统动态保留区间拦截，可附加 `"-Pkotlin.compiler.execution.strategy=in-process"`（PowerShell 中需加引号）。

### Windows 本地与 Linux CI 的判据

- **Linux CI**（`.github/workflows/checks.yml`）：执行 `web-ui` 的 `pnpm typecheck` 与 `pnpm check:markdown`、Spotless 格式检查，以及全部含 JVM 单测模块的单元测试，判据为全绿。
- **Windows 本地**：判据为「没有新增失败」。下列测试类依赖类 Unix 文件系统或文件原子替换语义，在 Windows + 标准 HotSpot JDK 下存在已知环境失败（Android Studio 自带 JBR 21 下 DataStore 相关用例通常可通过，对比时以同一 JDK 前后为准）：
  - `app`: `data.datastore.SettingsStoreTest`、`data.ai.account.ProviderAccountManagerTest`（DataStore 在 Windows 上无法 rename 覆盖被占用的目标文件）
  - `workspace`: `ExampleUnitTest`（硬编码 `/bin/sh` 与 `unix:mode`）、`RootfsInstallerTest`（软链断言期望 `/bin/busybox`）、`SshWorkspaceBackendTest`（路径断言要求 Unix 绝对路径）

## 格式检查

`spotlessApply` 与 `spotlessCheck` 使用 ktlint，通过 `ratchetFrom("origin/main")` 只检查相对 `origin/main` 改动过的文件，避免历史文件无关违规一次性爆发。

CI 的 `checks` workflow 在 push 时会把 `origin/main` 指向本次推送前的提交（`github.event.before`）；PR 使用基线 `origin/main`；手动触发或基点不可达时跳过格式检查。改动碰到含既有格式问题的历史文件时，顺手一并格式化即可。

## 文档检查

在仓库根目录运行 `markdownlint-cli2`，自动加载 `.markdownlint-cli2.jsonc`（不要从 `docs/` 子目录运行）：

```powershell
markdownlint-cli2
```

规则覆盖 `docs/**/*.md`、`AGENTS.md`、`README.md`、`platform/terminal/README.md`，关闭了 `MD013`（长行）、`MD033`/`MD041`（README 内联 HTML）与 `MD060`（CJK 表格竖线对齐）。新增或修改文档后应保持 0 error。

## 设备上的 androidTest

- 若手动推包安装，覆盖前先清理 `/data/local/tmp` 下的旧同名文件，避免旧字节残留导致测试进程解析不到新类
- 部分系统限制会拦截 Gradle 直装（`INSTALL_FAILED_USER_RESTRICTED`）；此时可通过 `adb install -r` 或推送到 `/data/local/tmp` 后以 root `pm install -r -d --user 0 <apk>` 安装
- 备份验收样本含私人数据，存放于设备侧而非仓库内，缺失时对应测试自动跳过，见 [`backup/acceptance.md`](backup/acceptance.md)
