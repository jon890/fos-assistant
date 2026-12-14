package com.bifos.assistant.connector.payment.presentation;

import com.bifos.assistant.connector.payment.application.PaymentTodos;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 결제 할 일의 "지금 하기" 경로다(docs/features/connectors/payment-handoff/design.md 의 「다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)」). 묶음은 주문 내역 읽기부터 다시
 * 시작하고 결과는 대화와 맡긴 일 카드로 간다.
 */
@RestController
@RequiredArgsConstructor
public class PaymentResumeController {

    private final PaymentTodos todos;
    private final CurrentUserProvider currentUser;


    /** 주인의 결제 할 일이 아니면 없는 할 일과 같은 응답이다. */
    @PostMapping("/api/v1/follow-ups/{id}/resume-payment")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resume(@PathVariable UUID id) {
        todos.resume(currentUser.require().id(), id);
    }
}
