package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskOutbox;
import com.hyya.emvideoai.enums.AnalysisTaskStage;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskOutboxMapper;
import org.junit.jupiter.api.*;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        classes = AnalysisTaskOutboxMapperTest.TestConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "app.scheduling.enabled=false"
)
@ActiveProfiles("test")
class AnalysisTaskOutboxMapperTest {



    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan(basePackageClasses = AnalysisTaskMapper.class)
    static class TestConfiguration {
    }

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        AnalysisTaskTestDatabase.configure(registry);
    }

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private AnalysisTaskOutboxMapper outboxMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long taskId;
    private Long eventId;

    @BeforeEach
    void setUp() {

        AnalysisTask task = new AnalysisTask();

        task.setMediaId(
                ThreadLocalRandom.current().nextLong(
                        900_000_000_000L,
                        1_000_000_000_000L
                )
        );

        task.setUserId(900000000000L);
        task.setStatus(AnalysisTaskStatus.QUEUED.getCode());
        task.setStage(AnalysisTaskStage.PENDING.getCode());
        task.setRetryCount(0);
        task.setRecoveryCount(0);
        task.setExecutionVersion(0);
        task.setAsrModel("test-asr");
        task.setLlmModel("test-llm");

        assertEquals(1, analysisTaskMapper.insert(task));

        taskId = task.getId();

        AnalysisTaskOutbox event = new AnalysisTaskOutbox();

        event.setTaskId(taskId);
        event.setExpectedExecutionVersion(0);
        event.setStatus(0);
        event.setSendAttemptCount(0);

        assertEquals(1, outboxMapper.insert(event));

        eventId = event.getId();
    }

    @AfterEach
    void cleanUp() {

        if (taskId != null) {
            analysisTaskMapper.deleteById(taskId);
        }
    }

    @Test
    void shouldSelectPendingEvents() {

        var events = outboxMapper.selectPendingEvents(100, 3);

        assertTrue(
                events.stream()
                        .anyMatch(event ->
                                eventId.equals(event.getId()))
        );
    }

    @Test
    void shouldNotSelectFutureEvents() {

        // 1. 将消息的下一次发送时间设置为一小时后
        jdbcTemplate.update("""
        UPDATE analysis_task_outbox
        SET next_send_time = DATE_ADD(NOW(), INTERVAL 1 HOUR)
        WHERE id = ?
        """, eventId);

        // 2. 查询当前可以发送的消息
        var events = outboxMapper.selectPendingEvents(100, 3);

        // 3. 验证查询结果不包含当前消息
        assertFalse(
                events.stream()
                        .anyMatch(event ->
                                eventId.equals(event.getId()))
        );
    }

    @Test
    void shouldAllowOnlyOneConcurrentClaim() throws Exception {

        // 1. 创建线程池和并发屏障
        int threadCount = 10;

        ExecutorService executor =
                Executors.newFixedThreadPool(threadCount);

        CyclicBarrier barrier =
                new CyclicBarrier(threadCount);

        List<Future<String>> futures = new ArrayList<>();

        try {

            // 2. 提交十个并发抢占任务
            for (int i = 0; i < threadCount; i++) {

                futures.add(executor.submit(() -> {

                    String token = UUID.randomUUID().toString();

                    barrier.await(10, TimeUnit.SECONDS);

                    int rows = outboxMapper.claimEvent(
                            eventId,
                            token,
                            30,
                            3
                    );

                    return rows == 1 ? token : null;
                }));
            }

            // 3. 统计成功抢占次数
            int successCount = 0;
            String winnerToken = null;

            for (Future<String> future : futures) {

                String token = future.get(30, TimeUnit.SECONDS);

                if (token != null) {
                    successCount++;
                    winnerToken = token;
                }
            }

            // 4. 验证只能有一个线程抢占成功
            assertEquals(1, successCount);

            // 5. 重新查询数据库
            AnalysisTaskOutbox latest =
                    outboxMapper.selectById(eventId);

            assertNotNull(latest);
            assertEquals(1, latest.getStatus());
            assertEquals(1, latest.getSendAttemptCount());
            assertEquals(winnerToken, latest.getSendToken());
            assertNotNull(latest.getLeaseExpireTime());

        } finally {

            // 6. 释放线程池资源
            executor.shutdownNow();
            executor.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void shouldOnlyAllowOwnerToMarkSent() {

        // 1. 抢占消息发送权
        String token = UUID.randomUUID().toString();

        assertEquals(1, outboxMapper.claimEvent(
                eventId, token, 30, 3
        ));

        // 2. 使用错误令牌提交
        assertEquals(0, outboxMapper.markSent(
                eventId, "wrong-token"
        ));

        // 3. 验证错误令牌没有修改数据库状态
        AnalysisTaskOutbox sending =
                outboxMapper.selectById(eventId);

        assertEquals(1, sending.getStatus());
        assertEquals(token, sending.getSendToken());

        // 4. 使用正确令牌提交
        assertEquals(1, outboxMapper.markSent(
                eventId, token
        ));

        // 5. 验证最终状态
        AnalysisTaskOutbox latest =
                outboxMapper.selectById(eventId);

        assertEquals(2, latest.getStatus());
        assertEquals(1, latest.getSendAttemptCount());
        assertNotNull(latest.getSendTime());
        assertNull(latest.getSendToken());
        assertNull(latest.getLeaseExpireTime());
    }

    @Test
    void shouldScheduleRetryAfterSendFailure() {

        // 1. 第一次抢占
        String token = UUID.randomUUID().toString();

        assertEquals(1, outboxMapper.claimEvent(
                eventId, token, 30, 3
        ));

        // 2. 模拟发送失败
        assertEquals(1, outboxMapper.markRetry(
                eventId,
                token,
                60,
                3,
                "模拟网络异常"
        ));

        // 3. 检查数据库状态
        AnalysisTaskOutbox latest =
                outboxMapper.selectById(eventId);

        assertEquals(0, latest.getStatus());
        assertEquals(1, latest.getSendAttemptCount());
        assertNull(latest.getSendToken());
        assertNull(latest.getLeaseExpireTime());
        assertEquals("模拟网络异常", latest.getLastError());

        // 4. 重试时间未到，不能再次抢占
        assertEquals(0, outboxMapper.claimEvent(
                eventId,
                UUID.randomUUID().toString(),
                30,
                3
        ));

        // 5. 验证数据库中的下一次发送时间
        Integer futureTime = jdbcTemplate.queryForObject("""
        SELECT COUNT(*)
        FROM analysis_task_outbox
        WHERE id = ?
          AND next_send_time > NOW()
        """, Integer.class, eventId);

        assertEquals(1, futureTime);
    }

    @Test
    void shouldMarkDeadWhenAttemptsExhausted() {

        String token = UUID.randomUUID().toString();

        // 1. 抢占消息，仅允许尝试一次
        assertEquals(1, outboxMapper.claimEvent(
                eventId, token, 30, 1
        ));

        // 2. 达到上限后，禁止安排重试
        assertEquals(0, outboxMapper.markRetry(
                eventId,
                token,
                60,
                1,
                "发送失败"
        ));

        // 3. 标记为 DEAD
        assertEquals(1, outboxMapper.markDead(
                eventId,
                token,
                1,
                "发送次数耗尽"
        ));

        // 4. 检查最终状态
        AnalysisTaskOutbox latest =
                outboxMapper.selectById(eventId);

        assertEquals(3, latest.getStatus());
        assertEquals(1, latest.getSendAttemptCount());
        assertNull(latest.getSendToken());
        assertNull(latest.getLeaseExpireTime());
        assertEquals("发送次数耗尽", latest.getLastError());

        // 5. DEAD 消息不能被普通发布流程再次抢占
        assertEquals(0, outboxMapper.claimEvent(
                eventId,
                UUID.randomUUID().toString(),
                30,
                1
        ));
    }

    private void expireEventLease() {

        int rows = jdbcTemplate.update("""
        UPDATE analysis_task_outbox
        SET lease_expire_time =
            DATE_SUB(NOW(), INTERVAL 1 SECOND)
        WHERE id = ?
          AND status = 1
        """, eventId);

        assertEquals(1, rows);
    }

    @Test
    void shouldNotRecoverActiveLease() {

        String token = UUID.randomUUID().toString();

        // 1. 获取发送权，租约为300秒
        assertEquals(1, outboxMapper.claimEvent(
                eventId, token, 300, 3
        ));

        // 2. 不应该出现在过期消息列表
        assertFalse(
                outboxMapper.selectExpiredEvents(100)
                        .stream()
                        .anyMatch(event ->
                                eventId.equals(event.getId()))
        );

        // 3. 强制尝试恢复，也应该失败
        assertEquals(0, outboxMapper.recoverExpiredEvent(
                eventId, token, 3, 10
        ));

        // 4. 验证原有发送权没有受到影响
        AnalysisTaskOutbox latest =
                outboxMapper.selectById(eventId);

        assertEquals(1, latest.getStatus());
        assertEquals(token, latest.getSendToken());
    }

    @Test
    void shouldRecoverExpiredEventToPending() {

        String token = UUID.randomUUID().toString();

        assertEquals(1, outboxMapper.claimEvent(
                eventId, token, 30, 3
        ));

        // 1. 模拟租约过期
        expireEventLease();

        // 2. 验证可以扫描到过期消息
        assertTrue(
                outboxMapper.selectExpiredEvents(100)
                        .stream()
                        .anyMatch(event ->
                                eventId.equals(event.getId()))
        );

        // 3. 使用正确令牌恢复
        assertEquals(1, outboxMapper.recoverExpiredEvent(
                eventId, token, 3, 60
        ));

        // 4. 验证恢复后的状态
        AnalysisTaskOutbox latest =
                outboxMapper.selectById(eventId);

        assertEquals(0, latest.getStatus());
        assertEquals(1, latest.getSendAttemptCount());
        assertNull(latest.getSendToken());
        assertNull(latest.getLeaseExpireTime());
        assertNotNull(latest.getLastError());

        // 5. 重试时间尚未到达，不能立即抢占
        assertEquals(0, outboxMapper.claimEvent(
                eventId,
                UUID.randomUUID().toString(),
                30,
                3
        ));
    }

    @Test
    void shouldMarkExpiredEventDeadWhenAttemptsExhausted() {

        String token = UUID.randomUUID().toString();

        // 1. 最大发送次数设置为1
        assertEquals(1, outboxMapper.claimEvent(
                eventId, token, 30, 1
        ));

        // 2. 模拟租约过期
        expireEventLease();

        // 3. 执行恢复
        assertEquals(1, outboxMapper.recoverExpiredEvent(
                eventId, token, 1, 10
        ));

        // 4. 验证进入DEAD，而不是PENDING
        AnalysisTaskOutbox latest =
                outboxMapper.selectById(eventId);

        assertEquals(3, latest.getStatus());
        assertEquals(1, latest.getSendAttemptCount());
        assertNull(latest.getSendToken());
        assertNull(latest.getLeaseExpireTime());
        assertNotNull(latest.getLastError());
    }

    @Test
    void shouldRejectOldPublisherAfterRecovery() {

        String tokenA = UUID.randomUUID().toString();
        String tokenB = UUID.randomUUID().toString();

        // 1. 发布器A抢占
        assertEquals(1, outboxMapper.claimEvent(
                eventId, tokenA, 30, 3
        ));

        // 2. 模拟租约过期
        expireEventLease();

        // 3. 恢复为PENDING，测试中不设置重试延迟
        assertEquals(1, outboxMapper.recoverExpiredEvent(
                eventId, tokenA, 3, 0
        ));

        // 4. 发布器B重新抢占
        assertEquals(1, outboxMapper.claimEvent(
                eventId, tokenB, 30, 3
        ));

        // 5. 发布器A尝试提交旧结果
        assertEquals(0, outboxMapper.markSent(
                eventId, tokenA
        ));

        assertEquals(0, outboxMapper.markRetry(
                eventId, tokenA, 10, 3, "旧发送异常"
        ));

        // 6. 确认B的发送权没有受到影响
        AnalysisTaskOutbox sending =
                outboxMapper.selectById(eventId);

        assertEquals(1, sending.getStatus());
        assertEquals(2, sending.getSendAttemptCount());
        assertEquals(tokenB, sending.getSendToken());

        // 7. 发布器B合法提交
        assertEquals(1, outboxMapper.markSent(
                eventId, tokenB
        ));

        // 8. 验证最终结果
        AnalysisTaskOutbox latest =
                outboxMapper.selectById(eventId);

        assertEquals(2, latest.getStatus());
        assertEquals(2, latest.getSendAttemptCount());
        assertNull(latest.getSendToken());
    }

}