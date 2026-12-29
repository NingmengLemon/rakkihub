# DiffView 自动换行可行性评估

## 结论

可行，核心改动很小，不需要更换文本渲染原语或引入新依赖；主要风险在超长单行的布局高度与滚动性能。建议作为独立小项处理，并在设备上验证选择、复制与长行表现后再决定是否需要开关。

## 当前实现

`core/ui/src/main/java/me/rerere/ui/richtext/DiffView.kt`：

- 外层 `SelectionContainer`（C168.3）包住 `Column`。
- `Column` 使用 `.horizontalScroll(...)` 与 `.width(IntrinsicSize.Max)`，每行 `Text` 使用 `softWrap = false`，由最宽一行决定整体宽度。
- C83 用 `truncateDiffLine` 将单行截到 2000 字符，避免 `IntrinsicSize.Max` 把宽度推到 Compose Constraints 的 18 位上限（约 262143px）导致崩溃。
- 每行颜色和背景按 `+`、`-`、`@@` 与文件头前缀着色，整行背景由 `Text` 的 `fillMaxWidth().background(...)` 绘制。

## 最小实现方案

1. 让 `DiffView` 只保留 `Column` 的 `fillMaxWidth()`，在换行模式下移除 `horizontalScroll` 与 `width(IntrinsicSize.Max)`。
2. `DiffLine` 的 `Text` 改为 `softWrap = true`；保留每行 `background` 与 `padding`，`fillMaxWidth` 下的背景会覆盖整行折行后的高度。
3. 因为不再计算 IntrinsicSize，宽度上限崩溃的根因消失；但仍应保留 `truncateDiffLine` 作为布局保护，只调整上限或增加显示行数控制。
4. 保留 `SelectionContainer`，不改成 BetterText：选择、拖动与复制仍由 AndroidX 文本选择处理，长按选择跨折行需要设备验证。
5. 如要做开关，可由调用方传入 `wrap: Boolean`，或把 `codeBlockAutoWrap` 的显示设置下沉为参数；`core/ui` 不直接读取 app 的 `Settings`。

## 风险与限制

- **超长单行膨胀**：2000 字符在窄屏上约可折成 40 到 60 个视觉行；当 diff 有很多长行时，`Column` 仍没有虚拟化，测量和绘制成本会显著增加。应保留字符截断，必要时降低上限或限制单行折行后的最大视觉行数；不要直接移除 C83 的保护。
- **极长无空格文本**：base64、压缩 JS 等需要一个实测确认 Compose `softWrap` 会按字符折行而不是撑出边界；至少在设备上覆盖一次。
- **续行对齐**：`+`/`-` 属于文本内容，折行后的续行会从最左侧开始，没有悬挂缩进。若要悬挂缩进，需要把前缀和正文拆列，可能破坏整行背景与统一选择复制，成本明显更高，不建议首版做。
- **复制内容**：Soft wrap 只改变显示布局，选择复制应仍是原始逻辑行；需要用设备确认跨折行选择不会插入额外换行。
- **交互取舍**：移除横向滚动后不再能左右拖动查看长行，全部靠换行阅读；如果仍希望保留紧凑模式，应提供开关而不是只保留一种行为。

## 建议

若后续要做，按一个小项落地：先实现 `wrap: Boolean`（或调用方开关）的纯换行模式，保留截断保护，补充 Compose 布局/选择测试并做设备回归。当前仅完成评估，未修改 DiffView。
