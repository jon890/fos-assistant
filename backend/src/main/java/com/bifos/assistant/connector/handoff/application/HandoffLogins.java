package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 로그인 카드의 칸 API 다(docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」, 설계 DECISION6). 주인의 대화에 있는 열린
 * {@code LOGIN} 넘기기이고 남긴 탭이 있을 때만 진행 기록({@link BrowserLogins})을 부른다. 아니면 남의 대화와 같은 응답이다. CDP 를 부르므로
 * 트랜잭션 밖에서 돈다.
 */
@Service
@RequiredArgsConstructor
public class HandoffLogins {

    private final ConnectorHandoffRepository actions;
    private final BrowserLogins logins;


    /** 카드의 지금 상태다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    public LoginCardState view(CurrentUser user, Long conversationId, UUID handoffId) {
        return logins.view(user.id(), handoffId, open(user, conversationId, handoffId).handoff().tab());
    }


    /** 받은 값을 사이트 칸에 넣고 제출한다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. 받은 값은 끝나면 지운다. */
    public LoginCardState submit(CurrentUser user, Long conversationId, UUID handoffId, LoginValues values) {
        ConnectorAction action;
        try {
            action = open(user, conversationId, handoffId);
        } catch (ApiException ex) {
            values.wipe();
            throw ex;
        }
        return logins.submit(user.id(), handoffId, action.handoff().tab(), values);
    }


    /** 카드 자리에 원격 화면을 연다. 화면으로 열 탭에 제출 감지를 건다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    public LoginCardState screen(CurrentUser user, Long conversationId, UUID handoffId) {
        return logins.screen(user.id(), handoffId, open(user, conversationId, handoffId).handoff().tab());
    }


    /** 사람이 원격 화면에서 로그인을 마쳤다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    public LoginCardState done(CurrentUser user, Long conversationId, UUID handoffId) {
        open(user, conversationId, handoffId);
        return logins.done(user.id(), handoffId);
    }


    private ConnectorAction open(CurrentUser user, Long conversationId, UUID handoffId) {
        return actions.findByPublicId(handoffId)
            .filter(found -> Objects.equals(found.userId(), user.id()) && Objects.equals(found.conversationId(), conversationId))
            .filter(found -> found.handoff() != null && found.handoff().need() == HandoffNeed.LOGIN && found.handoff().closedAt() == null
                && found.handoff().tab() != null)
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));
    }
}
