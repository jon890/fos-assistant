package com.bifos.assistant.orchestration.subtask.application.port;

import java.time.Instant;

/** 하위 작업이 한 결제 가운데 결과를 확인하지 못한 것이 있는지 읽는 포트다. 구현은 {@code connector.payment} 다. */
public interface UnconfirmedPayments {

    /**
     * {@code since} 뒤의 결제 가운데 됐는지 모른 채 닫힌 것이 있는가. 참이면 실행이 답을 냈어도 하위 작업을 성공으로 끝내지 않고, 두 번 결제하지 않게 다시 하지도 않는다. 결제되지
     * 않은 것을 확인한 결제는 세지 않는다.
     */
    boolean unconfirmed(Long subtaskId, Instant since);
}
