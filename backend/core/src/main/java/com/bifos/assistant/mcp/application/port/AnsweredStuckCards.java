package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;

/**
 * 이어 갈 승인의 열린 멈춤 카드를 사용자가 그 뒤 대화로 답했으면 답한 것으로 닫는다. 닫으면 그 카드의 사람 차지가 풀려 이어 가는 일이 브라우저 차례를 청할 수
 * 있다(docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」). 넘기기는 {@code connector} 가 갖고 {@code mcp} 가 그 패키지보다
 * 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface AnsweredStuckCards {

    /** 부른 실행의 대화와 하위 작업에서 이어 갈 승인을 고른다. 닫을 카드가 없으면 아무것도 하지 않는다. 던지지 않는다. */
    void close(AgentExecution caller);
}
