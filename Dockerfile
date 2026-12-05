# syntax=docker/dockerfile:1.7

# ==================================================
# Stage 1: Maven 构建阶段
# ==================================================
FROM maven:3.9-eclipse-temurin-21 AS builder

WORKDIR /build

ARG MAVEN_PROXY_HOST=
ARG MAVEN_PROXY_PORT=7890

# 复制 Maven 配置
COPY pom.xml .

# 复制 Java 源码
COPY src ./src

# Maven 编译，持久化依赖缓存
RUN --mount=type=cache,id=emvideo-maven-repo,target=/root/.m2/repository,sharing=locked \
    set -eux; \
    if [ -n "${MAVEN_PROXY_HOST}" ]; then \
        printf '%s\n' \
            '<settings xmlns="http://maven.apache.org/SETTINGS/1.2.0">' \
            '  <proxies>' \
            '    <proxy>' \
            '      <id>emvideo-build-proxy</id>' \
            '      <active>true</active>' \
            '      <protocol>http</protocol>' \
            "      <host>${MAVEN_PROXY_HOST}</host>" \
            "      <port>${MAVEN_PROXY_PORT}</port>" \
            '      <nonProxyHosts>localhost|127.0.0.1</nonProxyHosts>' \
            '    </proxy>' \
            '  </proxies>' \
            '</settings>' \
            > /tmp/maven-settings.xml; \
    else \
        printf '%s\n' '<settings/>' > /tmp/maven-settings.xml; \
    fi; \
    mvn -s /tmp/maven-settings.xml -B -DskipTests package; \
    rm -f /tmp/maven-settings.xml


# ==================================================
# Stage 2: Java 运行环境 + FFmpeg
# ==================================================
FROM eclipse-temurin:21-jre-jammy AS runtime-base

WORKDIR /app

ARG UBUNTU_MIRROR=https://mirrors.tuna.tsinghua.edu.cn/ubuntu

# 安装 FFmpeg 和 FFprobe
# 使用国内镜像源直连，并保留 APT 下载缓存
RUN --mount=type=cache,id=emvideo-apt-lists,target=/var/lib/apt/lists,sharing=locked \
    --mount=type=cache,id=emvideo-apt-archives,target=/var/cache/apt,sharing=locked \
    set -eux; \
    mirror="${UBUNTU_MIRROR%/}"; \
    printf '%s\n' \
        "deb ${mirror}/ jammy main universe" \
        "deb ${mirror}/ jammy-updates main universe" \
        "deb ${mirror}/ jammy-security main universe" \
        > /etc/apt/sources.list; \
    rm -f /etc/apt/sources.list.d/ubuntu.sources; \
    rm -f /etc/apt/apt.conf.d/docker-clean; \
    printf '%s\n' \
        'Acquire::http::Proxy "DIRECT";' \
        'Acquire::https::Proxy "DIRECT";' \
        'Acquire::Retries "5";' \
        'Acquire::http::Timeout "60";' \
        'Acquire::https::Timeout "60";' \
        > /etc/apt/apt.conf.d/99-emvideo-network; \
    apt-get update; \
    apt-get install -y --no-install-recommends ffmpeg ca-certificates; \
    rm -f /etc/apt/apt.conf.d/99-emvideo-network; \
    mkdir -p /app; \
    chown 10001:10001 /app


# ==================================================
# Stage 3: 最终 Spring Boot 运行镜像
# ==================================================
FROM runtime-base AS runtime

# 复制 Spring Boot 可执行 JAR
COPY --from=builder \
    --chown=10001:10001 \
    /build/target/EMVideo-AI-0.0.1-SNAPSHOT.jar \
    /app/app.jar

# 使用非 root 用户
USER 10001:10001

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
