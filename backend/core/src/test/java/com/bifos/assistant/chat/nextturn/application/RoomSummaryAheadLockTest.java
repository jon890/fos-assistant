package com.bifos.assistant.chat.nextturn.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomContext;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RoomSummaryAheadLockTest {

    private static final Long USER_ID = 1L;
    private static final Long ROOM_ID = 2L;
    private static final Long AGENT_ID = 3L;

    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final AgentRepository agents = mock(AgentRepository.class);
    private final RoomOpenEnds openEnds = mock(RoomOpenEnds.class);
    private final RoomContext roomContext = mock(RoomContext.class);
    private final TurnCancellation turns = mock(TurnCancellation.class);
    private final DeployIntake intake = mock(DeployIntake.class);
    private final RoomSummaryAhead ahead = new RoomSummaryAhead(
        conversations, users, agents, mock(SignInRevocation.class), openEnds, roomContext, mock(ConversationNotices.class), turns, intake,
        mock(BackgroundTasks.class), new ServiceTimeProperties("Asia/Seoul"),
        Clock.fixed(Instant.parse("2026-11-11T15:30:00Z"), ZoneOffset.UTC));


    @Test
    @DisplayName("잠금을 기다리는 사이 끝난 답이 카드를 띄웠으면 넘기지 않고 잠금을 놓으며, 카드가 닫힌 다음 차례에 넘긴다")
    void cardOpenedBeforeLockKeepsRoom() {
        Conversation before = room();
        Conversation locked = room();
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(USER_ID);
        Agent agent = mock(Agent.class);
        when(agent.enabled()).thenReturn(true);
        TurnHandle handle = mock(TurnHandle.class);
        when(conversations.findIdsRunBetween(any(), any(), any())).thenReturn(List.of(ROOM_ID));
        when(conversations.findById(ROOM_ID)).thenReturn(Optional.of(before), Optional.of(locked));
        when(users.findById(USER_ID)).thenReturn(Optional.of(user));
        when(agents.findById(AGENT_ID)).thenReturn(Optional.of(agent));
        when(intake.admitAuto()).thenAnswer(call -> Optional.of(new Admission(() -> {
        })));
        when(turns.openBackground(USER_ID, ROOM_ID)).thenReturn(handle);
        when(turns.canOpenBackground(USER_ID, null)).thenReturn(true);
        when(openEnds.any(before)).thenReturn(false);
        when(openEnds.any(locked)).thenReturn(true);

        ahead.runOnce();

        var order = inOrder(openEnds, turns);
        order.verify(openEnds).any(before);
        order.verify(turns).openBackground(USER_ID, ROOM_ID);
        order.verify(openEnds).any(locked);
        order.verify(turns).close(handle);
        verify(roomContext, never()).rollIfNewDay(any(), any(), any(), anyBoolean(), any());

        when(openEnds.any(locked)).thenReturn(false);
        ahead.runOnce();

        verify(roomContext).rollIfNewDay(any(), any(), any(), anyBoolean(), any());
    }


    private static Conversation room() {
        Conversation room = mock(Conversation.class);
        when(room.userId()).thenReturn(USER_ID);
        when(room.agentId()).thenReturn(AGENT_ID);
        return room;
    }
}
