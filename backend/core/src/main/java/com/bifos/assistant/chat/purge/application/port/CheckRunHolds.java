package com.bifos.assistant.chat.purge.application.port;

/**
 * 점검 자리를 아직 지우면 안 되는지 답하는 경계다(ADR-20261203 / check-run-spot). 승인과 넘기기를 갖는 {@code connector} 가 구현한다.
 */
public interface CheckRunHolds {

    /** 그 대화에 열린 승인, 다음 turn 으로 아직 전하지 않은 끝난 승인, 닫지 않은 넘기기 가운데 하나라도 있으면 참이다. */
    boolean holds(Long conversationId);
}
