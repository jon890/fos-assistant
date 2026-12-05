package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.agent.application.port.AgentRunningExecutions;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 실행 기록과 원격 종료를 기다리는 run 으로 에이전트에 끝나지 않은 실행이 있는지 답한다. */
@Service
@RequiredArgsConstructor
public class AgentRunningExecutionLookup implements AgentRunningExecutions {

    private final AgentExecutionRepository executions;
    private final UserExecutionLimiter limiter;


    @Override
    public boolean anyRunning(Long agentId, String profile) {
        return executions.existsByAgentIdAndStatus(agentId, ExecutionStatus.RUNNING) || limiter.holdsUnconfirmedRunOn(profile);
    }
}
