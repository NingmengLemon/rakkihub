# 验收

备份导入、转换与官方兼容导出的验收标准与执行方式。判据要求独立性：期望值由外部脚本从原始备份计算，不复用被测读取层。

## 样本类别

六类样本，按需存放在仓库外的设备侧路径；测试通过 `Assume` 在样本缺失时自动跳过，不阻塞 CI：

1. **带附件引用的官方客户端备份**（v32 / v31）：跨安装命中外来路径探测并走转换器，覆盖多分支会话、附件、工具调用、多 provider/assistant 与自定义设置。
2. **同版本不同 identity 构造样本**：验证分流判定（当前 Room 版本高于官方快照，未知 identity 直接拒绝；`OfficialRestorePlannerTest` 另以显式 v32 快照覆盖 `Convert` 分支）。
3. **本 fork 旧构建备份**（含改包名前旧包名与分叉后 v33/v34 历史构建）：验证低版本及自家历史版本跨包名恢复时的路径探测与转换。
4. **同安装自家导出备份**：不跨安装，验证相对引用解析与常规恢复。
5. **高版本库样本**：`user_version > ROOM_VERSION`，必须明确拒绝。
6. **官方兼容出口归档**（见 [`../roadmap.md#req-8`](../roadmap.md#req-8)）：导出 `BackupTarget.OFFICIAL` 并交给官方 3.1.1 客户端恢复验证。

## 核心判据

- **表数据**：每张表按主键升序排列后的行数与规范化内容 SHA-256 一致，转换结果无残留外来安装附件路径。
- **附件**：`upload/` 经按内容改名（C40）去重后，首次启动 live 目录与去重期望集合逐项一致且无多余文件；其他附件目录保持原名。
- **设置**：助手与提供商的数量、ID 集合、当前助手与当前模型与同一份归档的期望值一致。
- **搜索（人工闸门）**：在同一搜索范围（「当前助手」或「全部助手」）下，固定查询集在官方客户端（重建索引后）与本应用恢复后返回一致的会话集合。

## 规范化规则

每个单元格编码为「类型字节 + 4 字节小端长度 + 载荷」：`N`（NULL，空载荷）、`I`（十进制 ASCII）、`R`（IEEE 754 双精度 8 字节大端）、`T`（UTF-8）、`B`（原始字节）。行分隔符 `0x1e`，列顺序取快照定义，行顺序按主键升序。附件绝对路径先归一为 `file://<files>/` 再摘要。规则由 `tools/backup-expectations.py` 与 `OfficialSampleAcceptanceTest` 双侧实现并保持逐字节一致。

## 自动化测试执行

### 1. 生成期望值并推样本到设备

```bash
python tools/backup-expectations.py \
    --schema app/schemas/me.rerere.rikkahub.data.db.AppDatabase/32.json \
    --db <解压出的 rikka_hub.db> \
    --settings <同一份备份的 settings.json> \
    --zip <完整备份 zip> \
    --out <样本目录>/backup-expectations-v32.json

adb -d shell rm -f /data/local/tmp/rikkahub-sample-v32.db \
    /data/local/tmp/rikkahub-sample-v32.zip \
    /data/local/tmp/backup-expectations-v32.json
adb -d push <解压出的 rikka_hub.db> /data/local/tmp/rikkahub-sample-v32.db
adb -d push <完整备份 zip> /data/local/tmp/rikkahub-sample-v32.zip
adb -d push <样本目录>/backup-expectations-v32.json /data/local/tmp/backup-expectations-v32.json
```

v31 样本以 `31.json` 生成 `backup-expectations-v31.json` 并推至 `/data/local/tmp/rikkahub-sample-v31.db`，仅参与 `OfficialSampleAcceptanceTest`。

### 2. 运行 `data.sync` 设备测试包

```bash
adb -d shell am instrument -w \
    -e package me.rerere.rikkahub.data.sync \
    top.lemoneko.rakkihub.debug.test/androidx.test.runner.AndroidJUnitRunner
```

覆盖 10 个 instrumentation 测试类：`BackupManagerTest`、`DatabaseBackupTest`、`OfficialBackupRestoreAcceptanceTest`、`RestoreAppliedOutcomeTest`、`OfficialDatabaseConverterTest`、`OfficialDatabaseReaderTest`、`OfficialDatabaseWriterTest`、`OfficialForeignAttachmentPathsTest`、`OfficialSampleAcceptanceTest`、`OfficialSchemaTrimmerTest`。

## 手工设备验收步骤

以下两项在涉及 Room schema、附件路径格式或官方兼容出口逻辑改动时按需在测试机上人工复验：

### 官方兼容出口

1. 应用内以「官方兼容」（`BackupTarget.OFFICIAL`）导出归档。
2. 在官方客户端（`me.rerere.rikkahub`）中从文件导入并重启，确认历史图片正常显示（搜索对比前需先确保官方侧重建全文索引）。
3. 停掉官方客户端，拉取数据库及可能存在的 `-wal`/`-shm`，用 `tools/backup-ref-counts.py` 核对会话数、节点数与附件引用全部为官方绝对路径，并核对 `upload/` 文件数：

   ```bash
   PKG=me.rerere.rikkahub
   mkdir -p build
   rm -f build/rikka_hub.pulled build/rikka_hub.pulled-wal build/rikka_hub.pulled-shm
   adb -d shell am force-stop $PKG
   adb -d shell "su -c 'rm -f /data/local/tmp/rikka_hub* && cp /data/user/0/$PKG/databases/rikka_hub* /data/local/tmp/ && chmod 644 /data/local/tmp/rikka_hub*'"
   adb -d pull /data/local/tmp/rikka_hub build/rikka_hub.pulled
   for suffix in -wal -shm; do
       adb -d pull /data/local/tmp/rikka_hub$suffix build/rikka_hub.pulled$suffix 2>/dev/null || true
   done
   python tools/backup-ref-counts.py --db build/rikka_hub.pulled
   adb -d shell "su -c 'test -d /data/user/0/$PKG/files/upload && ls /data/user/0/$PKG/files/upload | wc -l'"
   ```

### 换包名恢复

1. 从当前安装导出自家归档。
2. 临时将 `app/build.gradle.kts` 中 debug 变体的 `applicationIdSuffix` 改为 `.crosscheck`，构建并安装。
3. 在 `.crosscheck` 安装中导入该归档并重启，确认日志出现 `Rebuilt search indexes after restore` 且会话中的相对引用与改写后的旧绝对引用图片均正常显示。
4. 按上节命令将 `PKG` 改为 `top.lemoneko.rakkihub.crosscheck` 抽查计数，验完恢复 `applicationIdSuffix` 并卸载 `.crosscheck`。

## 当前覆盖矩阵

| 类别 | 自动化覆盖 | 已知缺口 / 人工闸门 |
| --- | --- | --- |
| 官方 v32 / v31 样本读取与转换 | `OfficialSampleAcceptanceTest`、`OfficialBackupRestoreAcceptanceTest`、`RestoreAppliedOutcomeTest` | v31 仅验表数据，未在设备上逐个比对整包附件；v16 不支持 |
| 恢复分流与高版本拒绝 | `OfficialRestorePlannerTest`（JVM）、`BackupManagerTest`（androidTest） | 无 |
| 自家历史版本 v33/v34/v35 识别与校验 | `OfficialDatabaseSchemaTest`、`OfficialSnapshotsReadingTest`（JVM，C228） | 缺少真实 v33/v34 跨包名设备端样本 |
| 缺条目拒绝与按内容改名去重 | `ImportedUploadFilesTest`（JVM）、`BackupManagerTest`（androidTest） | 无 |
| 官方兼容导出裁剪与设置过滤 | `OfficialSchemaTrimmerTest`（C80/C87/C142）、`OfficialSettingsCompatibilityTest`（C29/C86/C111/C123/C158/C211/C215）、`BackupManagerTest` | 新增过滤项（如 C211/C215）后官方 3.1.1 客户端实机手工导入需按需复验 |
| 同安装与换包名自家恢复 | `BackupManagerTest`、`OfficialForeignAttachmentPathsTest` | 「仅含本安装绝对引用而不走转换器」的端到端用例尚缺；搜索对比为人工闸门 |
