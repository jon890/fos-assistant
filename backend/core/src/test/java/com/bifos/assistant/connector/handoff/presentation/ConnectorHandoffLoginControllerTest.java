package com.bifos.assistant.connector.handoff.presentation;

import com.bifos.assistant.connector.action.application.AssistantLogins;
import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskStop;
import com.bifos.assistant.connector.handoff.application.ElsewhereWaits;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.HandoffConnections;
import com.bifos.assistant.connector.handoff.application.HandoffLoginTurns;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.connector.handoff.application.HandoffViewSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 승인 카드 단추 누르기와 간편 로그인 고르기 경로가 카드 응답이 준 모양의 본문만 받는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR6
 * 카드 단추와 누르기」, 「PR7 고른 단추와 새 탭, 팝업」).
 */
@DisplayName("승인 카드 단추와 간편 로그인 경로")
class ConnectorHandoffLoginControllerTest {

    private static HandoffLoginDisplays loginDisplays() {
        HandoffLoginDisplays displays = mock(HandoffLoginDisplays.class);
        when(displays.decorate(any(), any(), any())).thenAnswer(call -> call.getArgument(2));
        return displays;
    }


    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final AssistantLogins assistantLogins = mock(AssistantLogins.class);
    private final HandoffLoginTurns loginTurns = mock(HandoffLoginTurns.class);
    private final HandoffLogins logins = mock(HandoffLogins.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final ConnectorHandoffController controller = new ConnectorHandoffController(handoffs, mock(HandoffViewSites.class), mock(HandoffButtons.class),
        logins, mock(HandoffConnections.class), assistantLogins, cardKeys(), mock(DelegatedTaskCards.class), mock(DelegatedTaskStop.class),
        mock(SubtaskScheduler.class), mock(ElsewhereWaits.class), mock(ConversationAccess.class), currentUser, Clock.systemUTC(), loginDisplays(),
        loginTurns);
    /** 서비스가 돌려준 카드다. 서버 안에서는 로그인 탭 번호를 쥔다. */
    private static final LoginCardState CARD = new LoginCardState("naver.com", "네이버", LoginStep.UNKNOWN, List.of(), null, "LOGIN1", null, List.of(), null,
        null);


    @Test
    @DisplayName("본문이 없거나, JSON 이 아니거나, 1KB 를 넘거나, 번호가 정한 모양이 아니면 VALIDATION_FAILED 이고 카드 API 를 부르지 않는다. 받은 카드는 tab 을 비워 응답한다")
    void rejectsMalformedAction() {
        when(currentUser.require()).thenReturn(mock(CurrentUser.class));
        UUID conversation = UUID.randomUUID();
        UUID handoff = UUID.randomUUID();

        String pad = "x".repeat(ConnectorHandoffController.MAX_ACTION_BODY);
        for (String bad : new String[] {null, "{}", "{\"action\":null}", "{\"action\":\"ABCDEF0123\"}", "{\"action\":\"abc\"}",
            "{\"action\":\"0123456789abcdef\\n\"}", "{\"action\":\"" + "0".repeat(65) + "\"}", "not json",
            "{\"action\":\"0123456789abcdef\",\"pad\":\"" + pad + "\"}"}) {
            byte[] body = bad == null ? null : bad.getBytes(StandardCharsets.UTF_8);
            assertThatThrownBy(() -> controller.loginAction(conversation, handoff, body)).as(String.valueOf(bad))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        }
        verifyNoInteractions(logins);

        String id = "0123456789abcdef0123456789abcdef";
        when(logins.action(any(), any(), eq(handoff), eq(id))).thenReturn(CARD);
        assertThat(controller.loginAction(conversation, handoff, ("{\"action\":\"" + id + "\"}").getBytes(StandardCharsets.UTF_8)))
            .isEqualTo(CARD.withoutTab()).extracting(LoginCardState::tab).isNull();
        verify(logins).action(any(), any(), eq(handoff), eq(id));
    }


    @Test
    @DisplayName("간편 로그인 본문은 정해진 모양의 선택지 번호일 때만 받고, 고른 번호를 카드 API 에 넘긴다")
    void rejectsMalformedMethod() {
        when(currentUser.require()).thenReturn(mock(CurrentUser.class));
        UUID conversation = UUID.randomUUID();
        UUID handoff = UUID.randomUUID();

        String pad = "x".repeat(ConnectorHandoffController.MAX_ACTION_BODY);
        for (String bad : new String[] {null, "{}", "{\"name\":\"모모\",\"label\":\"모모로 로그인\"}", "{\"id\":\"ABCDEF12\"}", "{\"id\":\"abc\"}",
            "{\"id\":\"" + "a".repeat(65) + "\"}", "not json", "{\"id\":\"abcdef12\",\"pad\":\"" + pad + "\"}"}) {
            byte[] body = bad == null ? null : bad.getBytes(StandardCharsets.UTF_8);
            assertThatThrownBy(() -> controller.loginMethod(conversation, handoff, body)).as(String.valueOf(bad))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        }
        verifyNoInteractions(logins);

        when(logins.method(any(), any(), eq(handoff), eq("abcdef12"))).thenReturn(CARD);
        assertThat(controller.loginMethod(conversation, handoff, "{\"id\":\"abcdef12\"}".getBytes(StandardCharsets.UTF_8)).tab()).isNull();
        verify(logins).method(any(), any(), eq(handoff), eq("abcdef12"));
    }
}
