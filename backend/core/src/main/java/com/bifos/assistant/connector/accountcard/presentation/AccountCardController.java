package com.bifos.assistant.connector.accountcard.presentation;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.presentation.AccountNumberBodies;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.accountcard.application.dto.AccountCardView;
import com.bifos.assistant.connector.accountcard.application.service.AccountCardAnswers;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 대화에 뜬 저장한 계좌 카드의 API 다. 계약은 {@code contracts/control-plane/chat/account-card.yaml} 이 갖는다. 번호가 든 본문은 바이트로만 읽고 쓰며 로그와 오류에 넣지 않는다.
 */
@RestController
@RequestMapping("/api/v1/chat/conversations/{conversationId}/account-cards")
@RequiredArgsConstructor
public class AccountCardController {

    private final CurrentUserProvider currentUser;
    private final ConversationAccess conversations;
    private final AccountCardAnswers answers;


    @GetMapping
    public List<AccountCardView> accountCards(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        return answers.list(user, conversations.requireOwnId(user, conversationId));
    }


    @PostMapping("/{cardId}/confirm")
    public AccountCardView confirmAccountCard(@PathVariable UUID conversationId, @PathVariable UUID cardId, @RequestBody(required = false) byte[] body) {
        CurrentUser user = currentUser.require();
        Long conversation = conversations.requireOwnId(user, conversationId);
        BankAccountInput typed = body == null || body.length == 0 ? null : AccountNumberBodies.read(body);
        return answers.confirm(user, conversation, cardId, typed);
    }


    @PostMapping("/{cardId}/close")
    public AccountCardView closeAccountCard(@PathVariable UUID conversationId, @PathVariable UUID cardId) {
        CurrentUser user = currentUser.require();
        return answers.close(user, conversations.requireOwnId(user, conversationId), cardId);
    }


    /** 답을 기다리는 새 번호 전체를 준다. */
    @PostMapping("/{cardId}/number")
    public void revealAccountCard(@PathVariable UUID conversationId, @PathVariable UUID cardId, HttpServletResponse response) throws IOException {
        CurrentUser user = currentUser.require();
        AccountNumberBodies.write(answers.number(user, conversations.requireOwnId(user, conversationId), cardId), response);
    }
}
