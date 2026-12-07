<div align="center">

# EMVideo-AI - AI 视频分析平台

![Java](https://img.shields.io/badge/Java-21-e76f00)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.5.9-6DB33F)
![Vue](https://img.shields.io/badge/Vue-3-42b883)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1)
![LangChain4j](https://img.shields.io/badge/LangChain4j-1.16.3-black)
![MinIO](https://img.shields.io/badge/MinIO-Storage-C72C48)
![FFmpeg](https://img.shields.io/badge/FFmpeg-Media-007808)

</div>

EMVideo-AI 是一个基于 AI 的视频分析平台，支持视频上传、语音转录和视频内容智能分析。

本项目的部分业务设计参考了其他开源项目，并在开发过程中对部分架构和实现方案进行了重新设计。

> *注：*项目开发过程中使用了 AI 辅助代码编写、问题排查与技术分析。本文主要记录项目功能、架构设计、开发过程中遇到的问题、技术方案的取舍，以及对关键实现机制的理解。

## Docker 部署（Ubuntu）

本项目使用 Docker Compose 部署，包含 Vue3 前端、Nginx、Spring Boot 后端、MySQL 和 MinIO。

采用多阶段 Docker 构建，将前端构建环境与运行环境、后端 Maven 构建环境与 Java 运行环境分离。

### 1. 部署架构

```text
                    Browser
                       |
                    Port 80
                       |
                 Nginx + Vue3
                       |
                  /api 代理
                       |
                 Spring Boot
                  Port 8080
                  /       \
                 /         \
              MySQL       MinIO
             3306          9000
                            |
                       Object Storage
```

服务之间通过 Docker Compose 默认网络通信。

| 服务 | 容器名称 | 镜像 | 端口 |
|---|---|---|---|
| 前端 | emvideo-web | emvideo-frontend:1.0 | 80 |
| 后端 | emvideo-backend | emvideo-backend:1.0 | 8080 |
| MySQL | emvideo-mysql | mysql:8.0 | 3306 |
| MinIO | emvideo-minio | dappros/minio | 9000、9001 |

### 2. 环境要求

- Ubuntu 22.04 或兼容的 Linux 发行版
- Docker Engine
- Docker Compose Plugin
- Git
- 可用的 MySQL、MinIO 数据存储空间
- Node.js 不要求安装在宿主机，前端使用 Docker 构建

### 3. 获取项目

```bash
git clone https://github.com/Hyyazon/EMVideo-AI.git

cd EMVideo-AI
```

### 4. 配置环境变量

创建环境变量目录：

```bash
mkdir -p ~/.config/emvideo

cp .env.example ~/.config/emvideo/.env

chmod 600 ~/.config/emvideo/.env
```

编辑配置：

```bash
nano ~/.config/emvideo/.env
```

需要填写以下变量：

| 变量 | 说明 |
|---|---|
| MYSQL_ROOT_PASSWORD | MySQL Root 密码 |
| MYSQL_PASSWORD | 项目数据库用户密码 |
| MINIO_ROOT_USER | MinIO 管理账户 |
| MINIO_ROOT_PASSWORD | MinIO 管理密码 |
| JWT_SECRET | JWT 签名密钥 |
| SILICONFLOW_API_KEY | SiliconFlow API Key |
| MINIO_BIND_IP | MinIO API 绑定的宿主机 IP |
| EMVIDEO_MINIO_ENDPOINT | 后端生成预签名 URL 使用的 MinIO 地址 |
| HTTP_PROXY | 可选，镜像构建代理 |
| HTTPS_PROXY | 可选，镜像构建代理 |
| NO_PROXY | 可选，代理排除地址 |

JWT 密钥可以使用以下命令生成：

```bash
openssl rand -base64 32
```

注意：

1. `.env.example` 只是配置模板，不能直接作为生产配置使用。
2. 必须填写所有必需变量。
3. `.env` 中包含密码和 API Key，不得提交到 Git。
4. MinIO 的 `MINIO_BIND_IP` 应填写服务器可被浏览器访问的网络地址。
5. `EMVIDEO_MINIO_ENDPOINT` 必须与 MinIO 实际访问地址保持一致。

### 5. 构建 Docker 镜像

项目使用多阶段构建。

后端镜像：

```bash
sudo docker build \
  --build-arg MAVEN_PROXY_HOST=192.168.88.1 \
  --build-arg MAVEN_PROXY_PORT=7890 \
  --build-arg UBUNTU_MIRROR=https://mirrors.tuna.tsinghua.edu.cn/ubuntu \
  -t emvideo-backend:1.0 \
  .
```

如果不需要 Maven 代理，可以省略 `MAVEN_PROXY_HOST` 和 `MAVEN_PROXY_PORT`。

前端镜像：

使用项目提供的 Compose 配置构建：

```bash
sudo docker compose \
  --env-file "$HOME/.config/emvideo/.env" \
  -f docker-compose.yaml \
  -f compose.backend.yaml \
  -f compose.frontend.yaml \
  build web
```

前端使用 Node.js 构建 Vue3 项目，最终通过 Nginx 提供静态资源服务。

### 6. 启动服务

为了简化命令，可以定义 Shell 函数：

```bash
dc() {
  sudo docker compose \
    --env-file "$HOME/.config/emvideo/.env" \
    -f docker-compose.yaml \
    -f compose.backend.yaml \
    -f compose.frontend.yaml \
    "$@"
}
```

检查 Compose 配置：

```bash
dc config --quiet
```

启动全部服务：

```bash
dc up -d --wait --wait-timeout 240
```

查看容器状态：

```bash
dc ps
```

四个服务均应达到 `Up (healthy)` 状态。

### 7. 端口与网络说明

| 端口 | 服务 | 暴露范围 |
|---|---|---|
| 80 | Nginx | 宿主机对外开放 |
| 8080 | Spring Boot | 仅宿主机本地 |
| 3306 | MySQL | 仅宿主机本地 |
| 9000 | MinIO API | 绑定 MINIO_BIND_IP |
| 9001 | MinIO Console | 仅宿主机本地 |

业务容器之间使用 Docker 服务名称通信，例如：

- 后端连接 MySQL：`mysql:3306`
- 后端连接 MinIO：使用 `EMVIDEO_MINIO_ENDPOINT`
- Nginx 连接后端：`backend:8080`

### 8. MinIO 外部访问与视频播放

MinIO 使用私有对象存储，通过预签名 URL 实现授权访问。

需要注意，后端生成的预签名 URL 会包含 MinIO Endpoint 对应的 Host。

因此，不能简单地将 `http://minio:9000` 作为浏览器最终访问地址，因为 `minio` 是 Docker 内部服务名称，外部浏览器无法解析。

部署时需要保证：

1. MinIO API 绑定到浏览器可以访问的宿主机 IP 或域名。
2. `EMVIDEO_MINIO_ENDPOINT` 使用相同的可访问地址。
3. 后端容器能够访问该地址。
4. 浏览器能够访问预签名 URL。

正式部署到公网时，建议使用 HTTPS 域名，并重新规划 MinIO 外部访问与代理配置。

### 9. 健康检查

项目为主要服务配置了 Docker Healthcheck。

| 服务 | 检查方式 |
|---|---|
| MySQL | `mysqladmin ping` |
| MinIO | `/minio/health/ready` |
| Spring Boot | `/v3/api-docs` |
| Nginx | HTTP 首页请求 |

Compose 使用 `depends_on` 和 `service_healthy` 控制启动依赖：

```text
MySQL ──┐
        ├── Spring Boot ── Nginx
MinIO ──┘
```

注意：健康检查用于判断服务可用性及启动依赖，不等同于完整业务链路检查。

### 10. 数据持久化

MySQL 和 MinIO 使用 Docker Named Volume 保存数据。

| Volume | 用途 |
|---|---|
| emvideo-ai_mysql-data | MySQL 数据 |
| emvideo-ai_minio-data | MinIO 对象数据 |

查看数据卷：

```bash
sudo docker volume ls
```

容器重建不会自动删除命名卷。

**注意：**

```bash
docker compose down
```

会删除容器和 Compose 网络，但默认保留命名卷。

不要随意执行：

```bash
docker compose down -v
```

该命令会删除 Compose 管理的命名卷，可能导致数据库和视频对象数据丢失。

#### 数据备份建议

MySQL：

- 定期执行逻辑备份。
- 备份文件存放在 Docker 卷以外的位置。
- 定期检查备份文件完整性。

MinIO：

- 使用 MinIO Client 或其他对象存储备份工具备份 Bucket。
- 重要数据应保存独立副本。
- 备份时注意数据一致性，避免在对象持续写入时进行不完整的文件级备份。

恢复前应停止相关写入，并确认备份与当前数据库、对象数据版本匹配。

备份和恢复流程需要在实际部署环境中单独验证，不能仅凭命名卷存在就认为已经具备灾难恢复能力。

### 11. 日常运维命令

查看所有容器：

```bash
dc ps
```

查看全部服务日志：

```bash
dc logs -f
```

查看后端日志：

```bash
dc logs -f backend
```

查看 MySQL 日志：

```bash
dc logs -f mysql
```

重启后端：

```bash
dc restart backend
```

重新启动全部服务：

```bash
dc up -d
```

停止全部服务：

```bash
dc stop
```

停止并移除容器：

```bash
dc down
```

注意：以上 `dc` 函数只在定义它的当前 Shell 会话中有效。

### 12. 部署说明与限制

当前部署方案主要用于 Ubuntu Linux 环境下的本地实验与学习。

已验证的功能包括：

- 用户注册与登录
- 视频上传、列表及详情
- 视频播放与进度拖动
- 异步分析任务提交与状态更新
- ASR 语音转录
- LLM 内容分析
- 分析历史查询
- 视频删除

当前部署不代表已经完成生产环境验证。

正式部署前还需要进一步完善：

- HTTPS 与域名配置
- MinIO 独立业务账户和最小权限
- 数据备份与恢复演练
- 大文件及并发压力测试
- 多实例部署与任务协调
- 服务器安全加固及监控



# 核心技术设计与开发复盘

## 异步任务调度与异常恢复

异步任务调度与异常恢复是本项目开发过程中投入较多设计与验证的模块，需要综合考虑用户体验、并发控制、任务调度以及应用异常退出后的恢复机制。

### 1. 采用异步架构的原因

视频分析涉及 FFmpeg 音频提取、ASR 语音转录以及 LLM 内容分析。

其中，FFmpeg 通过外部进程执行媒体处理，ASR 和 LLM 则依赖第三方 AI 服务。这些操作执行时间较长，容易受到文件大小、网络波动和第三方服务响应时间等因素影响。

如果采用同步处理方式，用户提交分析请求后，需要一直等待整个分析流程完成，不仅会长时间占用 HTTP 请求线程，也会影响用户体验。

因此，项目采用 MySQL 持久化任务队列的异步处理架构：

1. 用户提交视频分析请求，后端创建分析任务并将其保存到数据库。
2. 接口立即返回任务 ID，不需要等待视频分析完成，用户可以进行其他操作。
3. 后台任务调度器定期扫描数据库中的等待任务。
4. 查询到任务后，将其提交到线程池，由处理线程执行视频分析。
5. 任务执行阶段、转录文本和最终分析结果写入数据库，前端通过任务查询接口获取处理进度和结果。

**设计思想：** 将任务提交与实际执行解耦，同时将任务状态持久化到数据库，避免仅依赖 JVM 内存保存等待执行的任务。

### 2. 为什么选择 MySQL 作为任务队列

为了实现异步任务调度与异常恢复，需要解决两个问题：

- 线程池已满时，新提交的任务应该如何等待？
- 任务执行过程中，如果应用发生崩溃或异常退出，后续应该如何处理？

为解决这些问题，在方案制定过程中，我主要考虑了三种方案：

- **JVM 内存队列：** 实现简单，但如果应用重启或崩溃，尚未执行的任务可能丢失。
- **消息队列：** 可以提供消息持久化、异步消费和消费重试等能力，但需要额外引入中间件，增加部署与维护成本。
- **MySQL 持久化队列：** 直接将任务状态保存到数据库，通过定时扫描获取等待任务，但需要持续轮询数据库，会产生额外的查询开销。

**最终方案：**

项目选择第三种方案，使用 MySQL 实现任务持久化与异步调度。

主要考虑到当前项目规模和并发需求，通过现有数据库即可满足任务管理需求，没有必要提前引入额外的消息中间件。

同时，可以通过状态、创建时间等查询索引降低扫描成本。

这种方案减少了额外中间件的引入，但也存在数据库轮询开销，后续需要结合实际任务规模评估其扩展能力。

### 3. 如何实现任务调度与并发控制

项目没有直接在用户请求线程中执行分析任务，而是将任务调度与实际执行分离。

#### 3.1 任务调度流程

项目使用 Spring Task 定时查询数据库中的等待任务，并使用线程池执行耗时操作。

线程池配置如下：

| 配置       | 当前值      | 作用                   |
| ---------- | ----------- | ---------------------- |
| 核心线程数 | 3           | 核心处理线程数量       |
| 最大线程数 | 3           | 最大并发处理数量       |
| 队列容量   | 0           | 不设置等待缓冲队列     |
| 拒绝策略   | AbortPolicy | 无法接收任务时拒绝提交 |

任务调度器每次执行时，会根据线程池当前的活动线程数估算剩余容量：

```java
int availableSlots =
    analysisExecutor.getMaxPoolSize()
    - analysisExecutor.getActiveCount();
```

随后根据剩余容量查询对应数量的 QUEUED 任务，并按照创建时间和任务 ID 排序，优先处理较早提交的任务。

这里需要注意，计算得到的剩余容量只是一次容量快照，并不是真正的线程预留操作。

如果其他任务提交者在计算完成后抢先占用了线程，仍然可能出现线程池拒绝提交的情况，因此代码保留了拒绝异常处理。

#### 3.2 数据库条件更新与任务抢占

调度器查询任务时使用的是普通 SELECT，查询状态为 QUEUED（等待执行）的任务，并没有通过查询操作直接获得任务执行权。

在多线程或多实例环境中，多个调度器可能同时查询到同一个任务。

因此，真正的执行资格需要由处理线程通过数据库条件更新获得。

项目采用带条件的 UPDATE 实现 CAS 思想：

```mysql
UPDATE analysis_task
SET status = 1,
    start_time = NOW(),
    finish_time = NULL,
    execution_version = execution_version + 1
WHERE id = #{taskId}
  AND status = 0;
```

具体过程：

1. 只有状态为 QUEUED 的任务才能被抢占。
2. 首个成功执行条件更新的处理线程，将任务状态修改为 RUNNING。
3. 后续处理线程再执行相同 SQL 时，由于任务状态已经改变，UPDATE 影响 0 行，无法获得执行资格。

**核心设计：** 任务调度器负责查询和派发，数据库负责最终确认任务执行权。

另外，项目将任务抢占与任务信息读取放在独立的短事务中完成。事务提交后，处理线程才开始执行 FFmpeg、ASR 和 LLM 等耗时操作，避免在外部服务调用期间长期持有数据库事务。

#### 3.3 本地执行登记机制

数据库 CAS 能够保证任务状态更新的竞争安全，但在同一个 JVM 内，任务处理线程与异常恢复逻辑仍可能同时尝试处理同一个任务。

因此，项目增加了本地执行登记机制。

使用线程安全的 Set 保存当前 JVM 正在执行或恢复的任务 ID：

```java
private final Set<Long> executingTasks =
        ConcurrentHashMap.newKeySet();

public boolean register(Long taskId) {
    return executingTasks.add(taskId);
}

public void unregister(Long taskId) {
    executingTasks.remove(taskId);
}
```

具体流程：

1. 处理线程开始处理任务前，先尝试登记任务 ID。
2. 如果登记失败，说明当前 JVM 已经存在该任务的执行或恢复记录，直接跳过。
3. 任务处理结束后，在 finally 中注销登记。

这样可以避免同一个 JVM 内，同一个任务被处理线程与恢复逻辑并发处理。

需要注意，本地执行登记机制只在当前 JVM 内有效，不是分布式锁。不同应用实例拥有各自独立的登记集合，跨实例的执行权仍然需要通过数据库条件更新控制。

#### 3.4 执行版本控制与数据覆盖问题

考虑这样一个场景：

处理线程 A 正在执行 LLM 分析，但由于任务执行时间过长，异常恢复机制判断任务超时，将任务重新放回 QUEUED 状态。

随后，新一轮处理线程 B 抢占任务并开始执行。

如果没有执行版本控制，旧处理线程 A 的 LLM 请求突然返回后，就可能将过期结果写入数据库，影响新一轮任务的执行。

为解决这个问题，项目引入了执行版本号（`execution_version`），用于区分同一个任务的不同执行轮次。

具体机制：

1. 处理线程成功抢占任务时，抢占 SQL 同时将 `execution_version` 加一，并在后续执行过程中使用该版本号验证写入资格。
2. 处理线程读取并保存本轮执行版本号。
3. 在关键数据库更新操作中携带当前执行版本号。
4. 数据库通过任务状态和执行版本号判断当前处理线程是否仍然拥有写入资格。

例如：

```mysql
UPDATE analysis_task
SET status = 2,
    stage = 4,
    finish_time = NOW(),
    result_json = #{resultJson}
WHERE id = #{taskId}
  AND status = 1
  AND execution_version = #{executionVersion};
```

当旧处理线程携带过期版本号更新时，数据库当前版本已经不匹配，UPDATE 影响 0 行。

对于阶段更新、转录结果保存和标记成功等关键操作，处理线程会根据更新结果判断是否失去执行资格，并通过异常终止当前执行流程。

**设计目的：** 防止旧一轮任务的执行结果覆盖新一轮任务的数据。

需要注意，执行版本控制只能限制旧处理线程的数据库写入，不能自动取消已经发出的 FFmpeg、ASR 或 LLM 请求。

### 4. 任务状态机设计

项目将任务状态与执行阶段分开设计，分别描述任务整体生命周期和任务内部的处理进度。

#### 4.1 任务状态

任务状态表示任务整体生命周期：

| 状态    | 编码 | 含义     |
| ------- | ---- | -------- |
| QUEUED  | 0    | 等待执行 |
| RUNNING | 1    | 正在执行 |
| SUCCESS | 2    | 分析成功 |
| FAILED  | 3    | 分析失败 |

#### 4.2 执行阶段

执行阶段表示任务内部正在进行的具体工作：

| 阶段             | 编码 | 含义     |
| ---------------- | ---- | -------- |
| PENDING          | 0    | 等待处理 |
| AUDIO_EXTRACTION | 1    | 音频提取 |
| TRANSCRIBING     | 2    | 语音转录 |
| SUMMARIZING      | 3    | 内容分析 |
| COMPLETED        | 4    | 分析完成 |

#### 4.3 为什么需要分开设计？

状态与阶段分离，可以避免将任务整体状态和具体处理进度混合在一起。

例如，ASR 处理失败时：

- 任务整体状态为 FAILED。
- 执行阶段保留在 TRANSCRIBING。

这样既能准确展示任务最终状态，也能够帮助后续异常排查和任务恢复。

另外，项目还通过数据库生成列 `active_media_id` 和唯一索引 `uk_active_media`，限制同一个媒体同时只能存在一条 QUEUED 或 RUNNING 状态的分析任务。

这样可以从数据库层面约束活动任务数量，避免仅依赖应用层判断产生并发冲突。

### 5. 异常恢复机制

即使任务已经持久化，也不能保证所有任务都能正常完成。

例如：

- 应用突然崩溃。
- JVM 被终止。
- 外部 ASR 或 LLM 服务长时间没有响应。
- 处理线程异常退出，导致任务无法正常更新最终状态。

这些情况都可能导致数据库中的任务长期处于 RUNNING 状态。

因此，项目设计了应用启动恢复和运行期间超时恢复两种机制。

#### 5.1 应用启动恢复

项目使用 Spring Boot 的 ApplicationRunner，在应用启动后执行任务恢复。

具体流程：

1. 应用启动后，首先扫描数据库中处于 RUNNING 状态的任务。
2. 根据 `recovery_count` 判断是否达到自动恢复次数上限。
3. 已达到上限的任务直接标记为 FAILED。
4. 尚未达到上限的任务重新放入 QUEUED，并将 `recovery_count` 加一。
5. 恢复事务完成后，将调度器设置为就绪状态，允许正常任务调度。

这里需要特别注意，启动恢复会重置任务执行阶段，并清理旧的最终结果和错误信息，但保留已经持久化的 `transcript`。

因此，处理线程重新抢占任务后，会检查数据库中是否存在有效的转录文本：

- 如果已经保存 transcript，则跳过 FFmpeg 和 ASR，直接进入 LLM 分析阶段。
- 如果 transcript 为空，则重新执行音频提取和语音转录。

启动恢复本身不增加 `execution_version`，后续新处理线程抢占任务时仍会增加执行版本号。

#### 5.2 运行期超时恢复

应用正常运行期间，也可能出现任务长时间没有完成的情况。

为此，项目使用 Spring Task 定时扫描超时任务。

当前配置：

| 配置             | 当前值  |
| ---------------- | ------- |
| 超时判断时间     | 10 分钟 |
| 扫描间隔         | 60 秒   |
| 单次最大扫描数量 | 100     |

超时任务通过数据库时间判断：

```mysql
SELECT id,
       execution_version,
       recovery_count,
       start_time
FROM analysis_task
WHERE status = 1
  AND start_time <= DATE_SUB(NOW(), INTERVAL 10 MINUTE)
ORDER BY start_time, id
LIMIT 100;
```

查询到超时任务后，恢复逻辑会：

1. 尝试通过本地执行登记机制获得处理资格。
2. 根据 `recovery_count` 判断是否达到自动恢复上限。
3. 执行带有任务状态、超时时间、恢复次数和执行版本号条件的 UPDATE。
4. 根据受影响行数判断恢复是否成功。
5. 在 finally 中注销本地登记。

如果任务尚未达到恢复次数上限，则重新放回 QUEUED，同时增加 `recovery_count` 和 `execution_version`。

如果已经达到恢复次数上限，则直接标记为 FAILED。

这里增加执行版本号非常重要。

因为运行期恢复时，旧处理线程可能仍然存活。版本号递增后，旧处理线程即使从外部服务返回，也无法再通过旧版本号更新任务数据。

#### 5.3 两种恢复机制的区别

| 对比项     | 应用启动恢复           | 运行期超时恢复              |
| ---------- | ---------------------- | --------------------------- |
| 触发时机   | 应用启动后             | 应用运行期间                |
| 原处理线程 | 预期已经随旧 JVM 退出  | 可能仍在执行                |
| 判断条件   | RUNNING 状态及恢复次数 | RUNNING、超时时间及恢复次数 |
| 执行版本号 | 恢复时不增加           | 恢复入队时增加              |
| 恢复次数   | 增加                   | 增加                        |
| 转录文本   | 保留                   | 保留                        |

两种恢复机制虽然都能够将任务重新放回等待队列，但触发场景不同，因此执行版本号的处理方式也不同。

#### 5.4 自动恢复与用户主动重试

项目分别使用 `recovery_count` 和 `retry_count` 记录两种不同的操作：

| 字段           | 含义             | 当前上限 | 发起者 |
| -------------- | ---------------- | -------- | ------ |
| recovery_count | 系统自动恢复次数 | 1        | 系统   |
| retry_count    | 用户主动重试次数 | 2        | 用户   |

自动恢复主要用于处理应用异常退出和运行期超时。

用户主动重试则用于分析任务已经 FAILED 后，由用户重新发起任务。

两者独立计数，避免将系统故障恢复与用户主动操作混为一谈。

### 6. 检查点复用与重复执行成本控制

如果任务在 LLM 阶段发生异常，恢复后是否需要重新执行 FFmpeg 和 ASR？

项目通过持久化转录文本 `transcript` 解决这个问题。

处理线程执行任务时，首先检查数据库中是否已经存在转录结果：

```java
String transcript = task.getTranscript();

if (transcript == null || transcript.isBlank()) {

    // 重新执行音频提取和语音转录
    transcript = doTranscribe(media, taskId, executionVersion);

    // 保存转录结果
    saveTranscript(taskId, executionVersion, transcript);

} else {

    // 跳过转录，直接进入总结阶段
    updateStage(taskId, executionVersion,
            AnalysisTaskStage.SUMMARIZING);
}

// 执行 LLM 内容分析
VideoSummary summary = llmService.summarize(transcript);
```

例如：

**场景一：ASR 完成之前应用崩溃**

数据库中没有保存 transcript。

恢复后需要重新执行 FFmpeg 和 ASR。

**场景二：ASR 已经完成，LLM 分析期间应用崩溃**

数据库已经保存 transcript。

恢复后可以直接读取已有转录文本，跳过 FFmpeg 和 ASR，重新执行 LLM。

这里需要区分两个机制：

- `execution_version`：控制当前处理线程是否拥有数据库写入资格。
- `transcript`：判断是否可以复用之前已经完成的转录结果。

执行版本控制解决执行权问题，检查点机制解决重复计算问题。

### 7. 当前方案的局限性

**1. 本地执行登记机制仅支持单 JVM**

不同应用实例之间不共享本地执行登记集合，跨实例的执行权控制依赖数据库条件更新和执行版本号。

**2. 无法自动取消已经发出的外部请求**

旧处理线程可能已经向 ASR 或 LLM 服务发起请求。即使失去数据库写入资格，外部请求仍可能继续执行，造成重复计算和资源浪费。

**3. 固定超时时间可能产生误判**

当前使用 `start_time` 判断任务是否超过10分钟，没有基于任务心跳判断处理线程是否仍然存活。

如果某个正常任务执行时间较长，系统可能将其误判为超时任务。

后续可以考虑引入任务心跳或租约机制，区分正常长任务与真正失去执行能力的任务。

**4. 启动恢复尚未具备完整的多实例协调机制**

当前启动恢复会处理数据库中所有 RUNNING 状态的任务，没有根据应用实例归属进行筛选。

如果多个实例同时部署，单个实例启动时可能误处理其他实例仍在执行的任务。

目前尚未完成真实多实例部署验证，不能将当前方案描述为已经具备完整的集群级恢复能力。

**5. MySQL 轮询存在扩展成本**

随着任务数量增加，定时扫描可能带来额外数据库查询开销。

后续是否引入消息队列，需要结合实际任务规模、吞吐量和数据库负载进行评估，而不是提前增加中间件。
