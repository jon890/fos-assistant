package com.bifos.assistant.connector.handoff.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskStop;
import com.bifos.assistant.connector.handoff.application.ElsewhereWaits;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.connector.handoff.application.HandoffRelogins;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 승인 카드 단추 누르기 경로가 카드 응답이 준 모양의 번호만 받는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR6 카드 단추와 누르기」).
 */
@DisplayName("승인 카드 단추 경로")
class ConnectorHandoffLoginControllerTest {

    private final HandoffLogins logins = mock(HandoffLogins.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final ConnectorHandoffController controller = new ConnectorHandoffController(mock(ConnectorHandoffs.class), mock(HandoffButtons.class),
        logins, mock(HandoffRelogins.class), mock(DelegatedTaskCards.class), mock(DelegatedTaskStop.class), mock(ElsewhereWaits.class),
        mock(ConversationAccess.class), currentUser, Clock.systemUTC());


    @Test
    @DisplayName("본문이 없거나, JSON 이 아니거나, 1KB 를 넘거나, 번호가 정한 모양이 아니면 VALIDATION_FAILED 이고 카드 API 를 부르지 않는다")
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
        controller.loginAction(conversation, handoff, ("{\"action\":\"" + id + "\"}").getBytes(StandardCharsets.UTF_8));
        verify(logins).action(any(), any(), eq(handoff), eq(id));
    }
}
