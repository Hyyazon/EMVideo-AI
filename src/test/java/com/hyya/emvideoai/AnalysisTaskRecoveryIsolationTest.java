package com.hyya.emvideoai;

import com.hyya.emvideoai.support.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;

import static org.junit.jupiter.api.Assertions.assertFalse;

class AnalysisTaskRecoveryIsolationTest {

    @Test
    void shouldContinueRecoveryWhenOneTaskFails() {

        // 模拟 Mapper
        AnalysisTaskMapper mapper =
                mock(AnalysisTaskMapper.class);

        // 使用真实的本地执行记录组件
        AnalysisTaskExecutionRegistry registry =
                new AnalysisTaskExecutionRegistry();

        AnalysisSchedulerState schedulerState =
                new AnalysisSchedulerState();

        schedulerState.markReady();

        AnalysisTaskOutboxService outboxService =
                mock(AnalysisTaskOutboxService.class);

        AnalysisTaskRecoveryTransactionService transactionService =
                new AnalysisTaskRecoveryTransactionService(
                        mapper,
                        outboxService
                );

        AnalysisTaskRecoveryService recoveryService =
                new AnalysisTaskRecoveryService(
                        mapper,
                        registry,
                        schedulerState,
                        transactionService
                );

        // 1. 创建三个超时任务
        AnalysisTask task1 = createTask(1001L);
        AnalysisTask task2 = createTask(1002L);
        AnalysisTask task3 = createTask(1003L);

        when(mapper.selectTimeoutTasks(10))
                .thenReturn(List.of(task1, task2, task3));

        // 2. 第一个任务恢复成功
        when(mapper.recoverTimeoutTask(
                eq(1001L),
                eq(1),
                eq(10),
                eq(1)
        )).thenReturn(1);

        // 3. 第二个任务发生数据库异常
        when(mapper.recoverTimeoutTask(
                eq(1002L),
                eq(1),
                eq(10),
                eq(1)
        )).thenThrow(
                new RuntimeException("模拟数据库异常")
        );

        // 4. 第三个任务恢复成功
        when(mapper.recoverTimeoutTask(
                eq(1003L),
                eq(1),
                eq(10),
                eq(1)
        )).thenReturn(1);

        // 5. 执行扫描，异常不应该向外传播
        assertDoesNotThrow(
                recoveryService::recoverTimeoutTasks
        );

        // 6. 验证三个任务都尝试过恢复
        for (Long taskId : List.of(1001L, 1002L, 1003L)) {

            verify(mapper, times(1))
                    .recoverTimeoutTask(
                            eq(taskId),
                            eq(1),
                            eq(10),
                            eq(1)
                    );

            // 验证本地执行记录均已清除
            assertFalse(registry.isExecuting(taskId));
        }

        // 第一个任务恢复成功，创建派发事件
        verify(outboxService, times(1))
                .createDispatchEvent(1001L, 2);

        // 第二个任务恢复失败，不创建派发事件
        verify(outboxService, never())
                .createDispatchEvent(eq(1002L), anyInt());

        // 第三个任务不受第二个任务影响
        verify(outboxService, times(1))
                .createDispatchEvent(1003L, 2);


    }

    private AnalysisTask createTask(Long taskId) {

        AnalysisTask task = new AnalysisTask();

        task.setId(taskId);
        task.setStatus(1);
        task.setRecoveryCount(0);
        task.setExecutionVersion(1);

        return task;
    }
}
