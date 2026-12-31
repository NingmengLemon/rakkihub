# CLAUDE.md

This file provides guidance to AI agents when working in `web-ui/`.

## Project Overview

`web-ui/` 是嵌入式 Web 前端，基于 React Router 7 的单页应用（SPA，`ssr: false`）。执行 `pnpm run build` 后，构建产物由 `copy.ts` 复制到 `../platform/web/src/main/resources/static/`，由 Android 端 `platform/web`（Ktor）提供静态资源和 `/api/*` 服务。

## Technology Stack

精确依赖版本见 `package.json`：

- **React Router 7** + **Vite**（SPA 模式）
- **React 19** + **TypeScript**（严格模式，与 Kotlin 后端模型对齐）
- **Tailwind CSS v4** + **shadcn/ui**（New York 风格，Radix UI）
- **Zustand**（组合 slices）+ **TanStack Query**
- **Streamdown**（`streamdown` + `@streamdown/cjk` + `@streamdown/mermaid` + `rehype-katex` + `rehype-sanitize` + `highlight.js`）
- **ky**（HTTP 客户端）+ 手写 SSE 客户端
- **i18next / react-i18next**（`zh-CN` / `en-US`）
- **pnpm**、**oxlint**、**oxfmt**

## Development Commands

```bash
pnpm run dev            # 开发服务器（HMR + /api 代理到 http://localhost:8080）
pnpm run build          # 生产构建（react-router build && tsx copy.ts）
pnpm run typecheck      # React Router typegen + tsc
pnpm run check:markdown # Markdown / SVG 清洗检查（CI 必跑）
pnpm run lint           # oxlint 检查与自动修复
pnpm run fmt            # oxfmt 格式化
pnpm run fmt:check      # oxfmt 格式检查
```

## Architecture

### Directory Layout

- `app/routes/`：React Router 7 路由入口（`/` 与 `/c/:id` 均复用 `conversations.tsx`）
- `app/components/`：UI 组件（`ui/` shadcn 基础组件、`message/` 消息与 part 分发、`markdown/` 渲染与 SVG/Mermaid 安全过滤、`input/` 聊天输入与选择器、`workbench/` 代码工作台、`extended/` 列表与滚动容器）
- `app/stores/`：Zustand 组合 store（`slices/` 分拆设置、输入草稿、时钟等状态，`hooks/` 负责 SSE 订阅）
- `app/hooks/`：对话列表、当前助手/模型、文件夹、移动端与弹窗等自定义 hooks
- `app/services/`：`api.ts`（`ky` REST 封装 + SSE 订阅）及事件定义
- `app/types/`：与 Kotlin 后端对齐的 TypeScript 类型及类型守卫
- `app/lib/`：URL 转换、显示格式化、剪贴板、Markdown 导出、错误处理等工具函数
- `app/locales/`：`zh-CN` 与 `en-US` 命名空间翻译（`common`、`input`、`markdown`、`message`、`page`）
- `scripts/`：检查脚本（如 `check-markdown-sanitize.ts`）

### Type System（与 Kotlin 后端对齐）

修改 `app/types/` 下任意结构时需同步核对对应 Kotlin 模型：

| TypeScript 类型 | Kotlin 类型 | 后端位置 |
| --- | --- | --- |
| `MessageRole` | `MessageRole` | `core/ai/src/main/java/me/rerere/ai/core/MessageRole.kt` |
| `TokenUsage` | `TokenUsage` | `core/ai/src/main/java/me/rerere/ai/core/Usage.kt` |
| `UIMessagePart` | `UIMessagePart` | `core/ai/src/main/java/me/rerere/ai/ui/Message.kt` |
| `UIMessage` | `UIMessage` | `core/ai/src/main/java/me/rerere/ai/ui/Message.kt` |
| `MessageNode` | `MessageNode` | `app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt` |
| `Conversation` | `Conversation` | `app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt` |
| `ConversationDto` | `ConversationDto` | `app/src/main/java/me/rerere/rikkahub/web/dto/WebDto.kt` |
| `Settings` | `Settings` | `app/src/main/java/me/rerere/rikkahub/data/datastore/Settings.kt` |

#### Message Parts 与分支

- `UIMessagePart` 为联合类型（`text`、`image`、`video`、`audio`、`document`、`reasoning`、`tool` 等），由 `app/components/message/message-part.tsx` 按 `part.type` 分发到 `parts/` 下各组件。其中 `ReasoningPart` 形状为 `{ type: "reasoning", reasoning, createdAt?, finishedAt? }`。
- `MessageNode` 通过 `messages: UIMessage[]` 与 `selectIndex` 支持消息分支切换与重新生成。
- 新增 Part 类型时需同步更新 `app/types/parts.ts`、Kotlin `Message.kt`、类型守卫、`parts/` 组件与 `message-part.tsx`。

### State & Real-Time Communication

- **应用启动**：`root.tsx` 通过 `useSettingsSubscription()` 订阅复用 SSE 通道 `GET /api/events` 的 `"settings"` 事件，推送写入 Zustand `settings` slice。
- **对话同步**：通过 `GET /api/conversations/:id` 拉取初始快照，并订阅 `GET /api/conversations/:id/stream` 接收整树快照与节点增量更新事件；发送消息调用 `POST /api/conversations/:id/messages`。
- **API 代理**：`vite.config.ts` 开发期将 `/api` 代理到 `http://localhost:8080`；真机/模拟器调试需在 App 设置中启动内置 Web Server，并用 `adb forward tcp:8080 tcp:<port>` 转发到本机。

### Markdown Rendering & Sanitization

`app/components/markdown/` 使用 `streamdown` 渲染流式 Markdown：

- 预处理（`preprocess.ts`）：保护代码块后处理 LaTeX 公式、`think` 标签及 `[citation,domain](id)` 引用链接格式。
- 扩展与安全：GFM、KaTeX、highlight.js 代码高亮（与 App 端配色/语言一致）、Mermaid 图表渲染，以及 `rehype-sanitize` + `svg-schema.ts` / `rehype-svg-guard.ts` HTML/SVG 清洗；改动 Markdown/SVG 清洗规则后必须通过 `pnpm run check:markdown`。

### File URL Handling

`app/lib/files.ts` 的 `resolveFileUrl()` 将 `data:` / `http(s):` 原样返回，将 `file://` 与相对附件路径转换为 `/api/files/path/...`。后端 `/api/files/path/*` 仅放行公开附件白名单目录（`upload`、`images`、`media_creation`）并附带 `nosniff` 与沙箱 CSP。

### Internationalization

翻译按 `common`、`input`、`markdown`、`message`、`page` 五个命名空间分别放在 `app/locales/zh-CN/` 与 `app/locales/en-US/`。组件内通过 `useTranslation()` 与 `t("namespace:key")` 读取，新增文案时中英两份同步添加。

## Verification Checklist

改动 `web-ui/` 后至少运行：

```bash
pnpm run typecheck
pnpm run check:markdown
```

若需要把前端变更打进 Android APK，执行 `pnpm run build` 将产物同步到 `platform/web/src/main/resources/static/`。
