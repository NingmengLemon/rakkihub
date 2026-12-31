# 导入转换器

转换器（`OfficialDatabaseConverter`）将外部或跨安装备份中的 SQLite 数据库读取出来，写入一份新建的当前版本空库，并在写入文本列时将外来 `file://` 附件路径重写为当前安装前缀。

## 两条入口

1. **`OfficialRestorePlanner` 判为 `Convert`**：备份库与当前应用 Room 版本相同、identity 不同且存在该版本的官方快照。当前仓库 Room 版本高于官方 v32 快照，同版本未知 identity 会被直接拒绝；若未来双方版本号再次重合且登记了对应官方快照，此入口负责转换。
2. **判为 `Migrate` 后命中外来附件路径（C25 / C228）**：`OfficialForeignAttachmentPaths` 扫描快照覆盖的文本列，发现非当前安装前缀的 `file:///data/` 路径时改道转换器。命中对象包括：
   - 带绝对附件引用的官方备份（v31/v32）；
   - 本分支旧构建（含改包名前及分叉后的历史版本 v33/v34）或另一变体（debug/release）产出的带绝对路径备份。

## 接入流程

转换器始终操作 staging 下的临时文件，不触碰正在运行的数据库：

1. 备份解压至 `preparing-*` 并经 `DatabaseBackup.normalize` 合并 `-wal`。
2. `OfficialDatabaseReader.open(source)` 校验版本、指纹与表列结构并只读打开源库。
3. 在 staging 下通过 `AppDatabaseFactory.create` 创建全新的当前版本空库。
4. `OfficialDatabaseWriter` 在单个事务内按外键顺序写入官方快照覆盖的 14 张表，同时重写文本列中的外来安装路径。
5. `OfficialDatabaseConverter` 从源库按 ID 补回自家扩展数据：
   - `preserveUsageOutcome()`：若源库 `usage_record` 含 `outcome` 列（v33+），按 `id` 回填；官方 v32 源库跳过。
   - `preserveEditedDerivations()`：若源库含 `file_derivations` 表（v34+），按保留的 `managed_files.id` 回填 `edited = 1` 的手改 OCR 行；自动生成行丢弃并在使用侧再生。
6. 执行 `checkpoint`、关闭 Room 并清理 `-wal`/`-shm`，替换暂存库后继续 `stageRestore` 的附件改名（`UploadNames.rewriteDatabase`）与 `settings.json` 处理。

## 只读读取层（`OfficialDatabaseReader`）

- 以 `SQLiteDatabase.OPEN_READONLY` 打开，不依赖本仓库 `@Entity`。
- **快照选择（`OfficialSnapshots.forReading(version, identityHash)`）**：
  - 已知官方版本（`v31`/`v32`）直接取对应冻结快照；
  - 分叉后的自家版本（`OfficialDatabaseSchema.VERSION + 1 .. ROOM_VERSION`）仅在 `room_master_table` 的 `identityHash` 匹配 `OfficialDatabaseSchema.KNOWN_OUR_IDENTITIES[version]` 时复用官方 v32 基线快照，避免把未知结构的外部同版本库误当自家库读取。
- **结构校验（`OfficialSchemaVerifier`）**：校验所有快照表与列存在、读取值类型符合 affinity；缺表/缺列/类型冲突直接失败。`KNOWN_EXTRA_COLUMNS`（如 `usage_record.outcome`）按已知扩展列静默跳过，其余快照外未知列忽略并记录警告日志；`message_fts*` 等派生表不参与读取。
- **流式行迭代**：`rows()` / `forEachRow()` 逐行产出不持有 cursor 的自包含 `OfficialRow`。

## 写入与路径重写（`OfficialDatabaseWriter`）

- 写入表顺序由 `OfficialTableOrder` 按外键依赖拓扑排序，父表先插，循环外键报错。
- 写入前 `requireTargetCoversSnapshot` 核对目标库包含快照的全部表与列，不静默丢列。
- 自增表（`GenMediaEntity`、`managed_files`、`usage_record`）显式写回 `id`；JSON 列（`UIMessage`、`config`、`toolApprovals` 等）原样搬运，不解析再序列化。
- **附件路径重写（`OfficialUrlRewriter`）**：文本列中的 `file:///data/(?:user/\d+|data)/[^/]+/files/` 前缀统一替换为当前安装的 `filesDir` URI 前缀。新写或重存后的相对路径（`file:upload/...`，C36）按当前安装解析，不受此步骤影响。

## 按内容改名与 `settings.json`

- **按内容改名**：转换器只负责结构迁移与安装前缀重写。解压阶段 `ImportedUploadFiles` 计算出 `upload/` 旧名到内容指纹新名的映射后，`stageRestore` 在库达到当前版本后统一运行 `UploadNames.rewriteDatabase`（含 `managed_files` 去重与手改 OCR 合并）及 `settings.json` 重写。
- **`settings.json` 校验与迁移**：依次执行安装前缀重写、附件改名映射、`SettingsJsonMigrator.migrate`、`BackupSettingsShape` 形状校验与 `Settings` 反序列化。`BackupSettingsShape` 在解码前检验关键顶层字段与元素类型，防止空对象或非设置文件静默覆写配置。`launchCount` 与 `settingsVersion` 作为顶层元数据由 `PendingRestore.apply` 一并落盘。

## 维护时机

- **官方升级 schema**：使用 `tools/gen-official-snapshot.ps1` 生成新快照并在 `OfficialSnapshots` 注册。
- **本分支升级 Room 版本**：编写迁移，更新 `OfficialDatabaseSchema` 中的 `ROOM_VERSION`、`ROOM_IDENTITY_HASH`、`KNOWN_OUR_IDENTITIES`（保留历史版本指纹）以及 `KNOWN_EXTRA_COLUMNS` / `KNOWN_EXTRA_TABLES`；若新增自家持久化内容需在跨安装转换时保留，在 `OfficialDatabaseConverter` 中补齐回填逻辑；同步更新 `OfficialSchemaTrimmer` 与 `OfficialDatabaseSchemaTest` 并重跑验收。
- **更改已有列或设置字段语义**：须先建立写入侧逐列映射表与完整性测试，不可在无映射表时直接复用旧列表达新含义。
