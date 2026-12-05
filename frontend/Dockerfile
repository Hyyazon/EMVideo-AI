# syntax=docker/dockerfile:1.7

# ==========================================
# Stage 1: Vue3 构建
# ==========================================
FROM node:22-bookworm-slim AS builder

WORKDIR /app

ARG HTTP_PROXY
ARG HTTPS_PROXY
ARG NO_PROXY

# 先复制依赖清单
COPY package.json package-lock.json ./

# npm 依赖持久化缓存
RUN --mount=type=cache,id=emvideo-npm-cache,target=/root/.npm,sharing=locked \
    npm ci --no-audit --no-fund

# 复制前端源码
COPY . .

# 执行类型检查和生产构建
RUN npm run build


# ==========================================
# Stage 2: Nginx 运行
# ==========================================
FROM nginx:alpine AS runtime

# Nginx 配置
COPY nginx.conf /etc/nginx/conf.d/default.conf

# 复制 Vue3 构建产物
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 80

HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1/ || exit 1
