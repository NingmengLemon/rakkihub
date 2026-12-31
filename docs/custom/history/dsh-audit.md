# DSH 对照审计（已归档）

> 状态：历史归档记录（基线 `dsh-v0.2.1-rc.5` / `b830ec950f`）。表内各项已全部落地、撤销或明确不做，不再作为待办跟踪；现行步骤与失败恢复机制见 [`../design/step-commits.md`](../design/step-commits.md)。

## 对照检查记录

| 优先级 | 领域 | 处置结论 | 对应定制 |
| --- | --- | --- | --- |
| P1 | 截断的 SSE 被当成正常完成 | 五个流式 decoder 未见终止事件时抛 `IOException`，provider `onClosed` 转异常关闭，`onFailure` 空体不再静默完成 | C59 |
| P1 | 停止时的 pending 工具结算不保证执行 | `stopGeneration` 将 join 与 `finishInterruptedPendingTools` 包入 `NonCancellable`，并经 `withSession` 释放未加载会话 | C59、C219 |
| P1 | 分支切换绕过审批门禁 | `selectMessageNode` 在审批待决或 `pendingApprovalTurn` 非空时抛 `ConflictException` | C60 |
| P1 | 审批恢复重新解析配置 | `ConversationSession.pendingApprovalTurn` 冻结本轮 `ChatTurnContext`，配置变化从下一轮生效 | C60 |
| P1 | 缺少流内 idle watchdog | `AgentLoop.stream` 增加 chunk 间空闲超时，Claude ping 作为 `Heartbeat` 重置计时，设置页可开关 | C62 |
| P1 | error-driven overflow 恢复 | 曾实现缩窗重试后撤销；超限按 `CONTEXT_WINDOW_EXCEEDED` 出错误卡片 | C63（已撤销） |
| P2 | 工具恢复语义失真与超时 | 按 `startedAt` 区分 `not_started` / `outcome_unknown`，错误仅传摘要给模型；支持工具声明超时与设置项 | C65、C78、C216 |
| P2 | `withoutUnresumableToolCalls` 删除整条消息 | 改为逐 part 替换不可恢复工具，保留文本与推理 | C65 |
| P2 | 进程死亡丢失半截回复、队列与错误卡片 | `isGenerating` 随消息落库并恢复为 `INTERRUPTED`，队列与错误卡片持久化至 `noBackupFilesDir`；保存失败上报 UI | C67、C70、C71、C131 |
| P2 | 消息队列暂停后静默滞留 | 显式发送自动 resume，失败未落库时回插队首并持久化去重 | C66、C70 |
| P2 | 上下文压力与压缩管理 | 保留起点按 user 轮次对齐、保守摘要预算与部分摘要回退，80% 水位显示手动压缩建议条；不做自动压缩与发送前裁剪 | C72、C74、C73（已撤销） |
| P2 | 压缩 scratch 孤儿对生命周期 | 加载时清理崩溃对，请求派生/导出/Web 快照/搜索统一过滤 | C68 |

## 结项说明

- 失败 attempt 隔离、step 级提交与重试模型已先后由 C58、C75/C76、C80（用量 outcome 区分）、C97/C98、C107、C122、C196 与 C216–C220 完结；C77 永久取消。
- 工具并发上限与单轮循环上限设置已转入 [`../roadmap.md`](../roadmap.md) 的后续待办。
