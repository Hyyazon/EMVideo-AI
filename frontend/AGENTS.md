# EMVideo-AI 前端指引

- 页面通过 `src/api/{auth,media,analysis}.ts` 调用后端，复用 `src/api/http.ts` 的 Axios 客户端、`requestData`、`requestVoid` 和 `ApiError`。类型集中在 `src/types/`。媒体分页使用 `pageNum`，分析任务分页使用 `page`。提交分析任务的 `mediaId` 是请求参数，任务进度通过详情接口 `GET /api/analysis/tasks/{taskId}` 读取。
- 会话逻辑从 `src/main.ts` 追到 `src/stores/auth.ts`、`src/stores/session-storage.ts` 和 `src/router/index.ts`。沿用 `sessionStorage`、`/api/auth/me` 校验和现有 401 处理。签名播放地址由 API 按需取得，避免写入浏览器存储。
- `vite.config.ts` 固定开发地址为 `127.0.0.1:5173`，将 `/api` 原样代理到 `127.0.0.1:8080`。部署时代理保留 `/api` 前缀，前端页面路由回退到 `index.html`。构建和预览命令见 [根目录指引](../AGENTS.md#开发与验证命令)。
- 当前登录、注册已接入 API。视频库、视频详情和分析历史仍是占位页面，接入时从 `src/router/index.ts` 和 `src/views/VideoDetailView.vue` 确认对应入口。
