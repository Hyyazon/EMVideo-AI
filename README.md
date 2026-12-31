<div align="center">

# EMVideo-AI - AI 视频分析平台

![Java](https://img.shields.io/badge/Java-21-e76f00)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.5.9-6DB33F)
![Vue](https://img.shields.io/badge/Vue-3-42b883)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1)
![LangChain4j](https://img.shields.io/badge/LangChain4j-1.16.3-black)
![MinIO](https://img.shields.io/badge/MinIO-Storage-C72C48)
![FFmpeg](https://img.shields.io/badge/FFmpeg-Media-007808)
![RocketMQ](https://img.shields.io/badge/RocketMQ-5.5.0-D77310)

</div>

EMVideo-AI 是一个基于 AI 的视频内容分析平台，支持视频上传、
分段语音转录、画面文字识别、时间轴上下文融合及结构化内容分析。

项目结合视频中的语音信息与画面文字信息构建视频上下文，
并通过大语言模型生成视频摘要、关键词及知识要点。

系统采用异步任务调度、阶段级检查点、历史结果复用及
RocketMQ Transactional Outbox 等机制，提高视频分析任务的可靠性。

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

   #### AI 模型配置

   项目通过 SiliconFlow 提供 ASR、OCR 及 LLM 服务。

   API Key 通过 `SILICONFLOW_API_KEY` 环境变量配置，
   OCR 模型相关参数在 `application.yaml` 中配置：

   ```yaml
   ai:
     siliconflow:
       ocr-model: deepseek-ai/DeepSeek-OCR
       ocr-max-tokens: 2048
   ```

   OCR 服务与 ASR、LLM 服务共用 SiliconFlow API Key。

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


## RocketMQ 可选部署（V2.2）

项目默认使用 database 调度模式，无需启动 RocketMQ。

如需使用消息驱动调度，可以通过项目提供的独立
Docker Compose 配置部署 RocketMQ 5.5.0。

当前配置主要用于 Spring Boot 在宿主机运行的本地开发环境。

### 1. 启动 RocketMQ

进入部署目录：

```powershell
cd deploy/rocketmq
```

首次部署或重新创建数据卷时，
如 Broker 存储目录存在权限问题，可在启动 Broker 前初始化目录权限：

```powershell
docker compose -p emvideo-rocketmq run --rm --no-deps --user 0 --entrypoint sh broker -c "chown -R 3000:3000 /home/rocketmq/store /home/rocketmq/logs"
```

启动服务：

```powershell
docker compose -p emvideo-rocketmq up -d
```

检查服务状态：

```powershell
docker compose -p emvideo-rocketmq ps
```

检查 Broker 注册情况：

```powershell
docker exec emvideo-rocketmq-broker sh mqadmin clusterList -n namesrv:9876
```

端口配置如下：

| 服务       | 宿主机端口 |
| ---------- | ---------- |
| NameServer | 19876      |
| Broker     | 11911      |
| Broker VIP | 11909      |

所有端口仅绑定宿主机回环地址。

### 2. 创建业务 Topic

Broker 默认关闭自动创建 Topic。

首次部署时，需要在 Broker 注册成功后创建业务 Topic：

```powershell
docker exec emvideo-rocketmq-broker sh mqadmin updateTopic -n namesrv:9876 -c EmvideoCluster -t emvideo-analysis-task -r 4 -w 4 -a +message.type=NORMAL
```

项目使用以下消息配置：

| 配置             | 默认值                    |
| ---------------- | ------------------------- |
| Topic            | emvideo-analysis-task     |
| Tag              | ANALYSIS_TASK             |
| Producer Group   | emvideo-analysis-producer |
| Consumer Group   | emvideo-analysis-consumer |
| 消费线程数       | 3                         |
| 最大重新消费次数 | 5                         |
| 消费超时         | 30 分钟                   |

### 3. 开启 RocketMQ 调度模式

修改 application.yaml 对应配置，或使用 Spring Boot 启动参数覆盖。

在 IDEA 的 Program arguments 中配置：

```text
--app.task.dispatch-mode=rocketmq
--app.rocketmq.enabled=true
--app.rocketmq.publisher-enabled=true
--app.rocketmq.consumer-enabled=true
--app.scheduling.enabled=true
```

NameServer 默认连接地址为 127.0.0.1:19876。

切换调度模式前应停止正在运行的后端应用，
避免不同调度模式的应用实例同时运行。

如需恢复数据库调度模式，
停止应用，并恢复 database 模式及 RocketMQ 相关关闭配置后重新启动。

### 4. 数据持久化与部署限制

RocketMQ 使用 Docker Named Volume 保存消息数据和日志。

当前采用单 Broker、同步刷盘及本地回环网络配置，
尚未部署 RocketMQ 高可用集群。

如果将 Spring Boot 后端也部署到 Docker 容器中，
应重新配置 NameServer 地址、Broker 对外广播地址及容器网络，
不能直接沿用当前宿主机回环地址配置。

不要随意执行 docker compose down -v，
避免删除消息存储数据卷。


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

| 阶段             | 编码 | 含义         |
| ---------------- | ---- | ------------ |
| PENDING          | 0    | 等待处理     |
| AUDIO_EXTRACTION | 1    | 音频提取     |
| TRANSCRIBING     | 2    | 语音转录     |
| OCR_RECOGNIZING  | 5    | 画面文字识别 |
| SUMMARIZING      | 3    | 内容分析     |
| COMPLETED        | 4    | 分析完成     |

V2.3 新增 OCR_RECOGNIZING 阶段，保留原有阶段编码，
避免破坏历史数据和已有接口。

实际执行顺序为：0 → 1 → 2 → 5 → 3 → 4。
阶段编码仅用于区分业务阶段，不代表数值递增的执行顺序。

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

启动恢复完成后，新的处理线程重新抢占任务，
根据各阶段的执行状态、输入指纹和产物校验结果，
判断历史阶段是否能够复用。

已经成功且仍然有效的阶段无需重复执行；
不符合复用条件的阶段则重新执行。

原有 transcript 字段作为历史版本兼容字段保留，
不再作为 V2.1 的主要检查点判断依据。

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

| 对比项             | 应用启动恢复           | 运行期超时恢复              |
| ------------------ | ---------------------- | --------------------------- |
| 触发时机           | 应用启动后             | 应用运行期间                |
| 原处理线程         | 预期已经随旧 JVM 退出  | 可能仍在执行                |
| 判断条件           | RUNNING 状态及恢复次数 | RUNNING、超时时间及恢复次数 |
| 执行版本号         | 恢复时不增加           | 恢复入队时增加              |
| 恢复次数           | 增加                   | 增加                        |
| 历史阶段记录与产物 | 保留                   | 保留                        |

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

### 6. 阶段级检查点与结果复用机制（V2.1）

#### 6.1 原有方案及其局限性

在 V1 版本中，项目通过在 analysis_task 表中持久化 transcript，
实现基础的检查点复用。

如果任务在 LLM 分析阶段发生异常，重新执行任务时可以直接复用
已经保存的转录文本，避免重复执行 FFmpeg 和 ASR。

但是，这种方案仍然存在以下问题：

- 无法单独复用已经提取完成的音频。
- 无法记录各个阶段独立的执行状态与尝试次数。
- 无法判断历史结果是否与当前模型和处理配置一致。
- 缺少对阶段产物完整性的校验机制。
- 任务级执行版本无法独立标识每一次阶段执行。

因此，在 V2.1 中，项目将原有的单一检查点扩展为阶段级检查点机制。

#### 6.2 阶段级执行架构

将视频分析流程拆分为三个独立的执行阶段：

```text
源视频
   │
   ▼
音频提取（AUDIO_EXTRACTION）
   │
   ▼
WAV 音频文件
   │
   ▼
语音转录（ASR）
   │
   ▼
TXT 转录文件
   │
   ▼
内容分析（LLM_ANALYSIS）
   │
   ▼
结构化 JSON 分析结果
```

各阶段的输入与输出如下：

| 阶段     | 输入         | 输出          | 存储位置 |
| -------- | ------------ | ------------- | -------- |
| 音频提取 | 源视频       | WAV 音频      | MinIO    |
| ASR      | WAV 音频     | TXT 转录文本  | MinIO    |
| LLM      | TXT 转录文本 | JSON 分析结果 | MySQL    |

新增 analysis_task_stage 表，用于记录每个阶段的执行状态、
执行版本、尝试 ID、尝试次数、输入指纹和输出产物元数据。

主任务与阶段记录形成一对多关系。

#### 6.3 阶段执行状态机

每个阶段具有独立的生命周期：

```text
PENDING ──► RUNNING ──► SUCCESS
               │
               ▼
             FAILED
```

| 状态    | 编码 | 含义     |
| ------- | ---- | -------- |
| PENDING | 0    | 等待执行 |
| RUNNING | 1    | 正在执行 |
| SUCCESS | 2    | 执行成功 |
| FAILED  | 3    | 执行失败 |

阶段记录与主任务状态相互配合。

例如，当 ASR 阶段发生异常时，主任务可以标记为 FAILED，
同时保留音频提取阶段的 SUCCESS 记录和 WAV 产物。

后续重试时，不需要无条件重新执行整个任务。

#### 6.4 输入指纹（Input Fingerprint）

仅根据阶段状态为 SUCCESS，无法保证历史结果仍然适用于当前任务。

例如，用户修改了 ASR 模型，之前生成的转录文本虽然存在，
但可能不再符合当前处理配置。

因此，项目引入 input_fingerprint。

输入指纹由阶段输入数据的 SHA-256 和相关处理配置共同生成。

| 阶段     | 指纹组成                                                     |
| -------- | ------------------------------------------------------------ |
| 音频提取 | 源视频哈希、FFmpeg 版本、处理参数、流程版本                  |
| ASR      | 音频哈希、服务提供方、服务地址、ASR 模型、流程版本           |
| LLM      | 转录文本哈希、服务提供方、服务地址、LLM 模型、Prompt 版本、Schema 版本 |

指纹生成流程：

1. 收集影响当前阶段结果的参数。
2. 使用 TreeMap 对参数进行排序。
3. 将参数序列化为 JSON 字节数组。
4. 使用 SHA-256 生成固定长度的指纹。

这样可以减少参数顺序变化对指纹计算产生的影响。

需要区分两个不同的字段：

- input_fingerprint：判断输入及处理配置是否一致。
- output_sha256：记录阶段输出产物的内容哈希。

前者解决结果是否适用的问题，后者用于产物校验。

#### 6.5 历史结果校验

阶段结果必须满足相应条件后，才能被复用：

1. 阶段状态为 SUCCESS。
2. 历史输入指纹与当前输入指纹一致。
3. 阶段输出产物通过校验。

对于音频和转录文本，系统通过 MinIO 对象元数据查询检查：

- 对象是否存在。
- 对象大小是否与数据库记录一致。
- 对象 SHA-256 元数据是否与数据库记录一致。

对于 LLM 分析结果，系统检查 result_json 是否存在、
能否正确反序列化以及是否符合必要的结构要求。

需要注意，当前 MinIO 校验采用对象元数据检查，
并没有在每次复用时下载完整对象并重新计算 SHA-256。

另外，对象不存在与存储服务故障是两种不同的情况。

明确的 NoSuchKey 可以判定历史产物失效。

网络异常、权限异常和其他存储服务错误应作为基础设施异常处理，
不能直接认定历史产物不存在。

#### 6.6 阶段失效与重新执行

如果历史阶段结果不满足复用条件，系统通过数据库条件更新，
将符合条件的历史 SUCCESS 阶段失效，再重新获取阶段执行权。

例如：

| 异常场景            | 处理方式                  |
| ------------------- | ------------------------- |
| WAV 对象不存在      | 重新提取音频              |
| TXT 对象不存在      | 重新执行 ASR              |
| ASR 模型发生变化    | 重新执行 ASR              |
| Prompt 版本发生变化 | 重新判断 LLM 结果复用资格 |
| MinIO 网络异常      | 按存储服务异常处理        |

下游阶段是否需要重新执行，由重新计算后的输入指纹与产物校验决定。

例如，即使 WAV 文件需要重新生成，只要新生成的音频内容哈希
与原音频一致，且 ASR 历史结果仍然有效，就可以继续复用转录结果。

该设计避免了上游阶段重新执行后，下游阶段无条件全部重跑。

#### 6.7 阶段级并发控制

在原有任务级 execution_version 的基础上，
项目进一步引入阶段级执行权控制。

主要标识包括：

- execution_version：区分任务的不同执行轮次。
- attempt_id：标识一次具体的阶段执行尝试。
- attempt_count：记录阶段累计执行次数。

阶段抢占、成功提交、失败提交和历史结果失效，
均通过带条件的数据库 UPDATE 实现。

其中，阶段成功或失败提交需要验证：

- 主任务仍处于 RUNNING 状态。
- 主任务执行版本匹配。
- 阶段仍处于 RUNNING 状态。
- 阶段执行版本匹配。
- attempt_id 匹配。

当条件更新影响行数不是 1 时，执行线程应停止后续写入，
防止旧执行实例覆盖新的任务状态或阶段产物信息。

#### 6.8 事务一致性

LLM 是整个分析流程的最后一个阶段。

为了避免 LLM 阶段已经成功，但主任务仍未完成的问题，
项目将以下两个操作放在同一个数据库事务中：

1. 将 LLM 阶段标记为 SUCCESS。
2. 将主任务标记为 SUCCESS，并保存结构化 JSON 结果。

如果其中任意一个条件更新失败，则抛出异常并回滚事务。

阶段失败与主任务失败也采用相应的事务处理机制。

需要注意，MySQL 事务无法直接覆盖 MinIO 对象上传操作。

因此，对象上传成功但数据库提交失败时，
仍可能产生未被数据库引用的孤儿对象，后续需要设计清理机制。

#### 6.9 历史数据迁移

为了兼容 V1 已有的任务数据，项目通过 Flyway 管理数据库升级：

- V6：创建 analysis_task_stage 阶段记录表。
- V7：为历史非成功任务补充缺失的阶段记录。

历史任务补充的阶段记录初始化为 PENDING，
不伪造已经成功的阶段产物。

已存在的阶段记录和历史成功任务的分析结果保持不变。

#### 6.10 测试与验证

V2.1 针对以下场景进行了本地测试：

- 三阶段正常执行。
- 历史阶段结果复用。
- MinIO 产物缺失后的重新执行。
- 输入指纹变化后的结果失效。
- 阶段执行权竞争。
- 历史 RUNNING 阶段接管。
- 旧执行实例的写入隔离。
- LLM 阶段与主任务成功提交的事务回滚。
- Worker 异常处理及本地执行登记释放。

测试采用 JUnit、Mockito 和真实 MySQL 集成测试相结合的方式。

目前核心测试及限定范围的自动化回归测试已通过本地验证。

尚未完成完整的多实例部署、生产环境压力测试、
对象存储孤儿文件治理及全部外部依赖测试。

#### 6.11 设计总结

V1 主要解决任务异步执行、状态持久化和异常恢复问题。

V2.1 在此基础上进一步解决阶段级恢复、重复计算、
历史结果有效性以及执行实例之间的数据覆盖问题。

核心机制包括：

- 阶段级状态机
- 数据库 CAS 条件更新
- 执行版本控制
- 阶段尝试 ID
- 输入指纹
- 阶段产物校验
- 数据库事务一致性

当前仍然使用 MySQL 持久化任务及定时轮询调度，
尚未引入消息队列。

### 7. 基于 RocketMQ 与 Transactional Outbox 的可靠任务调度（V2.2）

#### 7.1 引入消息队列的原因

在 V1 和 V2.1 中，项目使用 MySQL 持久化任务状态，
通过 Spring Task 定时扫描等待执行的任务，并交由线程池执行。

这种方案能够满足基础异步处理和异常恢复需求，
但随着任务数量增加，也存在一定的局限性：

- 调度器需要持续轮询数据库。
- 任务派发与数据库扫描机制存在较强的关联。
- 消息传递和业务执行需要自行设计恢复机制。
- 后续扩展任务调度能力存在一定成本。

因此，在 V2.2 中引入 RocketMQ 作为可选的任务派发组件。

本次改造并未重新实现视频分析流程，
而是在 V2.1 的可靠执行机制之上增加消息驱动调度。

MySQL 仍然是任务状态和执行权的最终数据来源，
RocketMQ 主要负责传递任务执行通知。

#### 7.2 Transactional Outbox 架构设计

引入消息队列后，需要解决数据库事务与消息发送之间的一致性问题。

例如，数据库任务创建成功，但 RocketMQ 消息发送失败，
可能导致任务长期处于等待执行状态。

反过来，如果消息发送成功，但数据库事务回滚，
消费者也可能收到一个实际不存在的任务。

由于普通 MySQL 本地事务无法直接覆盖 RocketMQ 消息发送操作，
项目采用 Transactional Outbox（本地消息表）方案。

整体架构如下：

```mermaid
flowchart TD
    A[用户提交或恢复任务] --> B[MySQL 本地事务]
    B --> C[主任务及必要的阶段记录]
    B --> D[Outbox 消息记录]
    D --> E[Outbox Publisher]
    E --> F[RocketMQ Broker]
    F --> G[Message Listener]
    G --> H[版本化 CAS 任务抢占]
    H --> I[AnalysisTaskWorker]
    I --> J[FFmpeg]
    J --> K[ASR]
    K --> L[LLM]
    L --> M[更新任务及阶段结果]
```

在同一个数据库事务中完成业务数据变更与 Outbox 消息写入。

事务提交之后，由独立的 Publisher 扫描 Outbox 并发送消息。

目前以下四种业务场景均接入 Outbox：

- 用户首次提交分析任务。
- 用户主动重试失败任务。
- 运行期间超时任务恢复。
- 应用启动时中断任务恢复。

Outbox 服务使用 Propagation.MANDATORY，
要求调用方已经存在数据库事务，避免脱离业务事务单独创建消息。

#### 7.3 Outbox 消息状态机

通过 Flyway V8 迁移新增 analysis_task_outbox 表。

消息状态独立于分析任务状态，主要包括：

| 状态    | 编码 | 含义                   |
| ------- | ---- | ---------------------- |
| WAITING | 0    | 等待发送               |
| SENDING | 1    | 正在发送               |
| SENT    | 2    | 已获得发送成功确认     |
| DEAD    | 3    | 已耗尽自动发送尝试次数 |

状态转换如下：

```mermaid
stateDiagram-v2
    [*] --> WAITING
    WAITING --> SENDING: CAS 抢占
    SENDING --> SENT: SEND_OK
    SENDING --> WAITING: 发送失败或租约过期，仍可重试
    SENDING --> DEAD: 达到发送次数上限
    DEAD --> WAITING: 受控人工重投
    SENT --> WAITING: 任务长期未领取，受控人工重投
```

消息表通过联合唯一索引：

```sql
CREATE UNIQUE INDEX uk_task_execution_version
ON analysis_task_outbox(task_id, expected_execution_version);
```

限制同一个任务、同一个入队版本最多存在一条 Outbox 记录。

SENT 仅表示获得 Broker 发送成功确认，
不代表消费者已经执行任务，也不代表视频分析成功。

#### 7.4 消息抢占、发送令牌与租约机制

Publisher 首先查询满足发送条件的消息，
然后通过数据库 CAS 条件更新获取消息发送权。

抢占成功后：

1. 将消息状态修改为 SENDING。
2. 增加 send_attempt_count。
3. 生成本次发送尝试对应的 send_token。
4. 设置 lease_expire_time。

发送令牌用于区分同一条消息的不同发送尝试。

消息发送成功、失败重试、标记 DEAD 等操作，
均需要校验消息状态及 send_token，
防止已经失去发送权的 Publisher 修改新的发送尝试。

租约用于处理 Publisher 在发送期间异常退出、
发送结果未知或数据库确认操作失败等场景。

当租约过期后，系统根据当前发送尝试次数决定重新入队或标记 DEAD。

当前主要配置如下：

| 配置                     | 默认值    |
| ------------------------ | --------- |
| 单次扫描消息数量         | 20        |
| 最大 Outbox 发送尝试次数 | 5         |
| 发送租约                 | 30 秒     |
| 失败重试延迟             | 10 秒     |
| Publisher 扫描延迟       | 1 秒      |
| 租约恢复扫描延迟         | 10 秒     |
| Producer 同步发送超时    | 3000 毫秒 |

项目关闭 RocketMQ Java Client 的同步发送自动重试，
由 Outbox 统一管理发送尝试预算及重试时间。

需要注意，发送尝试次数在抢占消息时增加，
并不等同于 Broker 实际收到的消息数量。

#### 7.5 消费幂等性与执行版本控制

由于消息发送结果可能存在不确定性，
系统不能假设每一条消息只会被消费一次。

分析任务消息包含以下字段：

| 字段                     | 作用                       |
| ------------------------ | -------------------------- |
| eventId                  | Outbox 消息唯一标识        |
| taskId                   | 分析任务 ID                |
| expectedExecutionVersion | 消息对应的预期任务执行版本 |
| schemaVersion            | 消息结构版本               |

消费者收到消息后，首先校验消息结构，
然后调用 AnalysisTaskWorker 的消息执行入口。

任务领取使用带有预期执行版本的 CAS 条件更新：

```sql
UPDATE analysis_task
SET status = 1,
    start_time = NOW(),
    finish_time = NULL,
    execution_version = execution_version + 1
WHERE id = #{taskId}
  AND status = 0
  AND execution_version = #{expectedExecutionVersion};
```

因此，只有当前处于 QUEUED 状态且执行版本匹配的任务，
才能被成功领取。

对于重复投递或延迟到达的历史消息，
如果任务版本已经变化，则不能再次领取任务。

消费者根据 Worker 返回结果决定消费确认方式：

| Worker 返回结果 | 消费结果        |
| --------------- | --------------- |
| ACCEPTED        | CONSUME_SUCCESS |
| OBSOLETE        | CONSUME_SUCCESS |
| RETRY_LATER     | RECONSUME_LATER |

其中 ACCEPTED 表示任务已经被成功领取，
后续业务结果由数据库任务状态机管理，
不代表视频分析一定成功。

该机制实现业务层面的幂等处理和旧版本隔离，
但不提供消息系统层面的 Exactly Once 保证。

#### 7.6 缺失消息补偿与异常消息治理

为了处理历史等待任务、调度数据异常以及发送次数耗尽等场景，
项目增加了 Outbox 补偿与巡检机制。

**缺失消息补偿：**

定期查询处于 QUEUED 状态，
但缺少当前执行版本对应 Outbox 记录的任务，
并补建相应消息。

联合唯一索引用于约束重复消息记录。

**异常消息巡检：**

定期检查以下情况：

- 当前任务仍处于 QUEUED，但对应 Outbox 已经 DEAD。
- 当前任务仍处于 QUEUED，但对应 Outbox 已经 SENT 超过 30 分钟。

异常巡检主要负责记录告警信息，
不会无条件重置发送次数或自动无限重投。

对于需要重新派发的异常消息，
系统支持在校验任务状态、执行版本和原消息状态后，
由运维人员受控恢复原 Outbox 记录。

当前人工重投主要通过受控数据库操作完成，
尚未提供独立的运维管理界面和完整审计机制。

#### 7.7 双调度模式

V2.2 保留原有数据库扫描调度方式。

系统支持两种调度模式：

| 模式     | 任务派发方式               | 是否依赖 RocketMQ |
| -------- | -------------------------- | ----------------- |
| database | MySQL 定时扫描及线程池     | 否                |
| rocketmq | Outbox + RocketMQ Consumer | 是                |

数据库调度入口和 MQ 调度入口最终复用同一个业务执行方法。

因此，无论采用哪种调度方式，
V2.1 的阶段级状态机、执行版本控制、
attempt_id、输入指纹和历史产物复用机制均继续生效。

系统通过条件装配和启动配置校验控制调度模式，
避免数据库调度与 MQ 业务派发同时开启。

默认使用 database 模式，以兼容原有部署方式。

#### 7.8 测试与验证

V2.2 使用 JUnit、Mockito、真实 MySQL 集成测试
以及本地 RocketMQ 环境进行验证。

主要测试场景包括：

- 主任务与 Outbox 消息事务一致性。
- 用户重复提交与消息唯一性约束。
- 主动重试、超时恢复和启动恢复时创建调度消息。
- Outbox 消息抢占及发送令牌隔离。
- 消息发送失败后的有限重试。
- 发送租约过期恢复。
- 历史消息与重复消息的消费幂等性。
- 根据执行版本领取任务时的并发竞争。
- QUEUED 任务缺失消息补偿。
- 异常消息巡检与受控重投。
- 本地 RocketMQ 正常业务链路。
- Broker 停机后的异常消息处理及人工恢复。

核心自动化测试及上述真实 MQ 场景已完成本地验证。

部分依赖真实账号、预存媒体文件和对象存储数据的旧测试，
作为按需执行的冒烟测试保留。

目前尚未完成多实例部署、集群级故障转移、
生产环境压力测试及全面的外部依赖故障验证。

#### 7.9 设计总结

V2.2 的核心目标是增加可靠的消息驱动任务调度，
而不是替换 V2.1 已有的可靠业务执行机制。

本次版本主要解决：

- 数据库业务事务与消息记录的一致性。
- 消息发送异常及发送结果未知后的恢复。
- 重复投递与历史消息的业务幂等处理。
- 数据库调度与消息队列调度的兼容。
- 等待任务缺失消息及异常调度消息的治理。

当前系统以单应用实例和单 Broker 部署为主要验证场景。

由于采用有限自动重试与人工异常治理机制，
不能将当前实现描述为无条件保证消息最终送达、
Exactly Once 或完整的生产级高可用架构。

### 8. 基于 ASR 与 OCR 的视频多模态上下文分析（V2.3）

#### 8.1 原有方案及其局限性

V2.2 主要通过提取视频音频、调用 ASR 服务获取转录文本，
再将文本交给大语言模型进行内容分析。

该方案无法有效利用视频中的画面信息。

例如，在编程教学视频中，讲解者可能没有逐字朗读屏幕上的代码、
数据库语句或 PPT 内容，导致仅依赖语音转录无法完整理解视频内容。

V2.3 引入分段 ASR、视频抽帧及 OCR 文字识别，
通过时间轴将两种来源的文本融合为统一的视频上下文。

#### 8.2 视频上下文分析架构

```mermaid
flowchart TD
    A[原始视频] --> B[FFmpeg 音频提取]
    A --> C[FFmpeg 视频抽帧]

    B --> D[分段 ASR]
    C --> E[多帧 OCR]

    D --> F[TranscriptDocument]
    E --> G[OCRDocument]

    F --> H[时间轴上下文融合]
    G --> H

    H --> I[上下文格式化]
    I --> J[LLM 内容分析]
    J --> K[结构化摘要]
```

上述流程描述各组件之间的数据依赖关系。
当前 Worker 仍采用阶段顺序执行方式，尚未实现 ASR 与 OCR 并行执行。

#### 8.3 分段 ASR 与结构化转录

原有 ASR 方案直接返回完整的语音文本，缺少时间信息。

V2.3 使用 FFmpeg 对音频进行分段，
默认每段时长为 30 秒，并根据实际切分结果记录起止时间。

每个转录片段包含：

- index：片段序号。
- startMs：开始时间。
- endMs：结束时间。
- text：语音识别文本。

多个转录片段共同组成 TranscriptDocument，
以 JSON 格式保存至 MinIO。

通过独立的 TranscriptArtifactReader 统一读取转录产物，
兼容历史纯文本产物与新版结构化 JSON 产物。

当前时间戳属于分段级时间戳，不代表逐字或逐词识别时间戳。

#### 8.4 视频抽帧与 OCR 识别

系统通过 FFmpeg 按时间间隔提取视频帧，
默认每隔约 5 秒选择一帧。

使用 showinfo 获取实际帧时间戳，
避免直接通过帧序号推算时间所产生的误差。

OCR 服务将 JPEG 图片编码为 Base64，
通过 SiliconFlow 调用 DeepSeek-OCR 模型进行文字识别。

识别结果由 OCRDocument 保存，每帧包含：

- index：帧序号。
- timestampMs：帧对应的视频时间。
- text：画面识别文本。

没有文字的画面允许返回空字符串，不视为识别失败。

OCR 结构化产物以 JSON 格式保存至 MinIO。

#### 8.5 音视频时间轴统一

部分视频的音轨和画面并不同时开始。

如果直接将原始音轨提取为 WAV 文件，
可能丢失音轨相对于视频的初始时间偏移，
导致 ASR 与 OCR 的时间轴无法正确对应。

为解决这一问题，音频提取阶段增加时间轴处理：

```text
-af aresample=16000:async=1:first_pts=0
```

通过音频重采样及时间戳处理，在已验证的常见音轨延迟场景中，
保留音频相对于视频时间原点的初始偏移。

同时升级音频提取流水线版本及 ASR 输入指纹，
避免错误复用旧版本生成的音频和转录产物。

#### 8.6 视频上下文融合

VideoContextService 根据 ASR 片段起止时间
与 OCR 帧时间戳建立对应关系。

采用左闭右开的时间区间：

```text
[startMs, endMs)
```

将位于区间内的 OCR 帧归入对应 ASR 片段。

对于没有对应语音片段的 OCR 帧，
保留为独立的视频上下文片段。

通过有序遍历 ASR 片段和 OCR 帧，
避免对每个语音片段重复扫描全部 OCR 数据。

VideoContextFormatter 将融合结果转换为带时间戳的文本，
区分语音内容与画面文字，并对同一片段中的重复文字进行合并。

#### 8.7 四阶段任务执行架构

V2.3 将原有三个执行阶段扩展为四个阶段：

| 阶段             | 阶段编码 | 输入            | 输出               | 存储位置 |
| ---------------- | -------- | --------------- | ------------------ | -------- |
| AUDIO_EXTRACTION | 1        | 原始视频        | WAV                | MinIO    |
| ASR              | 2        | WAV             | TranscriptDocument | MinIO    |
| OCR              | 4        | 原始视频        | OCRDocument        | MinIO    |
| LLM_ANALYSIS     | 3        | ASR 与 OCR 产物 | VideoSummary       | MySQL    |

保留已有阶段编码，新增 OCR 阶段编码 4。

继续使用 V2.1 的阶段级检查点、执行版本、
attemptId、输入指纹及产物校验机制。

V2.2 的数据库调度和 RocketMQ 调度机制保持不变。

#### 8.8 阶段依赖与历史结果复用

音频提取与 OCR 均依赖原始视频，
ASR 依赖音频提取阶段的输出，
LLM 同时依赖 ASR 与 OCR 的输出。

| 阶段     | 主要输入指纹依据                                       |
| -------- | ------------------------------------------------------ |
| 音频提取 | 视频哈希、FFmpeg 版本、音频处理参数                    |
| ASR      | WAV 哈希、ASR 模型、分段配置、时间轴版本               |
| OCR      | 视频哈希、OCR 模型、抽帧配置、提示词版本               |
| LLM      | ASR 产物哈希、OCR 产物哈希、LLM 模型、融合与格式化版本 |

输入指纹发生变化时，相关历史产物将失去复用资格。

如果仅调整 OCR 模型或抽帧配置，
音频提取和 ASR 的历史产物仍有机会复用，
无需将整个任务无条件重新执行。

#### 8.9 数据库迁移与历史兼容

新增以下 Flyway 迁移：

- V9：扩展子阶段编码约束，为未成功的历史任务补充 OCR 阶段。
- V10：扩展主任务执行阶段约束，增加 OCR_RECOGNIZING。

通过追加迁移脚本而不是修改历史迁移，
保证数据库结构的可追溯性。

#### 8.10 系统限制

当前版本主要面向短视频内容分析。

| 限制项           | 当前配置   |
| ---------------- | ---------- |
| ASR 分段时长     | 30 秒      |
| OCR 抽帧间隔     | 5 秒       |
| OCR 最大处理帧数 | 120 帧     |
| LLM 最大输入长度 | 10000 字符 |
| 任务超时恢复阈值 | 10 分钟    |

超过 LLM 输入长度限制时，直接返回业务异常，
避免静默截断视频内容造成不完整的分析结果。

当前尚未实现长视频分块总结、动态抽帧、任务心跳、
ASR 与 OCR 并行执行等优化机制。

同时，当前方案主要利用语音及画面文字，
尚不具备对任意画面语义、人物行为和场景变化的完整理解能力。

#### 8.11 测试与设计总结

本次改造覆盖以下测试场景：

- FFmpeg 音频切分、视频抽帧和时间轴对齐。
- ASR 与 OCR 文档结构校验。
- OCR 服务调用及异常处理。
- ASR 与 OCR 时间区间融合。
- 视频上下文格式化。
- 四阶段任务执行与历史结果复用。
- 执行权丢失与事务一致性。
- 数据库迁移及系统回归。

V2.3 在保留原有可靠任务执行架构的基础上，
将单一语音文本分析扩展为结合时间信息、
语音信息与画面文字信息的视频上下文分析。

本次版本主要关注 AI 应用与后端工程架构的结合，
而不是训练或改进底层 AI 模型。

### 9. 当前方案的局限性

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

**5. 消息调度仍然存在数据库访问开销**

V2.2 通过 RocketMQ 实现任务派发，但 Outbox Publisher、
租约恢复和异常补偿仍然需要访问数据库。

当前数据库轮询开销并未完全消除，
尚未通过压力测试量化两种调度模式的吞吐量和数据库负载差异。

**6. 对象存储与数据库之间不存在统一事务**

阶段产物上传至 MinIO 后，需要将对象元数据写入 MySQL。
如果数据库提交失败，可能产生未被引用的孤儿对象。

后续需要设计基于数据库引用检查与保留期限的对象清理机制。

**7. 阶段产物校验的深度有限**

当前主要依赖对象大小及 SHA-256 元数据进行一致性校验，
尚未实现对对象实际内容的定期重新计算与完整性审计。

**8. 测试环境及外部依赖隔离仍需完善**

项目已引入独立 MySQL 回归测试数据库，
并结合 Mockito 与数据库集成测试验证核心业务逻辑。

部分真实外部服务测试仍依赖有效凭据、
本地媒体文件或预先准备的业务数据。

后续需要进一步完善自动化测试数据构造、
外部服务隔离以及 CI 测试环境。