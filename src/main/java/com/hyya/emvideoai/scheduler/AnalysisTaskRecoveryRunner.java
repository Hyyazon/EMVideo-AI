package com.hyya.emvideoai.scheduler;

import com.hyya.emvideoai.support.AnalysisSchedulerState;
import com.hyya.emvideoai.support.AnalysisTaskRecoveryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AnalysisTaskRecoveryRunner
        implements ApplicationRunner {

    private final AnalysisTaskRecoveryService recoveryService;

    private final AnalysisSchedulerState schedulerState;

    @Override
    public void run(ApplicationArguments args) {

        //  1：记录开始恢复日志
        log.info("开始恢复分析任务");

        // 2：调用恢复服务
        recoveryService.recoverOnStartup();

        // 3：开放调度就绪状态
        schedulerState.markReady();

        // 4：记录启动恢复完成日志
        log.info("分析任务恢复完成");
    }
}