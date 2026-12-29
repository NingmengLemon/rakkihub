# DiffView 行号与自动换行

2026-12-29 评估并落地为 C206。第一阶段做成 VS Code inline 风格的 diff：旧、新两列行号，`+`/`-` 标记列和代码列，保留换行与横向滚动两种模式。语法高亮、词级差异和左右并排这一阶段不做。

## 解析

`UnifiedDiff.kt` 把 unified diff 解析成 `DiffEntry`：

- `DiffEntry.Line` 带旧行号、新行号、类型（上下文、新增、删除）和代码正文，正文在解析时应用 C83 的 2000 字符截断
- 解析 `@@ -oldStart,oldCount +newStart,newCount @@`，按 hunk 计数推进旧、新行号：上下文两边都推进，删除只推进旧行号，新增只推进新行号
- 多个 hunk 之间生成 `HunkGap`；`\ No newline at end of file` 生成不参与行号的 `Note`
- 不是带 hunk 头的 unified diff 时退回逐行文本，不伪造行号

工具执行后的 `DiffMetadata.diff` 是全文件 diff，行号就是文件真实行号。等待审批时 `old_text`/`new_text` 只有修改片段，`generateUnifiedDiff` 生成的行号是片段内相对行号，因此工作区调用方只在 `context.tool.isExecuted` 时传入 `showLineNumbers = true`；审批预览保留标记列但隐藏行号。

## 布局

- 每行是 `旧行号列 + 新行号列 + 标记列 + 代码列`；列宽由当前等宽样式下 `0` 和 `+` 的实际宽度算出，行号按最大位数右对齐
- 上下文行显示旧、新行号；删除行只显示旧行号，新增行只显示新行号；增加/删除行使用浅红、浅绿整行背景，标记使用对应强调色，代码正文使用 `onSurface`
- 行号、`+`/`-` 标记、hunk 分隔线、无换行提示和截断尾注都不进入文本选择；标记和行号用 Canvas 绘制，尾注放在 `SelectionContainer` 外面
- 每行只有代码正文是一个可选 `Text`，外层保留 `SelectionContainer`（C168.3）。这样跨行选择复制只包含代码正文，不包含旧/新行号、`+`/`-`、`@@` 或截断提示
- 换行模式：去掉横向滚动，代码列占据剩余宽度并按可用宽度折行，行号列固定在左侧
- 横向滚动模式：行号列固定在左侧，代码列共享一个 `ScrollState` 横向滚动；每行代码按最长可见行测量并设置同样的内容宽度，避免不同行滚动范围不一致
- `showLineNumbers = false` 时隐藏旧、新行号列，保留标记列和代码列

## 验证与限制

- `UnifiedDiffTest` 覆盖行号推进、多 hunk 分隔与重置、无换行提示、截断和非 hunk 输入回退；`DiffViewTest` 覆盖 C83 截断；`DiffViewWrapTest` 在开发机 debug 包上覆盖换行、关闭换行单行显示，以及行号与标记不出现在可选文本节点里
- 没有在设备上自动化长按选区复制，也没有测 2000 字符长行在换行模式下的高度和滚动性能；`Column` 仍未虚拟化，长 diff 加大量超长行仍可能产生很高内容
- 未做：语法高亮、配对增删行的词级差异、左右并排、折叠未修改行、复制原始 diff 按钮；这些后续再单独评估
