# 文档

| 路径 | 内容 |
| --- | --- |
| [`custom/`](custom/README.md) | 本分支在上游之上的定制：分支模型、流程、定制清单、设计文档、构建、locale、备份与导入、路线 |
| [`references/`](references/chat-generation-pipeline.md) | 消息生成链路参考文档（已按本分支 `ChatService` / `AgentLoop` 架构同步） |
| `icon.png` | 通用应用图标，由 `tools/gen-icons.py` 生成 |
| `readme-icon.png` | README 用的安全区裁切图标，由 `tools/gen-icons.py` 生成 |

仓库根只有一份 `README.md`（fork 说明与官方仓库入口）。各子模块自带 README：

- 模块说明：`core/ai/README.md`、`platform/terminal/README.md`、`integrations/mediagen/README.md`（兼容性保留模块）、`web-ui/README.md`（含 `web-ui/CLAUDE.md` 开发指南）。
- 工具说明：`tools/i18n/README.md`、`tools/mark-assets/README.md`、`tools/provider-mock/README.md`、`tools/trace/README.md`。
- 独立脚本：`tools/backup-expectations.py`、`tools/backup-ref-counts.py`、`tools/gen-official-snapshot.ps1`（用法见 [`custom/backup/acceptance.md`](custom/backup/acceptance.md) 与 [`custom/backup/importer.md`](custom/backup/importer.md)）、`tools/gen-icons.py`（图标生成，见 [`custom/checklist/platform.md#c94`](custom/checklist/platform.md#c94)）与 `tools/models-dev/update.ts`（模型目录更新脚本）。
