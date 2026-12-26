package com.bifos.assistant.chat.modelchoice.application.port;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;

/** 정한 모델로 실행 줄을 만든다. 에이전트를 잠근 채 불린다. */
@FunctionalInterface
public interface ModelRunBegin<T> {

    /** @param scope 이 실행이 하루 한도의 어느 쪽에 드는지. 실행 줄에 그대로 적는다 */
    T begin(Agent agent, ResolvedModelTier resolved, QuotaScope scope);
}
