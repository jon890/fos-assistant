package com.bifos.assistant.connector.action.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;

/** 새 로그인 카드를 띄우는 하위 작업의 상품 카드를, 로그인한 뒤 이어 갈 수 있는 상태로 맞춘다. */
public interface LoginCardChoices {

    /** 로그인 카드를 저장하는 트랜잭션의 첫 일로 부른다. 하위 작업의 실행이 아니거나 맞출 상품 카드가 없으면 아무것도 바꾸지 않는다. */
    void opening(AgentExecution origin);
}
