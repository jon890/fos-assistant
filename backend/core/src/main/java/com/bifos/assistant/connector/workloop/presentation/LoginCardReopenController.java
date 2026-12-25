package com.bifos.assistant.connector.workloop.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.workloop.application.LoginCardReopens;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 시간이 지나 닫힌 로그인 카드의 "다시 열기" 다. 받는 값이 없다. */
@RestController
@RequiredArgsConstructor
public class LoginCardReopenController {

    private final CurrentUserProvider currentUser;
    private final ConversationAccess conversations;
    private final LoginCardReopens reopens;


    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login/reopen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reopen(@PathVariable UUID conversationId, @PathVariable UUID handoffId) {
        var user = currentUser.require();
        reopens.reopen(user, conversations.requireOwnId(user, conversationId), handoffId);
    }
}
