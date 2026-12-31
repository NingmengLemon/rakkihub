# 备份与恢复

官方客户端与本应用的备份采用同一自包含 zip 格式，恢复共用 `BackupManager.stageRestore`。本目录记录备份归档布局、恢复与转换链路以及验收标准。

| 文档 | 内容 |
| --- | --- |
| `README.md` | 归档格式、恢复流程、分流与路径探测、附件替换、原件归档、索引重建、官方兼容导出与已知限制 |
| [`importer.md`](importer.md) | 转换器设计：入口、只读读取层、写入与自定义数据保留、路径重写与 settings 校验 |
| [`acceptance.md`](acceptance.md) | 验收判据、样本类别、设备验收步骤、规范化规则与当前覆盖范围 |

## 归档格式

备份是自包含 zip，不依赖云端：

```text
settings.json                              完整 Settings JSON，额外带 launchCount 与 settingsVersion
rikka_hub.db                               VACUUM INTO 生成的标准 SQLite 快照
upload/ skills/ fonts/ media_creation/     附件（可选）
workspaces/<root>/files/                   本地工作区文件区（可选；支持按工作区多选，见 C158）
```

`settings.json` 与 `rikka_hub.db` 为必选项，缺失任一项都在解压前拒绝（C40）；附件与工作区文件从不单独导出或恢复。`settingsVersion`（当前 6）用于恢复时区分旧配置迁移语义（如 C75 自动重试默认关闭）；`workspaces/` 仅含各工作区 `files/`，不含 PRoot 根文件系统（`<root>/linux`）与临时目录（`<root>/tmp`）。

`webDavConfig.items` 始终通过 `WebDavConfig.BackupItem.normalize` 补回 `DATABASE`。`rikka_hub-wal` 与 `rikka_hub-shm` 当前导出不再产出，恢复侧仅为兼容历史归档保留。

本地 SAF 与 WebDAV 两种出口共用 `data/sync/BackupManager.kt`（S3 备份已于 C9 移除）。备份页的操作协程托管在 `BackupPage` 层（切换 `HorizontalPager` 标签不会取消进行中的备份/恢复），六个入口经 `BackupOperationGate` 互斥并在 SAF 启动异常时释放占用，所有临时文件与 SAF 残留文档清理均在 `NonCancellable + Dispatchers.IO` 中执行（C226）；`WebDavSync.backup()` 通过 `useTemporaryBackupFile` 保证上传失败或取消时删除 `cacheDir` 临时压缩包（C227）。

## 恢复流程

`stageRestore` 在暂存阶段完成校验、转换与迁移，重启时仅做原子替换：

1. **计划与拒绝判定**：遍历 zip 条目校验必选项（缺库抛 `MISSING_DATABASE`，缺设置抛 `MISSING_SETTINGS`）、附件路径合法性（含反斜杠拒绝）与工作区路径白名单（拒绝 `linux/` 等非 `files/` 路径）。所有拒绝在写盘前发生。
2. **解压暂存**：解压到 `PendingRestore.createStagingDirectory()` 生成的 `preparing-*` 目录。`upload/` 下文件流式计算 SHA-256 并按 `<指纹>.<扩展名>` 落盘去重，记录旧名到新名的映射（C40）。
3. **合并 WAL**：`DatabaseBackup.normalize` 将源库可能携带的 `-wal` 合并进主库文件。
4. **版本分流与外来路径探测**：先由 `OfficialRestorePlanner` 仅凭 `user_version` 与 `room_master_table` 指纹判定「迁移链 / 转换 / 拒绝」。判为迁移链后，`OfficialForeignAttachmentPaths` 通过 `OfficialSnapshots.forReading(version, identityHash)` 扫描快照覆盖的文本列（覆盖官方 v31/v32 以及本分支在 `KNOWN_OUR_IDENTITIES` 中登记的自家历史/当前版本，见 C228），只要命中非当前安装前缀的 `file:///data/` 路径即改道转换器。
5. **转换（按需）**：`OfficialDatabaseConverter` 读取源库并写入新建的当前版本库，重写外来附件路径并补回自家 `usage_record.outcome` 与手改 `file_derivations`（见 [`importer.md`](importer.md)）。
6. **Room 迁移校验**：用 `AppDatabaseFactory.create` 打开暂存库，校验 identity 并执行 Room 迁移链。
7. **引用改写与派生清理**：依次执行 `checkpoint`、`UploadNames.rewriteDatabase`（按内容改名结果重写文本列并合并重复 `managed_files` 行，迁移落选行的 `edited = 1` OCR）、`room.fileDerivationDao().clearGenerated()`（清除可再生的自动 OCR 行，保留手改行）、再次 `checkpoint`，关闭库并清除 `-wal`/`-shm`。
8. **处理 `settings.json`**：重写外来安装前缀与附件改名映射，执行 `SettingsJsonMigrator` 与 `BackupSettingsShape` 形状校验，并持久写回。
9. **发布与重启生效**：`PendingRestore.publish(staging)` 将 `preparing-*` 原子改名为 `pending`；下次启动在 Koin、Room、SettingsStore 初始化前由 `PendingRestore.apply` 建 journal 原子替换，失败整体 rollback。

## 分流判定

`OfficialRestorePlanner` 为纯函数（直接由 JVM 单测覆盖），在读取任何业务表前仅看两处元数据：

```text
ourVersion  = OfficialDatabaseSchema.ROOM_VERSION
ourIdentity = OfficialDatabaseSchema.ROOM_IDENTITY_HASH

version > ourVersion               -> Reject（迁移链不支持降级）
version < ourVersion               -> Migrate
version == ourVersion:
    identity == ourIdentity        -> Migrate
    identity 缺失                   -> Reject（来源无法判定）
    其他且存在该版本官方快照         -> Convert
    其他且无该版本官方快照           -> Reject
```

判为 `Migrate` 后的外来路径探测覆盖三类备份：带绝对附件引用的官方备份、改包名或不同变体（debug/release）产出的自家历史或当前版本备份（经 `KNOWN_OUR_IDENTITIES` 识别）、以及尚未以相对形态（C36）重存过的旧会话。新写入或重存后的消息附件引用为相对形态（`file:upload/...`），换安装后直接按当前安装解析。

任何基于 header 的判定都无法发现「同 schema 但字段语义变更」，这类风险依赖 [`../README.md`](../README.md) 中的数据结构约束防范。

## 附件替换与原件归档

- **附件替换**：归档涵盖 `upload/`、`skills/`、`fonts/`、`media_creation/`（`OfficialBackupLayout` 为准，后两类中 `skills/` 与 `media_creation/` 含子目录）。`PendingRestore.buildRemovalEntries` 为 live 中存在但 payload 中缺失的文件生成删除条目，随 journal 一并原子应用与回滚。工作区文件采用叠加语义，不删除 live 中已有文件。
- **原件归档**：`WebDavSync.restoreFromBackupFile` 在 `stageRestore` 成功后，经 `ImportedBackupArchive.store`（临时文件写完原子改名，毫秒时间戳防冲突）将原始 zip 复制到 `noBackupFilesDir/imported-backups/` 留底，永不自动删除。放在 `noBackupFilesDir` 是为了与业务附件隔离并排除出 Android 自动备份（C214 起 Web `/api/files/path/*` 也已收敛为 `upload`/`images`/`media_creation` 白名单目录）。应用内暂未提供原件归档管理入口，需经 adb/root 取出。

## 索引重建

`message_fts*` 不在 Room schema 中，`AppDatabaseFactory.onOpen` 仅建表，索引内容在 `RikkaHubApp.onCreate` 初始化 Koin 后由后台任务重建。`message_fts_state.rebuild_complete` 标记负责兜底（C27）：恢复成功当次触发重建；若中途崩溃或进程被杀，后续启动自检见有会话且索引为空或标记未完成会自动重试。

## 官方兼容导出（`BackupTarget.OFFICIAL`）

官方兼容导出面向官方 3.1.1（Room v32）客户端，产出时执行三层适配：

1. **数据库结构裁剪（`OfficialSchemaTrimmer`）**：删除 `KNOWN_EXTRA_TABLES`（`file_derivations`，C87）、裁剪 `KNOWN_EXTRA_COLUMNS`（`usage_record.outcome`，C80）、将 `message_node` 复合索引还原为官方单列索引（C142），并写回官方 v32 `user_version` 与 identity。遇到未登记的 schema 分叉时抛 `OfficialExportUnsupportedException` 显式失败。
2. **数据库内容适配（`OfficialDatabaseAdapter`）**：将本应用绝对路径与相对路径（`file:upload/...`）改写为官方安装前缀（C30/C36），并将 `conversationentity.config` 中的 `"reasoningLevel":"notset"` 归一化为 `"off"`（C86）。
3. **设置与归档适配（`OfficialSettings.forOfficialExport()` & `BackupManager`）**：不打包 `workspaces/`，移除 `webDavConfig.items` 中的 `WORKSPACES`（C29）并重置 `workspaceIds`（C158），将 `NOTSET` 归一化为 `OFF`（C86），清空 `stdioMcpServers` / `stoppedMcpServerIds` 并剔除助手中的 stdio MCP 引用（C111/C123），过滤 `KimiOptions`（C215）与 `AnySearchOptions`（C211）并重映射 `searchServiceSelected`，同时将设置中的绝对附件/头像路径改写为官方安装前缀。

## 已知限制

- 数据库导入为整库替换语义，不与现有数据合并；工作区文件为叠加语义，勾选恢复且归档仅含部分工作区时，重启弹窗会提示缺文件的本地工作区（C158）。
- 官方兼容导出中 `/data/user/<用户号>/` 形态沿用导出侧用户号，跨 Android profile 恢复会失配。
- 自家备份包含 `WORKSPACES`、相对引用 `file:upload/...` 与更高 Room 版本，不支持降级导入到更早构建。
- 聊天草稿（C31）与待发送队列（C70）不进备份；恢复后若与旧会话 ID 重叠，旧草稿中指向已替换/改名附件的引用可能失效。
- zip 不写空目录条目，无法区分「空附件目录」与「未包含该目录」。
- `upload/` 与 `fonts/` 导出只扫顶层文件，替换时递归清理子目录；`media_creation/` 中的 `.part` 临时下载文件导出跳过，替换时会被清理。
- live 或归档附件名包含反斜杠会触发显式失败（防止 `apply` 阶段反复崩溃）。
- 解压归档不设条目数或总大小上限，超大归档可能先写满磁盘再在 `finally` 清理 staging。
- `upload/` 改名沿用原扩展名，同内容不同扩展名（如 `.jpg` 与 `.jpeg`）会保留两份；`UploadNames.rewriteDatabase` 逐列收集待改写值后再回写，超大 `message_node.messages` 表会占用相应内存。
- `message_fts*` 不参与改名，由恢复后重建覆盖。
