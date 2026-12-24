package com.bifos.assistant.chat.turn.presentation;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.browser.runcard.application.dto.RunCard;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** 브라우저 카드의 탭과 그림 응답이 주인과 실행을 확인하고 저장하지 않는 응답인지 본다(chat-service-connection 설계의 「PR5 브라우저 카드」). */
class BrowserFrameControllerTest {

    private static final UUID CONVERSATION = UUID.fromString("0190f5b4-0000-7000-8000-0000000000c1");
    private static final CurrentUser USER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final ConversationAccess conversations = mock(ConversationAccess.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final BrowserRunFrames frames = mock(BrowserRunFrames.class);
    private final BrowserFrameController controller = new BrowserFrameController(currentUser, conversations,
        new ExecutionAgentQuery(executions), frames, cardKeys());


    @BeforeEach
    void setUp() {
        when(currentUser.require()).thenReturn(USER);
        when(conversations.requireOwnId(USER, CONVERSATION)).thenReturn(40L);
        AgentExecution own = execution(51L, 7L, 40L, 50L);
        AgentExecution otherConversation = execution(61L, 7L, 99L, 61L);
        AgentExecution otherUser = execution(71L, 8L, 40L, 71L);
        when(executions.findById(51L)).thenReturn(Optional.of(own));
        when(executions.findById(61L)).thenReturn(Optional.of(otherConversation));
        when(executions.findById(71L)).thenReturn(Optional.of(otherUser));
    }


    @Test
    @DisplayName("그 대화의 실행이면 트리 루트의 카드를 화면이 바뀌었는지와 함께 주고 그림은 JPEG 의 no-store 응답이다")
    void returnsRootCardAndFrame() {
        when(frames.card(browser(7L), 50L)).thenReturn(Optional.of(new RunCard("news.example.com", true, true)));
        when(frames.frame(browser(7L), 50L)).thenReturn(Optional.of(new byte[] {1, 2}));

        var card = controller.card(CONVERSATION, 51L);
        var frame = controller.frame(CONVERSATION, 51L);

        assertThat(card.getBody()).isEqualTo(new BrowserCardResponse("news.example.com", true, true));
        assertThat(card.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(frame.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(frame.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_JPEG);
        assertThat(frame.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(frame.getBody()).containsExactly(1, 2);
    }


    @Test
    @DisplayName("항목이 없거나 브라우저가 꺼져 있으면 사이트가 비고 바뀜 표시가 거짓이며 그림은 204 다")
    void emptyWithoutEntry() {
        when(frames.card(browser(7L), 50L)).thenReturn(Optional.empty());
        when(frames.frame(browser(7L), 50L)).thenReturn(Optional.empty());

        assertThat(controller.card(CONVERSATION, 51L).getBody()).isEqualTo(new BrowserCardResponse(null, false, false));
        var frame = controller.frame(CONVERSATION, 51L);
        assertThat(frame.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(frame.getHeaders().getCacheControl()).isEqualTo("no-store");
    }


    @Test
    @DisplayName("다른 대화의 실행, 남의 실행, 없는 실행은 그림을 찾지 않고 대화가 없는 것과 같다")
    void rejectsForeignExecutions() {
        for (Long id : new Long[] {61L, 71L, 81L}) {
            assertThatThrownBy(() -> controller.frame(CONVERSATION, id))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        }
        verify(frames, never()).frame(any(), any());
    }


    @Test
    @DisplayName("남의 대화는 실행을 읽기 전에 거절한다")
    void rejectsForeignConversation() {
        UUID other = UUID.fromString("0190f5b4-0000-7000-8000-0000000000c2");
        when(conversations.requireOwnId(USER, other)).thenThrow(new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "x"));

        assertThatThrownBy(() -> controller.card(other, 51L)).isInstanceOf(ApiException.class);
        verify(frames, never()).card(any(), any());
    }


    private static AgentExecution execution(Long id, Long userId, Long conversationId, Long root) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        when(execution.userId()).thenReturn(userId);
        when(execution.conversationId()).thenReturn(conversationId);
        when(execution.treeRootId()).thenReturn(root);
        return execution;
    }
}
