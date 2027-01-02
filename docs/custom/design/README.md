# 设计文档索引

本目录按文档生命周期分为「进行中 / 暂缓提案」与「已落地架构参考」两类。逐项变更明细与测试记录仍以 [`../checklist.md`](../checklist.md) 为准。

## 进行中 / 暂缓提案

| 文档 | 状态 | 概要 |
| --- | --- | --- |
| [`context-injection.md`](context-injection.md) | 草案（未实施） | 请求级动态上下文注入编译器，保持前缀缓存与消息树纯净 |
| [`thinking-signature-replay.md`](thinking-signature-replay.md) | 草案（低优先级，C217 已先落 Claude 侧跳过） | 跨协议切模型时的思考块签名重放门禁与清理方案 |
| [`multi-workspace.md`](multi-workspace.md) | 评估（暂缓） | 上游多工作区绑定、后台 shell 与共享存储挂载的依赖与裁剪评估 |

## 已落地架构参考

| 文档 | 关联定制 | 概要 |
| --- | --- | --- |
| [`step-commits.md`](step-commits.md) | C58、C75–C76、C97–C98、C107、C122、C196、C216–C220 | Step 级提交、请求/摘要投影、工具中断结算、重试与并发边界 |
| [`c87-file-derivations.md`](c87-file-derivations.md) | C87、C108–C110、C228 | 文件级 OCR 派生表、读取优先级、手改覆盖与备份恢复语义 |
| [`stdio-mcp.md`](stdio-mcp.md) | C111、C123、C126、C222–C223、C229–C230 | 专用工作区 PRoot stdio MCP 进程模型、连接管理与工作区/启动生命周期保护 |
| [`mcp-tool-retry.md`](mcp-tool-retry.md) | C120 | MCP 工具级 `retryable` / `reentrant` 失败重试语义 |
| [`diff-wrap.md`](diff-wrap.md) | C206 | Unified Diff 行号、自动换行与文本选择设计 |
| [`gradle-layout.md`](gradle-layout.md) | C138、C143、C221 | Gradle 多模块物理目录分层与 `projectDir` 映射约定 |
