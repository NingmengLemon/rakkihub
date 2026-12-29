# DiffView 自动换行

2026-12-29 评估并落地为 C206。自动换行由显示设置里的开关控制，默认关闭；关闭时保持原有横向滚动，开启时按可用宽度换行，并把 `+`/`-`/空格前缀留在固定宽度的悬挂缩进列。

## 布局与交互

- 关闭换行：`Column` 保留 `horizontalScroll` 与 `width(IntrinsicSize.Max)`，每行 `softWrap = false`。
- 开启换行：`Column` 改为 `fillMaxWidth()`，去掉横向滚动；每行 `Text` 使用 `softWrap = true`，行高随折行增长，背景继续由 `.fillMaxWidth().background(...)` 覆盖整行。
- 符号列：`+`、`-` 和上下文行开头的空格属于 diff 正文前缀，用 `TextIndent(firstLine = 0, restLine = prefixWidth)` 让续行从正文列开始。`prefixWidth` 由 `TextMeasurer` 按当前等宽字体样式量取 `+` 的宽度，不写死字符宽度，也随字体缩放变化。
- 文件头 `+++`/`---`、hunk 头 `@@`、`\ No newline at end of file` 和空行不做悬挂缩进，折行后回到行首。
- C83 的每行 2000 字符截断继续保留：横向滚动模式仍需要它避免 `IntrinsicSize.Max` 超过 Compose Constraints 的宽度上限，换行模式也需要它限制 2000 字符折成大量视觉行。

## 复制与选择

每行仍是一个包含原始 diff 行文本的单个 `Text`，外层 `SelectionContainer`（C168.3）不变。没有把前缀和正文拆成两个 `Text`：`SelectionContainer` 会把相邻选择节点拼成带换行的文本，拆分后复制会变成 `+\n代码`，不再是一份可用的 diff。悬挂缩进只改变排版，不改文本内容，因此复制结果仍是原始逻辑行。

## 开关与持久化

- `DisplaySetting.diffAutoWrap` 默认 `false`，没有新增 DataStore key；旧设置解码为关闭。
- `SettingPreferencesUIPage` 在代码块自动换行下方增加「差异视图自动换行」开关，四份 locale 增加标题与说明。
- `WorkspaceToolUIs` 在编辑文件工具摘要与预览中读取 `LocalSettings.current.displaySetting.diffAutoWrap`，传给 `DiffView(autoWrap = ...)`。

## 验证与限制

- `DiffViewTest` 覆盖前缀分类，`DisplaySettingTest` 覆盖默认值与往返，`DiffViewWrapTest` 在开发机 debug 包上验证开启换行后长行折成多行且续行起点大于 0、关闭换行后仍为单行。
- 还没有设备自动化验证长按选区的复制结果，也没有测量 2000 字符长行在换行模式下的高度和滚动性能；`Column` 仍未虚拟化，长 diff 加大量超长行可能产生很高的内容。后续若出现卡顿，优先降低换行模式的行宽/字符上限或增加视觉行数限制，不要移除截断保护。
- 换行模式不再提供左右拖动查看长行，需要横向滚动时关闭开关；折行后的续行只有悬挂缩进，没有额外的符号列背景或行号。
