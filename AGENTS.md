# Repository Guidelines

## Project Overview

RakkiHub is a native Android LLM chat client (forked from RikkaHub) that supports switching between different AI
providers for conversations.
Built with Jetpack Compose, Kotlin, and follows Material 3 Expressive (MD3 Expressive) design language.

## Design Language

The UI follows Material 3 Expressive. New and reworked screens should match it rather than the older baseline
Material 3 look (cards with dividers, plain forms).

- The app theme is `MaterialExpressiveTheme` (app/src/main/java/me/rerere/rikkahub/ui/theme/Theme.kt); prefer the
  expressive variants of components, shapes (`MaterialShapes`), emphasized typography (e.g. `titleSmallEmphasized`)
  and motion from `androidx.compose.material3` over hand-rolled equivalents.
- Settings-style and form pages use segmented groups via `CardGroup` (
  app/src/main/java/me/rerere/rikkahub/ui/components/ui/CardGroup.kt) instead of a card with dividers.
- Favor larger corner radii, filled/tonal containers, and whole-row click targets.

## Build, Test, and Development Commands

```bash
./gradlew assembleGithubDebug    # 构建 GitHub 渠道的 Debug APK
./gradlew assembleGithubRelease  # 构建 GitHub Release / 每日构建用的 APK
./gradlew test                   # 运行所有模块的 JVM 单元测试
./gradlew lint                   # 运行 Android Lint
./gradlew spotlessApply          # 用 ktlint 格式化相对 origin/main 改动过的 Kotlin 文件
./gradlew spotlessCheck          # 只检查格式不改文件
```

App 有一个 `distribution` 维度的 product flavor：`github`（默认）与 `play`，共用同一个 applicationId；本分支日常只构建 `github` 渠道。`BuildConfig.IS_PLAY_STORE` 用于通知设置区分 GitHub/Play 的电池优化跳转。

## Module Structure

- **app**: Main application module with UI, ViewModels, and core logic
- **app/baselineprofile**: Baseline Profile generator module for startup/runtime optimization
- **core/ai**: AI SDK abstraction layer for different providers (OpenAI, Google, Anthropic) and `AgentLoop`
- **core/common**: Common utilities and extensions
- **core/document**: Document parsing module for handling PDF, DOCX, PPTX, and EPUB files
- **core/material3**: Material color utility extensions used by the app UI
- **core/ui**: Reusable Compose UI components that do not depend on app logic
- **integrations/mediagen**: Media generation data models kept for persisted-settings compatibility (UI/runtime entry points removed, see C1)
- **integrations/oauth**: Loopback OAuth 2.0 client, foreground callback service, and Custom Tabs launcher (used by MCP and provider OAuth)
- **integrations/search**: Search functionality SDK for multiple providers (Exa, Tavily, Zhipu, Bing, Brave, SearXNG, Kimi, AnySearch, and others)
- **integrations/speech**: Serialized `TTSProviderSetting` and `ASRProviderSetting` data classes kept for persisted-settings compatibility (runtime removed, see C5)
- **platform/web**: Embedded web server module that provides Ktor server startup function and hosts static frontend build files (built from `web-ui/`)
- **platform/workspace**: Sandboxed per-workspace file system and shell execution environment exposed to the AI as tools
- **platform/terminal**: Terminal emulator core taken from termux-app's `terminal-emulator` (package `com.termux.terminal`, kept binary compatible with `terminal-view`). `TerminalSession` runs over `TerminalTransport` (`LocalPtyTransport` for local PRoot, `SshTerminalTransport` for SSH); origin and local changes live in `platform/terminal/README.md`
- **tools/provider-mock**: JVM-only tool module providing a mock HTTP server for the four streaming protocols; used by provider tests and local integration, not part of the app build or release artifacts

## Concepts

- **Assistant**: An assistant configuration with system prompts, model parameters, and conversation isolation. Each
  assistant maintains its own settings including temperature, context size, custom headers, tools, memory options, regex
  transformations. Assistants provide isolated chat environments with specific
  behaviors and capabilities. (app/src/main/java/me/rerere/rikkahub/data/model/Assistant.kt)

- **Conversation**: A persistent conversation thread between the user and an assistant. Each conversation maintains a
  list of MessageNodes in a tree structure to support message branching, along with metadata like title, creation time,
  update time, pin status, chat suggestions, and an optional conversation-level system prompt.
  Once a conversation is persisted it also holds a `ConversationConfig` snapshot (chat model, reasoning level, search,
  MCP servers, workspace, skills) taken from the assistant; from then on chat-page changes to those settings stay on
  the conversation, and code should read them through `Settings.getAssistantOf(conversation)` /
  `Settings.getChatModelOf(conversation)` instead of the assistant directly. Once loaded, the in-memory
  `ConversationSession` is the single source of truth: change a conversation through `ChatService` (which applies
  `session.update { latest -> ... }` and then `flush()`), never by saving a whole `Conversation` snapshot or one read
  back from the database; deleting also goes through `ChatService` so a running generation cannot re-insert it. (
  app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt,
  app/src/main/java/me/rerere/rikkahub/data/model/ConversationConfig.kt,
  app/src/main/java/me/rerere/rikkahub/service/ConversationSession.kt)

- **UIMessage**: A platform-agnostic message abstraction that encapsulates chat messages with different types of content
  parts (text, images, documents, reasoning, tool calls/results, etc.). Each message has a role (USER, ASSISTANT,
  SYSTEM, TOOL), creation timestamp, model ID, token usage information, and optional annotations. UIMessages support
  streaming updates through chunk merging. (core/ai/src/main/java/me/rerere/ai/ui/Message.kt)

- **MessageNode**: A container holding one or more UIMessages to implement message branching functionality. Each node
  maintains a list of alternative messages and tracks which message is currently selected (selectIndex). This enables
  users to regenerate responses and switch between different conversation branches, creating a tree-like conversation
  structure. (app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt)

- **Message Transformer**: A pipeline mechanism for transforming messages before sending to AI providers (
  InputMessageTransformer) or after receiving responses (OutputMessageTransformer). Transformers can modify message
  content, add metadata, apply templates, handle special tags, convert formats, and perform OCR. Common transformers
  include:
  - TemplateTransformer: Apply Pebble templates to user messages with variables like time/date
  - ThinkTagTransformer: Extract `<think>` tags and convert to reasoning parts
  - RegexOutputTransformer: Apply regex replacements to assistant responses
  - DocumentAsPromptTransformer: Convert document attachments to text prompts
  - Base64ImageToLocalFileTransformer: Convert base64 images to local file references
  - OcrTransformer: Perform OCR on images to extract text

  Output transformers support `visualTransform()` for UI display during streaming and `onGenerationFinish()` for final
  processing after generation completes.
  (app/src/main/java/me/rerere/rikkahub/data/ai/transformers/Transformer.kt)

## Internationalization

- String resources are usually located in `app/src/main/res/values*/strings.xml`; feature modules such as `search`
  may also maintain their own `values*/strings.xml`
- Use `stringResource(R.string.key_name)` in Compose
- Page-specific strings should use page prefix (e.g., `setting_page_`)
- If the user does not explicitly request localization, prioritize implementing functionality without considering
  localization. (e.g `Text("Hello world")`)
- Add, translate or clean up strings with the `tools/i18n` CLI (Python, run with `uv run --project tools/i18n i18n <command>`); see the `i18n-localization` skill.

## Custom branch

This repository carries personal customizations on top of upstream `rikkahub/rikkahub`.

- Work on `main`. `ref` only tracks upstream and must stay fast-forwardable; never commit to it.
- Read `docs/custom/README.md` before adding or removing a feature (branch model, porting procedure, data compatibility rules, and doc map).
  - `docs/custom/checklist.md` is the customization register index; per-item details live under `docs/custom/checklist/`.
  - `docs/custom/roadmap.md` tracks the independent-update strategy, module porting policy, and open backlog.
  - `docs/custom/backup/` documents the backup import/export architecture and acceptance criteria.
  - `docs/custom/build.md` and `docs/custom/locale.md` document local build/test rules and string-resource conventions.
- Commit messages follow Conventional Commits. Every customization gets an index row in `docs/custom/checklist.md` and a detail section in the matching file under `docs/custom/checklist/`.
- Room schema and `Settings` changes are allowed, subject to backwards compatibility with our own past builds: ship a Room migration, give new serialized fields defaults, keep existing field/DataStore key semantics intact, update `OfficialDatabaseSchema` / `OfficialSchemaTrimmer` / `OfficialSettings` when official export compatibility is affected, and re-run backup acceptance checks. See `docs/custom/README.md` and `docs/custom/backup/README.md` for details.
- The branch is on independent updates: upstream is read, not merged. Inside `app/`, edit freely and remove unused code outright; inside `core/ai/`, keep changes focused and preserve the C3/C96 removals in `Request.kt` when porting upstream changes (see `docs/custom/checklist/` for full `core/ai/` history).
- Before pushing a batch of customizations, run an independent review: dispatch a fresh-context `subagent` (not `subagent_fork`) and have it load the `code-review` skill, reviewing `origin/main..main` (or `ref..main` for a full audit). Fix what it finds and re-run until it passes; only then `git push origin main`.
