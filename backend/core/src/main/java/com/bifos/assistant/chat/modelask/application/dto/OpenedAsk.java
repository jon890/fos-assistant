package com.bifos.assistant.chat.modelask.application.dto;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.usage.execution.domain.AgentExecution;

/**
 * 모델에게 한 번 묻는 실행의 줄을 만든 결과다.
 *
 * @param agent 실행을 돌리는 에이전트
 * @param started 정한 모델과 실행 줄
 * @param session 보낼 session
 * @param failureCode 줄은 만들었지만 보낼 수 없는 까닭. 보낼 수 있으면 null 이다
 * @param cause {@code failureCode} 를 낸 예외. 예외 없이 정한 까닭이면 null 이다
 */
public record OpenedAsk(Agent agent, StartedModelExecution<AgentExecution> started, String session, String failureCode, RuntimeException cause) {

    public AgentExecution execution() {
        return started.execution();
    }


    public ModelChoice choice() {
        return started.model().choice();
    }
}
