package com.bifos.assistant.connector.action.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.ApplicationEventPublisher;

/** 넘기기를 열 때 알릴지와 변경 사건의 규칙을 {@link HandoffOpenings} 의 입구로 본다. 저장소, 알림, 사건은 대역이다. */
@DisplayName("넘기기 열기의 알림과 변경 사건 규칙")
class HandoffOpeningsTest {

    private static final Long USER = 7L;
    private static final Long CONVERSATION = 40L;
    private static final UUID CONVERSATION_PUBLIC = UUID.randomUUID();
    private static final UUID ACTION_PUBLIC = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-12T00:00:00Z");

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final BrowserHumanHold holds = mock(BrowserHumanHold.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final HandoffOpenings openings = new HandoffOpenings(actions, new ConnectorActionSignals(events, notifications, conversations), notifications, conversations, holds);


    @BeforeEach
    void setUp() {
        when(conversations.publicIdOf(CONVERSATION)).thenReturn(Optional.of(CONVERSATION_PUBLIC));
        when(holds.heldFrom(USER)).thenReturn(Optional.empty());
    }


    @ParameterizedTest
    @EnumSource(HandoffNeed.class)
    @DisplayName("어느 종류든 넘기기를 열면 줄을 저장하고 그 대화로 알림 한 건과 변경 사건 하나를 낸다")
    void opensWithOneNoticeAndOneChange(HandoffNeed need) {
        ConnectorAction action = action(need, CONVERSATION);

        openings.open(action, ActionHandoff.open(need, "TAB1", NOW), HandoffNotice.of("서비스"));

        verify(actions).saveAndFlush(action);
        verify(notifications).notify(eq(USER), eq(NotificationKind.HANDOFF_REQUESTED), eq(need.title()), any(),
            eq(new NotificationTarget(NotificationTargetType.CONVERSATION, CONVERSATION_PUBLIC)), eq(ACTION_PUBLIC));
        verify(events, times(1)).publishEvent(new ConnectorActionChanged(CONVERSATION, ACTION_PUBLIC));
    }


    @Test
    @DisplayName("사람이 보고 있는 그 대화의 패널에서 브라우저를 넘겨받았으면 알리지 않고 카드의 변경 사건만 낸다")
    void skipsNoticeWhenWatchingConversation() {
        when(holds.heldFrom(USER)).thenReturn(Optional.of(CONVERSATION_PUBLIC.toString()));
        ConnectorAction action = action(HandoffNeed.HUMAN_BROWSER, CONVERSATION);

        openings.open(action, ActionHandoff.open(HandoffNeed.HUMAN_BROWSER, null, NOW), HandoffNotice.of("비서"));

        verifyNoNotice();
        verify(events).publishEvent(new ConnectorActionChanged(CONVERSATION, ACTION_PUBLIC));
    }


    @Test
    @DisplayName("다른 대화나 내 브라우저에서 넘겨받았으면 보고 있지 않은 대화라 알린다")
    void noticesWhenHeldFromElsewhere() {
        when(holds.heldFrom(USER)).thenReturn(Optional.of(UUID.randomUUID().toString()));
        ConnectorAction action = action(HandoffNeed.HUMAN_BROWSER, CONVERSATION);

        openings.open(action, ActionHandoff.open(HandoffNeed.HUMAN_BROWSER, null, NOW), HandoffNotice.of("비서"));

        verify(notifications).notify(eq(USER), eq(NotificationKind.HANDOFF_REQUESTED), any(), any(), any(), eq(ACTION_PUBLIC));
    }


    @Test
    @DisplayName("미룬 넘기기의 알림이 이미 나갔으면 같은 넘기기를 다시 알리지 않고 변경 사건만 낸다")
    void skipsDeferredNoticeWhenAlreadyAnnounced() {
        ConnectorAction action = action(HandoffNeed.LOGIN, CONVERSATION);
        when(notifications.notifiedSince(USER, NotificationKind.HANDOFF_REQUESTED, ACTION_PUBLIC, NOW)).thenReturn(true);

        openings.announceDeferred(action, HandoffNotice.of("서비스"));

        verifyNoNotice();
        verify(events).publishEvent(new ConnectorActionChanged(CONVERSATION, ACTION_PUBLIC));
    }


    @Test
    @DisplayName("미룬 넘기기의 알림이 아직 없으면 한 건을 낸다")
    void announcesDeferredNoticeOnce() {
        ConnectorAction action = action(HandoffNeed.LOGIN, CONVERSATION);

        openings.announceDeferred(action, HandoffNotice.of("서비스"));

        verify(notifications).notify(eq(USER), eq(NotificationKind.HANDOFF_REQUESTED), eq(HandoffNeed.LOGIN.title()), any(), any(),
            eq(ACTION_PUBLIC));
    }


    @Test
    @DisplayName("같은 승인 줄이 같은 시각에 넘기기를 바꿔 열어도 새 넘기기는 앞 넘기기의 알림과 상관없이 알린다")
    void newHandoffOnSameRowIsAnnouncedDespiteEarlierNotice() {
        // 로그인 넘기기를 알린 같은 줄이 같은 시각에 결제 넘기기를 연 경우다. 앞 알림이 넘기기 시각 이후로 세어져도 새 넘기기는 알린다
        ConnectorAction action = action(HandoffNeed.PAYMENT, CONVERSATION);
        when(notifications.notifiedSince(anyLong(), any(), any(), any())).thenReturn(true);

        openings.announce(action, HandoffNotice.of("서비스"));

        verify(notifications).notify(eq(USER), eq(NotificationKind.HANDOFF_REQUESTED), eq(HandoffNeed.PAYMENT.title()), any(), any(),
            eq(ACTION_PUBLIC));
    }


    @Test
    @DisplayName("결제 경로의 넘기기는 사람이 그 대화의 패널에서 브라우저를 쥐고 있어도 알린다")
    void paymentPathNotifiesEvenWhenWatching() {
        when(holds.heldFrom(USER)).thenReturn(Optional.of(CONVERSATION_PUBLIC.toString()));
        ConnectorAction action = action(HandoffNeed.HUMAN_BROWSER, CONVERSATION);

        openings.announce(action, HandoffNotice.of("서비스").evenWhenWatching());

        verify(notifications).notify(eq(USER), eq(NotificationKind.HANDOFF_REQUESTED), any(), any(), any(), eq(ACTION_PUBLIC));
    }


    @Test
    @DisplayName("알리지 않는다고 정한 넘기기는 알림 없이 변경 사건만 낸다")
    void quietNoticeOnlyPublishesChange() {
        ConnectorAction action = action(HandoffNeed.LOGIN, CONVERSATION);

        openings.open(action, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", NOW), HandoffNotice.quiet());

        verifyNoNotice();
        verify(events).publishEvent(new ConnectorActionChanged(CONVERSATION, ACTION_PUBLIC));
    }


    @Test
    @DisplayName("대화 밖 실행의 넘기기는 눌러 갈 곳이 없어 알림도 변경 사건도 내지 않는다")
    void outsideConversationIsSilent() {
        ConnectorAction action = action(HandoffNeed.HUMAN_STEP, null);

        openings.open(action, ActionHandoff.open(HandoffNeed.HUMAN_STEP, "TAB1", NOW), HandoffNotice.of("비서"));

        verify(actions).saveAndFlush(action);
        verifyNoNotice();
        verify(events, never()).publishEvent(any(Object.class));
    }


    private void verifyNoNotice() {
        verify(notifications, never()).notify(anyLong(), any(), any(), any(), any(), any());
    }


    private static ConnectorAction action(HandoffNeed need, Long conversationId) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.userId()).thenReturn(USER);
        when(action.conversationId()).thenReturn(conversationId);
        when(action.publicId()).thenReturn(ACTION_PUBLIC);
        when(action.handoff()).thenReturn(ActionHandoff.open(need, "TAB1", NOW));
        return action;
    }
}
