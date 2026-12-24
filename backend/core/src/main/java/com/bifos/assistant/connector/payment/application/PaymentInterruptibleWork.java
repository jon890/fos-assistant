package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.approval.application.PurchaseSubmissionRetries;
import com.bifos.assistant.deploy.application.port.InterruptibleWork;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 서버가 쥔 결제 확인을 끊길 일로 센다(설계 「배포 종료」, DECISION13).
 *
 * <p>화면 판단, 확정 누르기, 다시 누르기, 정리 turn 끝의 재판단은 모두 {@link PaymentJudgeExecutor} 에서 돈다. 그래서 묶음 상태를 풀어 세지 않고 그 실행기에서 돌거나
 * 차례를 기다리는 일을 센다. 상태로 세면 판단이 끝나지 못하고 남은 {@code CHECKING} 까지 세어 배포가 접힐 때까지 기다린다. 비서가 하는 내역 읽기와 팝업 정리는 그
 * turn 의 실행 줄로 세어진다.
 */
@Component
@RequiredArgsConstructor
class PaymentInterruptibleWork implements InterruptibleWork {
    private final PaymentJudgeExecutor executor;
    private final PurchaseSubmissionRetries retries;


    @Override
    public Map<String, Integer> count() {
        return Map.of("PAYMENT_CHECKS", executor.inFlight() + retries.waiting());
    }
}
