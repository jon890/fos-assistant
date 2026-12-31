package com.bifos.assistant.orchestration.subtask.application.port;

import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import java.time.Instant;
import java.util.Optional;

/** 하위 작업이 한 결제 가운데 결과를 확인하지 못한 것이 있는지 읽는 포트다. 구현은 {@code connector.payment} 다. */
public interface UnconfirmedPayments {

    enum Settlement {
        CLEAR,
        REOPENING,
        UNKNOWN
    }


    /**
     * 이번 지시에서 결과 모름으로 닫힌 결제나 읽지 못한 묶음은 재준비보다 우선한다. 다시 실행하면 두 번 결제할 수 있다.
     * 내역에서 결제되지 않았음을 확인한 주문서는 제외한다. 마지막 선택과 인증 결제는 결과 모름으로 닫혔으면 센다.
     */
    Settlement settlement(Long subtaskId, Instant since);


    /**
     * 결제했을 수 있고 결과를 아직 모르면 비서에게 줄 사실이다. {@code since} 뒤에 결과를 모른 채 닫혔거나 확인하는 중인 결제와, 구매를 고른 뒤 사람에게 넘겼고 주문 내역으로 확인하지 않은
     * 화면을 함께 본다. 없으면 비어 있다.
     */
    Optional<String> unknownPayment(DelegatedSubtask subtask, Instant since);


    /** 할 일로 내려가 사용자가 "지금 하기" 를 눌러야 이어 가는 결제의 종류에 맞는 사실이다. 비서가 제출한 결제와 사람에게 넘긴 주문서의 글이 다르다. 없으면 비어 있다. */
    Optional<String> deferred(Long subtaskId);
}
