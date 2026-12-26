package com.hyya.emvideoai.support;

import com.hyya.emvideoai.domain.pojo.AnalysisTaskOutbox;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.enums.OutboxStatus;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskOutboxMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisTaskOutboxService {

    private final AnalysisTaskOutboxMapper outboxMapper;

    /**
     * 创建一个调度事件
     * @param taskId 任务ID
     * @param expectedExecutionVersion 预期执行版本
     */
    @Transactional(
            propagation = Propagation.MANDATORY, // 调度者必须存在事务，否则抛出异常
            rollbackFor = Exception.class
    )
    public void createDispatchEvent(
            Long taskId,
            Integer expectedExecutionVersion
    ){
        // 参数校验
        if(taskId == null
                || taskId <= 0
                || expectedExecutionVersion == null
                || expectedExecutionVersion < 0){
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        // 构造调度对象
        AnalysisTaskOutbox outbox = new AnalysisTaskOutbox();
        outbox.setTaskId(taskId);
        outbox.setExpectedExecutionVersion(expectedExecutionVersion);
        outbox.setStatus(OutboxStatus.WAITING.getCode());
        outbox.setSendAttemptCount(0);

        int affectRows = outboxMapper.insert(outbox);
        if(affectRows != 1){
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

    }

}