# 定制分支

本仓库基于上游 [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) 维护一组个人定制：裁剪不需要的功能、修复问题，并按需补充功能。

| 文档 | 内容 |
| --- | --- |
| `README.md` | 分支模型、上游参考流程、定制与评审原则 |
| [`checklist.md`](checklist.md) | 定制清单索引：编号、内容与性质 |
| [`checklist/`](checklist/) | 分领域明细：落点、理由、合并注意与测试 |
| [`design/`](design/README.md) | 设计文档与架构参考（按进行中 / 暂缓 / 已落地分类） |
| [`backup/`](backup/README.md) | 备份归档格式、恢复与转换链路、验收标准 |
| [`build.md`](build.md) | 本地与 CI 构建、测试、格式检查、文档检查与设备测试 |
| [`locale.md`](locale.md) | 四份 locale 的增删文案、品牌改写与标点规范 |
| [`prompts.md`](prompts.md) | 默认提示词现状与后续重写草稿 |
| [`roadmap.md`](roadmap.md) | 独立更新策略、数据层要求、待办方向与已知缺口 |
| [`history/`](history/) | 已完成批次记录、上游查看点与历史审计归档 |

## 分支模型

| 分支 | 用途 |
| --- | --- |
| `ref` | 上游镜像，只跟随上游，不承载任何本地提交，任何时刻都应可 fast-forward |
| `main` | 唯一工作分支，全部定制提交集中在这里 |

远端配置：

| 远端 | 仓库 | 用途 |
| --- | --- | --- |
| `origin` | NingmengLemon/rakkihub | 本仓库，默认分支 `main`；已从 GitHub fork network 脱离 |
| `upstream` | rikkahub/rikkahub | 官方仓库，只读（push 地址为 `DISABLED_no_push_to_upstream`） |

`origin/ref` 与 `origin/main` 均需保留。`spotlessCheck` 以 `origin/main` 为 ratchet 基点，见 [`build.md`](build.md)。

## 上游参考流程

本仓库采用独立更新策略：上游只读不合。更新上游镜像 `ref`：

```powershell
git fetch upstream --no-tags
git checkout ref
git merge --ff-only upstream/master
git push origin ref
```

`ref` 必须始终 `--ff-only`；如遇非快进，说明有提交误落到 `ref`，需先排查再继续。

查看自上次查看点以来的上游提交：

```powershell
git log --oneline <上次查看点>..upstream/master
```

当前上游查看点与历史移植记录见 [`history/upstream.md`](history/upstream.md)。模块筛选原则与完整移植流程见 [`roadmap.md`](roadmap.md) 的「定位与独立更新」一节；新增或修改文案按 [`locale.md`](locale.md) 处理。

## 定制原则

### `app/` 与 `core/ai/` 边界

- **`app/`**：独立更新下不再为降低合并冲突而保留死代码或入口空壳；不需要的功能直接删除，核心文件按需直接修改。
- **`core/ai/`**：仍会对照上游协议与模型注册表移植改动，尽量保持改动聚焦；移植 `core/ai/util/Request.kt` 时必须保留 C3 与 C96 的删除。

### 数据结构与兼容性

Room schema 与 `Settings` 允许按需演进，但必须守住对自家历史构建的兼容：

- **Room 变更必须附带迁移**：同一安装下旧构建数据通过迁移链升级；跨安装恢复自家历史备份（`v33..ROOM_VERSION`）通过 `OfficialDatabaseSchema.KNOWN_OUR_IDENTITIES` 核对指纹并复用转换层重写外来附件路径（C228），因此每次升级 Room 版本时需同步登记新版本指纹（`OfficialDatabaseSchemaTest` 强制校验）。
- **新增序列化字段必须带默认值**：覆盖 `UIMessage`、`Conversation`、`Assistant` 与 DataStore 的 `Settings` 等持久模型，确保旧数据可无损解码。不兼容的新配置块优先使用独立 DataStore key（如 `stdioMcpServers`）。
- **禁止变更已有字段与 DataStore key 的含义**：字段语义变化不会反映在 schema 指纹上，基于 header 的恢复判定无法识别。确实需要更改含义时，必须先建立写入侧的逐列映射表与完整性测试。
- **同步维护官方兼容导出**：当前 Room 版本高于官方 v32 基线时，官方兼容导出依赖 `OfficialSchemaTrimmer`、`OfficialDatabaseAdapter` 与 `OfficialSettings.forOfficialExport()`（详细范围见 [`backup/README.md`](backup/README.md)）；引入未登记的 schema 分叉或官方不认识的多态子类/枚举值时，需同步补齐导出裁剪/过滤逻辑，否则官方兼容出口会刻意失败或导致官方端解码失败。
- **变更后重跑验收**：改动 Room schema 或 `Settings` 后，按 [`backup/acceptance.md`](backup/acceptance.md) 跑完 `data.sync` 测试并核对覆盖范围。

### 一个定制一个提交

提交信息遵守 Conventional Commits。每项独立定制占一个提交，并在同一提交内同步更新 [`checklist.md`](checklist.md) 索引与 [`checklist/`](checklist/) 明细；确属共享同一批实现、无法拆分独立编译的改动才可合为一个提交并在正文逐项说明。

审计全部定制：

```powershell
git log --oneline ref..main
```

### Review 门禁

每批较大改动完成、推送 `origin/main` 之前，必须派发独立上下文的 `subagent`（不要使用 `subagent_fork`）加载 `code-review` 技能，以 `origin/main..main` 为基线做 Standards + Spec 双轴审查（全量审计使用 `ref..main`）。未通过须修复并重跑，通过后才可推送。

### 文档与实现

- 写文档前先核对源码，不从旧文档搬运运行时行为，不写容易快速过期的行号、文件总数或逐次测试流水账。
- 现状文档只写当前事实与明确缺口，不混入「以前是 X、后来改成 Y」的操作日志；已完成的历史记录归入 [`history/`](history/)。
- 代码改变行为时，在同一提交内同步更新受影响文档。
