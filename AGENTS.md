# EMVideo-AI 项目指引

## 项目与代码入口

EMVideo-AI 是一个视频分析平台。后端使用 Java 21、Spring Boot 3.5、Spring Security/JJWT、MyBatis-Plus、MySQL 8、Flyway 和 MinIO，使用 FFmpeg/ffprobe 处理媒体，通过硅基流 ASR 和 LangChain4j 调用语言模型。前端使用 Vue 3、TypeScript、Vite、Pinia、Vue Router、Axios 和 Element Plus。依赖版本以 `pom.xml` 和 `frontend/package.json` 为准。

- 后端位于 `src/main/java/com/hyya/emvideoai/`。`controller/` 定义 HTTP 接口，`service/impl/` 实现业务，`mapper/` 管理 SQL，`domain/{dto,vo,pojo}/` 分别存放数据传输对象、响应对象和持久化实体。`config/`、`security/` 管理配置和鉴权，`scheduler/`、`support/`、`task/` 承载异步执行、事务与恢复，`infrastructure/` 封装媒体工具和进程调用。
- 配置和 Flyway SQL 在 `src/main/resources/`，后端测试在 `src/test/java/com/hyya/emvideoai/`。本地 MySQL 和 MinIO 的服务定义在 `docker-compose.yaml`。
- 前端位于 `frontend/`。`src/{views,layouts,components}/` 组织页面，`src/{api,types}/` 管理请求和数据类型，`src/{router,stores,styles}/` 管理路由、会话与全局样式。前端任务同时阅读 [前端指引](frontend/AGENTS.md)。

## 核心业务

- 注册后通过登录获取 JWT，受保护接口使用 `Authorization: Bearer <token>`。`WebMvcConfig` 为项目 Controller 统一添加 `/api`，认证、媒体和任务的入口分别是 `AuthController`、`MediaController`、`AnalysisTaskController`。接口定义也可在本地运行后通过 `/swagger-ui.html` 查看。
- 上传按用户和文件哈希去重，ffprobe 校验媒体元数据，文件存入 MinIO。播放和删除时校验媒体归属，播放按需获取限时签名 URL。删除会先检查活动任务，再进入 `DELETING`，清理对象及数据库记录，未完成的删除可由定时任务恢复。
- 对可用媒体提交分析后返回任务 ID。调度器从 MySQL 读取待处理任务，Worker 领取后提取音频、执行 ASR，再生成摘要、关键词和知识点。已有有效转录时可直接进入总结。调用方通过任务详情读取进度和结果，按后端返回的 `retryable` 判断能否重试。

## 开发规则

1. 修改前查看 `git status --short`，读取相关目录下的指引、当前源码、配置和测试，沿调用链确认行为。保留其他会话已有的改动，发现同一文件有重叠修改时先协调范围。
2. 接入接口前核对 Controller、DTO、VO、`Result`、`PageResult` 和相关测试，确认 HTTP 方法、参数位置、字段类型、空值、状态和错误码。涉及权限、写入或并发时继续追到 Service、Mapper 和迁移 SQL。未确认的内容标记“待核验”，禁止猜测接口或字段。
3. 前端、部署和 README 任务遵守现有后端契约。涉及稳定后端业务、数据库约束或接口契约的改动须获得明确授权。复用现有实现，保持改动聚焦，遵循现有代码风格和类型约束，新增注释使用中文。
4. 禁止提交密码、密钥、Token、真实 `.env`、构建产物（如 `target/`、`frontend/dist/`）和媒体临时文件。日志、文档和示例禁止暴露真实凭据或签名 URL。只有获得明确授权才可执行 `git commit` 或 `git push`。
5. 按改动范围执行类型检查、构建和相关测试，必要时验证正常调用入口。交付时列出实际执行的命令、结果和未验证项。文档改动核对路径和命令，并用 `git --no-pager diff` 检查范围。

## 开发与验证命令

后端在仓库根目录执行。以下为 PowerShell 命令，Unix 使用 `./mvnw`。

| 用途 | 命令 |
| --- | --- |
| 校验 Compose 配置 | `docker compose config --quiet` |
| 启动本地依赖 | `docker compose up -d mysql minio` |
| 启动后端（默认 8080） | `./mvnw.cmd -B spring-boot:run` |
| 打包 | `./mvnw.cmd -B -DskipTests package` |
| 定向测试示例 | `./mvnw.cmd -B '-Dtest=JwtTokenServiceTest' test` |
| 全量测试 | `./mvnw.cmd -B test` |

- 启动前按 `application.yaml` 给 Spring Boot 进程提供数据库、MinIO、`JWT_SECRET` 和 `SILICONFLOW_API_KEY` 配置。JWT 密钥须为标准 Base64，解码后至少 32 字节。核对 MySQL 连接账号与 Compose 初始化账号是否匹配，准备 MinIO 桶，并确保 `ffmpeg` 和 `ffprobe` 在 `PATH` 中。Compose 的 `.env` 用于 Compose 插值，单独启动 Maven 时须向其进程提供配置。
- 全量测试前查明用例依赖的 MySQL、MinIO、模型服务和本地媒体样本，数据库及存储使用隔离环境。使用 `AnalysisTaskTestDatabase` 的用例要求设置 `EMVIDEO_QUERY_TEST_MYSQL_URL`、`EMVIDEO_QUERY_TEST_MYSQL_USER`、`EMVIDEO_QUERY_TEST_MYSQL_PASSWORD`，并使用 `127.0.0.1` 的非 3306 端口及 `emvideo_query_test` 或符合源码规则的后缀库。`application-test.yaml` 关闭定时调度，启动恢复是否启用还要查看测试上下文。
- 前端在 `frontend/` 执行，Node.js 按 `package.json` 的 `engines`（20.19+ 的 20.x 或 22.12+）。安装依赖用 `npm ci`，开发用 `npm run dev`，类型检查用 `npm run type-check`，构建用 `npm run build`，预览用 `npm run preview`。当前没有 `npm test` 脚本，涉及页面行为时按任务范围做浏览器联调。

## 设计文档与源码入口

[架构文档](docs/architecture.md)和[设计决策](docs/design-decisions.md)当前为空。阅读下表中的源码和关联测试确认设计。

| 主题 | 阅读入口（Java 路径相对于 `src/main/java/com/hyya/emvideoai/`） |
| --- | --- |
| 任务状态机 | `enums/AnalysisTaskStatus.java`（`QUEUED → RUNNING → SUCCESS/FAILED`）、`enums/AnalysisTaskStage.java`、`service/impl/AnalysisTaskServiceImpl.java`、`mapper/AnalysisTaskMapper.java`。核对手动重试和自动恢复的回队条件。 |
| JWT 与会话 | `config/SecurityConfig.java`、`security/JwtAuthenticationFilter.java`、`security/JwtTokenService.java`、`service/impl/AuthServiceImpl.java` 和 [前端会话说明](frontend/README.md#会话边界)。 |
| 异步执行与恢复 | `scheduler/AnalysisTaskScheduler.java`、`scheduler/AnalysisTaskWorker.java`、`scheduler/AnalysisTaskRecoveryRunner.java`、`support/AnalysisTaskRecoveryService.java`、`config/AnalysisExecutorConfig.java`。启动恢复结束后开放调度，线程池为 3 个线程且无等待队列。 |
| 并发与数据一致性 | `mapper/MediaMapper.java` 的媒体行锁，`support/MediaDeletionTransactionService.java` 的删除事务，`support/AnalysisTaskTransactionService.java` 的任务领取，`mapper/AnalysisTaskMapper.java` 的状态及 `execution_version` 条件更新，`support/AnalysisTaskExecutionRegistry.java` 的进程内登记，以及 `src/main/resources/db/migration/` 下 V3–V5 的约束与字段。 |

**待核验的内容**包括生产部署拓扑、反向代理或 CI 的实际配置，以及多实例共享数据库时的任务恢复行为。当前 Compose 只定义本地基础服务，部署或扩容前需要查证目标环境和启动恢复逻辑。
