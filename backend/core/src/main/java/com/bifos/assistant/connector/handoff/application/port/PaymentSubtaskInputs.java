package com.bifos.assistant.connector.handoff.application.port;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/**
 * 하위 작업의 결제 묶음이 무엇을 기다리는지 읽는 포트다. 구현은 {@code connector.payment} 다(docs/features/connectors/payment-handoff/design.md 의
 * DECISION37). 하위 작업 기다림 판정이 부른다.
 */
public interface PaymentSubtaskInputs {

    /** 그 하위 작업의 진행 중인 결제 묶음 상태다. 묶음이 없으면 빈 값이다. */
    Optional<State> of(Long subtaskId);


    /**
     * 제출한 결제의 결과 확인이나 사람이 마치거나 그만둔 주문서를 일반 구매 재시도로 되돌리지 않게 하는 까닭이다.
     *
     * @param resumes 재시도가 처음 지시 없이 이어 갈 글만 받는다. 주문서의 내역을 읽는 중이면 내역 확인만 다시 하므로 막지 않는다
     */
    Optional<String> noRetryReason(Long subtaskId, Instant since, boolean resumes);


    /** 이번 지시의 결제 결과와 조회 실패를 결과 답에 함께 전한다. */
    Optional<String> failureReason(Long subtaskId, Instant since);


    /**
     * @param roots 그 하위 작업의 진행 중인 묶음 번호. 이 묶음의 넘기기 줄은 사람 손으로 보지 않는다
     * @param busy 서버가 화면을 판단하거나 결제 단추를 누르는 중이다
     * @param input 비서가 이어 할 글. 없으면 null
     */
    record State(Set<Long> roots, boolean busy, String input) {
    }
}
