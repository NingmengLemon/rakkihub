# 文件级 OCR 派生数据

> 状态：已落地架构参考（C87 引入，C108 补 producer 指纹失效，C109 补手改入口，C110 补同内容合并，C228 补历史版本跨包名转换保留）。

## 目标

将图片 OCR 文本挂到 `managed_files` 行上按文件持久化，避免同一上传图片在不同会话或重启后重复 OCR，同时支持用户手改覆盖自动结果。旧消息 `ocr_text` metadata 仅保留为无文件行时的回退路径。

## 数据模型

`file_derivations` 表由 `AutoMigration(33, 34)` 引入（当前仓库 Room 版本以 `AppDatabase.kt` 与 `OfficialDatabaseSchema.ROOM_VERSION` 为准）：

```sql
CREATE TABLE file_derivations (
  id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  file_id INTEGER NOT NULL,
  kind TEXT NOT NULL,
  text TEXT NOT NULL,
  producer TEXT NOT NULL,
  edited INTEGER NOT NULL,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  FOREIGN KEY(file_id) REFERENCES managed_files(id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX index_file_derivations_file_id_kind_producer
  ON file_derivations(file_id, kind, producer);
```

- `kind` 当前固定为 `ocr`。
- `producer` 自动结果为 `ocr:v1:<prompt+model 指纹>`（随 OCR 提示词与模型 ID 变化，见 C108），手改结果为 `ocr:manual` 且 `edited = 1`。
- `text` 存原始 OCR 文本，`<image_file_ocr>` 包装仅在请求组装时添加。

## 解析与读写优先级

- `FileDerivationResolver` 将相对 `file:upload/...` 或本安装绝对 `file://` URL 解析为 `managed_files` 行；无法解析时返回 null 并回退旧 metadata/缓存。
- `OcrTransformer` 读取顺序：
  1. 命中 `file_id` 对应派生结果（手改行 `edited = 1` 优先覆盖当前 producer 的自动结果）；
  2. 派生缺失时，仅在非指纹 producer 或无文件行回退场景读取旧消息 metadata；
  3. 命中带 producer 的内存缓存时复用并写入派生表；
  4. 调用 OCR 模型并写入派生表（仅无 `managed_files` 行的旧附件回写消息 metadata）。
- 手改存在时自动写入被忽略；手改置空仅删除 `ocr:manual` 行，使自动结果重新生效。

## 级联删除、备份恢复与官方兼容导出

- **级联删除**：`file_id` 外键带 `ON DELETE CASCADE`，删除 `managed_files` 行时自动清理关联派生记录。
- **备份恢复**：
  - `UploadNames.rewriteDatabase` 合并同内容 `managed_files` 重复行前，先将落选行的 `edited = 1` 手改行迁移到保留行（`INSERT OR IGNORE`，保留行已有同名手改时不覆盖，见 C110）。
  - `BackupManager.stageDatabase` 调用 `room.fileDerivationDao().clearGenerated()` 清空可再生的自动行（`edited = 0`），保留手改行。
  - 跨包名或跨变体恢复自家当前版本及历史 v34+ 备份时，`OfficialDatabaseConverter.preserveEditedDerivations()` 在转换后按保留的 `managed_files.id` 补回 `edited = 1` 行（C228 扩展至 `KNOWN_OUR_IDENTITIES` 覆盖的全部自家历史版本）。
- **官方兼容导出**：`file_derivations` 已登记于 `OfficialDatabaseSchema.KNOWN_EXTRA_TABLES`，由 `OfficialSchemaTrimmer` 在导出官方兼容库时整表 `DROP`（同时裁剪 `usage_record.outcome` 并还原 `message_node` 索引）。

## 已知限制

- 暂无单独的「清空自动 OCR 派生」入口；更换 OCR 模型或提示词后旧 producer 行留在库中但不再读取。
- 仅对能映射到 `managed_files` 的本安装 `filesDir` 图片生效，目录外或未登记图片走旧回退。
