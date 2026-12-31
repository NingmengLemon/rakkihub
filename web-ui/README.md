# RakkiHub Web UI

`web-ui/` 是嵌入式 Web 前端（React Router 7 SPA），通过 `pnpm run build` 构建并由 `copy.ts` 复制到 `../platform/web/src/main/resources/static/`，由 App 内的 Ktor 服务器提供静态文件与 `/api/*` 服务。

## 常用命令

```bash
pnpm install
pnpm run dev            # 本地开发（API 代理到 http://localhost:8080）
pnpm run typecheck      # 路由类型生成 + TypeScript 类型检查
pnpm run check:markdown # Markdown/SVG 清洗回归检查
pnpm run build          # 生产构建并同步到 platform/web 静态资源目录
```

架构、前后端类型映射与开发规范见 [CLAUDE.md](CLAUDE.md)。
