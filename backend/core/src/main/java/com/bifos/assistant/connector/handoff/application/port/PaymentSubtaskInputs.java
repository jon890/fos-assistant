package com.bifos.assistant.connector.handoff.application.port;

import com.bifos.assistant.orchestration.subtask.application.dto.SentPayment;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/**
 * 하위 작업의 결제 묶음이 무엇을 기다리는지 읽는 포트다. 구현은 {@code connector.payment} 다(docs/features/connectors/payment-handoff/design.md 의
 * DECISION37). 하위 작업 기다림 판정이 부른다.
 */
public interface PaymentSubtaskInputs {

    /** 그 하위 작업의 진행 중인 결제 묶음 상태다. 묶음이 없으면 빈 값이다. */
    default Optional<State> of(Long subtaskId) {
        return of(subtaskId, null);
    }


    /**
     * {@link #of(Long)} 와 같지만 한 묶음을 이어 가라고 한 것으로 보고 읽는다.
     *
     * @param resuming 할 일의 "지금 하기" 를 누른 것으로 보고 읽을 묶음의 번호. 누르기 전에 바로 시작할 수 있는지 볼 때 준다. 없으면 null 이다
     */
    Optional<State> of(Long subtaskId, Long resuming);


    /** 그 하위 작업에서 비서가 보냈고 결과가 아직 정해지지 않은 결제의 상태다. 사람이 직접 결제하는 주문서는 세지 않는다. */
    SentPayment sentPayment(Long subtaskId);


    /** 제출한 결제의 결과 확인이나 사람이 마치거나 그만둔 주문서를 일반 구매 재시도로 되돌리지 않게 하는 까닭이다. */
    Optional<String> noRetryReason(Long subtaskId, Instant since);


    /** 이번 지시의 결제 결과와 조회 실패를 결과 답에 함께 전한다. */
    Optional<String> failureReason(Long subtaskId, Instant since);


    /** 그 하위 작업이 주문서를 사람에게 넘긴 적이 있는가. */
    boolean handedSheet(Long subtaskId);


    /** {@code since} 뒤에 사람이 끝냄이나 그만둠으로 닫은 주문서 결제의 사실이다. 이어 가는 실행과 결과를 전하는 답이 받는다. */
    Optional<String> endedPayment(Long subtaskId, Instant since);


    /** 그 묶음의 결제를 확인했으면 이어 가는 실행에 줄 글이다. 확인하지 못했거나 결제 묶음이 아니면 빈 값이다. */
    Optional<String> confirmedInput(Long paymentRootId);


    /** {@code since} 뒤의 결제마다 지금 정해진 결과다. 완료를 확인했거나, 결과를 모른 채 닫혔거나, 사용자가 닫은 결제다. 결과를 전하는 답이 받는다. */
    Optional<String> paymentFacts(Long subtaskId, Instant since);


    /** {@code since} 뒤의 결제 가운데 됐을 수 있지만 결과를 확인하지 못했거나 확인하는 중인 것의 사실이다. 결제되지 않은 것을 확인한 결제는 빠진다. */
    Optional<String> unconfirmedPayment(Long subtaskId, Instant since);


    /**
     * @param roots 그 하위 작업의 진행 중인 묶음 번호. 이 묶음의 넘기기 줄은 사람 손으로 보지 않는다
     * @param busy 서버가 화면을 판단하거나 결제 단추를 누르는 중이다
     * @param input 비서가 이어 할 글. 없으면 null
     * @param delivered {@code input} 을 받은 실행이 이미 끝났다. 같은 글만으로는 다시 실행하지 않고 다른 글이 생길 때 함께 넘긴다
     * @param resumed {@code input} 이 할 일의 "지금 하기" 로 이어 간 결제의 글이고 아직 전하지 않았다. 사람이 방금 시킨 일이라 시간이 지난 고르기 카드가 막지 않는다
     */
    record State(Set<Long> roots, boolean busy, String input, boolean delivered, boolean resumed) {
    }
}
