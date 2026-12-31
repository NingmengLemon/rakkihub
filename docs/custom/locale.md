# 文案与 locale

共维护 4 份应用资源目录：`values`（英）、`values-zh`（简中）、`values-zh-rTW`（繁中）、`values-ja`（日）。`app/build.gradle.kts` 的 `localeFilters` 额外保留依赖库的 `zh-rCN` 资源（供简体中文系统上的 Material3/Compose TalkBack 标签），应用自身没有 `values-zh-rCN`。新增语言时需同步更新资源目录、`localeFilters` 与 `tools/i18n/config.yml` 的 `languages`。

没有对应目录的语言回退到英文；繁中设备命中 `values-zh-rTW`。

## 增删文案

增删文案时四份资源同步维护。使用 `tools/i18n` CLI（`uv run --project tools/i18n i18n <command>`，详见 `tools/i18n/README.md`）；翻译 API 凭据写在 gitignored 的 `tools/i18n/.env` 中，未配置时手翻。

除 `app` 外，`integrations/search`、`integrations/oauth` 与 `core/ui` 三个模块也各自维护同样的四份 `strings.xml`，改动时需一并同步。

移植上游改动引入新文案后，先对照 `values/strings.xml` 的 key 集合清理其余三份中多余的旧 key，再补齐缺失译文。

## 品牌改写

移植上游文案时需将面向用户的官方品牌统一改为 `RakkiHub`（例如 `app_name`、`setting_page_web_server_desc` 与 `oauth_callback_*_hint`）。

自检判据：排除有意指代官方 RikkaHub 的 5 条备份文案 key 后，四份资源中不应残留其他 `RikkaHub`：

```powershell
rg -n 'RikkaHub' app/src/main/res integrations/oauth/src/main/res -g '**/values*/strings.xml' |
  Select-String -NotMatch 'name="(backup_page_group_official|backup_page_import_from_official|backup_page_import_official_desc|backup_page_export_official|backup_page_export_official_desc)"'
```

放行的五条分别对应官方备份分组标题、两条导入引导与两条导出说明。`web-ui` 的 `search-picker.tsx` 中 `rikkahub: "RikkaHub"` 指代官方搜索接口名，同样保留。

## 标点与句式

- 中文（简中与繁中）句末不加「。」；问句、感叹句保留「？」「！」，句内句号照常用。唯一例外是字体样例 `setting_display_page_font_size_preview`，保留原文标点。
- 省略号统一用「…」，不用 `...`。
- 中文之间用全角逗号、分号、冒号；URL、代码标识符与英文括注里的标点保持原样。
- 日文句末保留「。」，并列用「、」；变量说明保留半角冒号加空格（如「変数: 」）。

## 已知欠账

本节只列未结清项；历史结清批次见 [`history/milestones.md`](history/milestones.md)。

- 零散上游硬编码英文标签（如 `HighlightCodeBlock` 的 `Code`、`ConversationExport` 的 `Logo`/`Image`）及调试页英文标签暂不纳入常规本地化范围。
- 工具卡片中部分中文标签冒号仍为半角 `:` 加空格（如「读取: %s」），后续修改对应页面时顺手统一。
- `McpOAuthCoordinator` 的异常诊断信息为硬编码中文技术文案，尚未接入资源本地化。
