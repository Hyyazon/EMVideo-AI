# EMVideo-AI 前端

在本目录使用 npm。Vite 需要 Node.js `20.19+`（20.x）或 `22.12+`。

```powershell
npm install
npm run dev
npm run type-check
npm run build
```

开发服务默认在 `http://127.0.0.1:5173`，Vite 将 `/api` 原样代理到 `http://127.0.0.1:8080`。生产构建输出到 `dist/`。部署时，同源的 `/api` 应转发给后端，代理需要保留路径前缀。其余前端路由的直接访问应回退到 `index.html`。

## 会话边界

V1 将 JWT、用户 ID 和用户名保存到 `sessionStorage`。当前标签页刷新后会恢复会话，首次进入工作台时通过 `/api/auth/me` 校验。密码只用于表单和当前请求。退出登录会清理前端会话，已签发令牌的有效期由后端控制。

`sessionStorage` 中的数据可被同源脚本读取。生产仍需 HTTPS 和 XSS 防护，禁止将后端密钥放进 `VITE_*` 变量或前端代码。MinIO 签名地址由 API 按需获取，使用后交给播放器，避免持久化或记录该地址。
