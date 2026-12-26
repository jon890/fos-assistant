package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.chat.turn.application.port.WaitingAsksSource;
import com.bifos.assistant.chat.turn.application.port.WaitingConnectionsSource;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.Optional;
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
        when(source.section(DAD, 3L)).thenReturn(Optional.of("기다리던 일"));

        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, FRESH)).isEqualTo("기다리던 일\n\n앞 단락");
        assertThat(input.prependWaitingConnections("", DAD, 3L, FRESH)).isEqualTo("기다리던 일\n\n" + MentionInputs.USER_MESSAGE_LABEL);
    }


    @Test
    @DisplayName("기다리던 일이 없거나 사용자의 새 글이 아니거나 읽지 못하면 입력을 바꾸지 않는다")
    void leavesInputAlone() {
        when(source.section(DAD, 3L)).thenReturn(Optional.empty());
        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, FRESH)).isEqualTo("앞 단락");

        when(source.section(DAD, 3L)).thenReturn(Optional.of("기다리던 일"));
        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, null)).isEqualTo("앞 단락");

        when(source.section(DAD, 3L)).thenThrow(new IllegalStateException("db"));
        assertThat(input.prependWaitingConnections("앞 단락", DAD, 3L, FRESH)).isEqualTo("앞 단락");
    }
}
