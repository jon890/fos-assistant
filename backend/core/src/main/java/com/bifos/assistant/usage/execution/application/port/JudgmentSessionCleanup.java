package com.bifos.assistant.usage.execution.application.port;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.usage.execution.domain.AgentExecution;

/** 끝난 판단의 session 과 등록된 하위 session 의 기록을 정리한다. */
public interface JudgmentSessionCleanup {

    void purgeNow(AgentExecution execution, Agent agent);
}
