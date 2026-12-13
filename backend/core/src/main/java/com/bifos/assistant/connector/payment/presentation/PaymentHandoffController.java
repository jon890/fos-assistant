package com.bifos.assistant.connector.payment.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.dto.HandoffViewRequest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 넘겨받은 화면을 펼치고 접는 신호의 경로다(docs/features/connectors/payment-handoff/design.md 의 「화면 판단(REQ1)」). 결제 넘기기를 펼치면 서버가 화면을 한 번
 * 판단한다. 판단은 요청 밖에서 돌고 결과는 넘기기 변경 사건으로 간다.
 */
@RestController
@RequiredArgsConstructor
public class PaymentHandoffController {

    private final PaymentFlows flows;
    private final ConversationAccess conversations;
    private final CurrentUserProvider currentUser;


    /** 주인의 대화가 아니거나 그 대화의 넘기기가 아니면 없는 대화와 같은 응답이다. */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/view")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void view(@PathVariable UUID conversationId, @PathVariable UUID handoffId, @RequestBody(required = false) HandoffViewRequest request) {
        if (request == null || request.state() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "state is required");
        }
        CurrentUser user = currentUser.require();
        flows.view(user.id(), conversations.requireOwnId(user, conversationId), handoffId, request.state() == HandoffViewRequest.State.OPENED);
    }
}
