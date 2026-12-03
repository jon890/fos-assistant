package com.bifos.assistant.agent.application.port;

import com.bifos.assistant.agent.domain.Agent;
import java.util.function.Supplier;

/** 개인 구독 사본을 바꾸는 작업과 실행 시작이 쓰는 에이전트 잠금이다. */
public interface AgentProfileCredentials {

    /** 트랜잭션 밖에서 잠금을 잡고 작업한다. */
    <T> T locked(Long agentId, Supplier<T> work);


    /** 같은 잠금 안에서 도는 실행이 없는지 확인하고 그 profile 의 사본을 지운다. */
    void clearWhileIdle(Agent agent);
}
