package com.hyya.emvideoai.support;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 分析任务执行注册表，判断 Worker 是否还在执行
 */

@Component
public class AnalysisTaskExecutionRegistry {

    private final Set<Long> executingTasks =
            ConcurrentHashMap.newKeySet();

    // 注册任务
    public boolean register(Long taskId) {
        return executingTasks.add(taskId);
    }

    // 移除任务
    public void unregister(Long taskId) {
        executingTasks.remove(taskId);
    }

    // 判断任务是否正在执行
    public boolean isExecuting(Long taskId) {
        return executingTasks.contains(taskId);
    }
}