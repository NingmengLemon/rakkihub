# Gradle 模块目录布局

> 状态：已落地架构参考（C138 落地模块分层，C143 新增 `:tools:provider-mock`，C221 补齐 CI 全模块单测）。

## 设计目标与约定

- 根目录按职责分为 `app/`、`core/`、`integrations/`、`platform/`、`tools/`，避免十余个模块平铺。
- **保留扁平 Gradle project path**（如 `:ai`、`:workspace`、`:oauth`）：通过 `settings.gradle.kts` 映射 `project(path).projectDir = file(dir)`，不把 project path 改为 `:core:ai`，避免大面积改动 `project(":...")` 引用与 CI 任务名。
- `app/` 与 `app/baselineprofile/` 留在根目录：保留 `app/app.key`、APK/mapping 产物路径、签名 `storeFile` 与 `:app:baselineprofile` 的 `targetProjectPath` 不变。

## 目录结构

```text
app/                         # 应用入口与 baselineprofile
  baselineprofile/

core/
  ai/
  common/
  document/
  material3/                 # 内含 git submodule: core/material3/material-color-utilities
  ui/

integrations/
  mediagen/
  oauth/
  search/
  speech/

platform/
  terminal/
  web/                       # 消费根目录 web-ui/ 构建产物
  workspace/

tools/
  provider-mock/             # JVM 工具模块（project path: :tools:provider-mock）
  ...                        # 其他非 Gradle 工具与脚本（i18n、mark-assets、trace 等）

build-logic/                 # included build
web-ui/                      # React 前端
docs/
```

## 维护注意

- **新增或移动模块**：在 `settings.gradle.kts` 同步 `relocatedModules`（或显式 `include`），并同步更新 `AGENTS.md` 模块列表、`.github/workflows/checks.yml` 单测任务列表与根 `build.gradle.kts` 的 Spotless 排除规则。
- **`material3` submodule**：位于 `core/material3/material-color-utilities`，根 `build.gradle.kts` 通过 `targetExclude("core/material3/material-color-utilities/**")` 将其排除出 Spotless；克隆或切换分支后需确保 submodule 已初始化（`git submodule update --init --recursive`）。
- **`:app` 留在根目录**：若未来决定迁移至 `apps/app`，需同步调整每日构建签名路径、APK/mapping 产物路径、`baselineprofile` 与所有 `app/` 文档路径，应作为独立变更处理。
