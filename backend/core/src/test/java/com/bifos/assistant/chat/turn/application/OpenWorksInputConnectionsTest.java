package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.chat.turn.application.port.WaitingAsksSource;
import com.bifos.assistant.chat.turn.application.port.WaitingConnectionsSource;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 연결 준비를 기다리던 일을 새 글의 turn 입력에 알리는 자리다. */
class OpenWorksInputConnectionsTest {

    private static final CurrentUser DAD = new CurrentUser(7L, "dad@example.com", "dad", 1L, UserRole.MEMBER);
    private static final TurnIntent FRESH = new TurnIntent.Fresh(List.of(), List.of(), "질문", null, null, null);
    private final WaitingConnectionsSource source = mock(WaitingConnectionsSource.class);
    private final OpenWorksInput input = input();


    private OpenWorksInput input() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("connections", source);
        return new OpenWorksInput(mock(MidTurnSwitch.class), new StaticListableBeanFactory().getBeanProvider(OpenWorksSource.class), mock(WaitingAsksSource.class),
            beans.getBeanProvider(WaitingConnectionsSource.class));
    }


    @Test
    @DisplayName("기다리던 일이 있으면 다른 단락 앞에 붙이고, 다른 단락이 없으면 사용자 메시지 머리를 붙인다")
    void prependsSection() {
        when(source.section(DAD, 3L, Set.of())).thenReturn(Optional.of("기다리던 일"));

        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, "질문", FRESH)).isEqualTo("기다리던 일\n\n앞 단락");
        assertThat(input.prependWaitingConnections("", DAD, 3L, "질문", FRESH)).isEqualTo("기다리던 일\n\n" + MentionInputs.USER_MESSAGE_LABEL);
    }


    @Test
    @DisplayName("기다리던 일이 없거나 사용자의 새 글이 아니거나 읽지 못하면 입력을 바꾸지 않는다")
    void leavesInputAlone() {
        when(source.section(DAD, 3L, Set.of())).thenReturn(Optional.empty());
        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, "질문", FRESH)).isEqualTo("앞 단락");

        when(source.section(DAD, 3L, Set.of())).thenReturn(Optional.of("기다리던 일"));
        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, "질문", null)).isEqualTo("앞 단락");

        when(source.section(DAD, 3L, Set.of())).thenThrow(new IllegalStateException("db"));
        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, "질문", FRESH)).isEqualTo("앞 단락");
    }


    @Test
    @DisplayName("이미 대화에 보인 글이 다음 차례로 넘어와 답하는 때에는 그 글을 앞선 글로 세지 않게 번호를 넘긴다")
    void carriedMessageIsThisMessage() {
        when(source.section(DAD, 3L, Set.of(51L))).thenReturn(Optional.of("기다리던 일"));

        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, "끼운 글", new TurnIntent.Fresh(List.of(), List.of(51L), ""))).isEqualTo("기다리던 일\n\n앞 단락");
    }


    @Test
    @DisplayName("상품 고르기 카드처럼 서버가 대신 남긴 글이면 기다림이 끝나지 않으므로 알리지 않는다")
    void serverWrittenMessageIsNotTold() {
        when(source.section(DAD, 3L, Set.of())).thenReturn(Optional.of("기다리던 일"));
        TurnIntent saved = new TurnIntent.Fresh(List.of(), List.of(), null, null, 51L, "지시");
        TurnIntent server = new TurnIntent.Fresh(List.of(), List.of(), "1번으로 해 줘", SentParts.ofServer("1번으로 해 줘", Instant.EPOCH));

        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, "1번으로 해 줘", saved)).isEqualTo("앞 단락");
        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, "1번으로 해 줘", server)).isEqualTo("앞 단락");
    }
}
