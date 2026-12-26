package com.bifos.assistant.mcp.tool.login.application.port;

import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.bifos.assistant.mcp.tool.login.application.dto.LoginMethodResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.UUID;

/**
 * 사용자가 대화에서 말한 방법으로 열린 로그인 카드를 바꾼다(docs/features/browser/in-chat-login/flow.md 의 「로그인 방법 고르기」). 카드는 {@code connector} 가 갖고
 * {@code mcp} 가 그보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface LoginMethodRequests {
    /** 그 화면에 그 방법이 없거나 방법을 고르는 화면이 아니다. 카드는 그대로다. */
    String NOT_OFFERED = "method_not_offered";
    /** 그 방법을 골랐지만 화면에서 나오지 않아 카드가 목록이나 화면 열기로 돌아갔다. */
    String NOT_SHOWN = "method_not_shown";
    /** 기다리는 사이 사람이 카드에서 먼저 골랐거나 이어 가고 있어 아무것도 누르지 않았다. */
    String PERSON_CHOSE = "method_chosen_on_card";
    /** 화면을 아직 읽는 중이다. 읽기가 끝나면 카드를 그 방법으로 바꾼다. */
    String READING = "method_reading";
    /** 카드가 그 방법을 보인다. 앞서 보이던 것도 든다. */
    String CHANGED = "method_changed";


    /**
     * 그 로그인 카드에서 그 방법을 고른다. 사람이 카드에서 고른 것과 같은 길이고, 주인의 그 대화에 열린 카드가 아니면 던진다. 화면을 읽는 동안 잠시 기다리므로 트랜잭션 밖에서 부른다.
     *
     * @param handoffId 카드의 공개 번호({@link BrowserLoginRequests#blockingLogin})
     * @param kind {@code ID}, {@code CODE}, {@code QR} 가운데 하나. 간편 로그인은 단추가 여럿일 수 있어 카드에서 고른다
     */
    LoginMethodResult choose(CurrentUser user, Long conversationId, UUID handoffId, WayKind kind);
}
