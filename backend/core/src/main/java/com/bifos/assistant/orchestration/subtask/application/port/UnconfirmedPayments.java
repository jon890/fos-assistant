package com.bifos.assistant.orchestration.subtask.application.port;

import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import java.time.Instant;
import java.util.Optional;

/** 하위 작업이 한 결제 가운데 결과를 확인하지 못한 것이 있는지 읽는 포트다. 구현은 {@code connector.payment} 다. */
public interface UnconfirmedPayments {

    /**
     * {@code since} 뒤의 결제 가운데 됐는지 모른 채 닫힌 것이 있는가. 참이면 실행이 답을 냈어도 하위 작업을 성공으로 끝내지 않고, 두 번 결제하지 않게 다시 하지도 않는다. 결제가
     * 여럿이면 하나만 몰라도 참이다. 결제되지 않은 것을 내역으로 확인한 주문서는 세지 않는다. 인증 결제와 마지막 선택은 내역에 없던 것을 확인했어도 결과 모름으로 닫혔으면 센다.
     */
    boolean unconfirmed(Long subtaskId, Instant since);


    /**
     * 결제했을 수 있고 결과를 아직 모르면 비서에게 줄 사실이다. {@code since} 뒤에 결과를 모른 채 닫혔거나 확인하는 중인 결제와, 구매를 고른 뒤 사람에게 넘겼고 주문 내역으로 확인하지 않은
     * 화면을 함께 본다. 없으면 비어 있다.
     */
    Optional<String> unknownPayment(DelegatedSubtask subtask, Instant since);


    /** 할 일로 내려가 사용자가 "지금 하기" 를 눌러야 이어 가는 결제의 종류에 맞는 사실이다. 비서가 제출한 결제와 사람에게 넘긴 주문서의 글이 다르다. 없으면 비어 있다. */
    Optional<String> deferred(Long subtaskId);
}
