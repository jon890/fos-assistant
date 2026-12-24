package com.bifos.assistant.connector.handoff.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.browser.login.application.LoginWaits;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 앞 로그인 카드가 닫힐 때 그 카드를 따라가던 넘기기가 어떻게 되는지 본다(docs/features/browser/in-chat-login/design.md 의 「같은 로그인을 기다리는 다른 하위 작업」). */
@DisplayName("따라가던 로그인 넘기기의 정리")
class LoginFollowerCloseTest {

    private static final Instant AT = Instant.parse("2026-12-10T00:00:00Z");
    private static final Long CONVERSATION = 40L;

    private final LoginWaits follows = new LoginWaits(mock(BrowserLoginDriver.class), Clock.systemUTC());
    private final ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    /** 뒤에서 돌 일을 바로 돌린다. */
    private final BackgroundTasks now = new BackgroundTasks() {
        @Override
        public Thread start(String name, Runnable task) {
            task.run();
            return Thread.currentThread();
        }


        @Override
        public Thread unstarted(String name, Runnable task) {
            return Thread.ofVirtual().unstarted(task);
        }
    };
    private final ConnectorSubtaskResumeListener listener = new ConnectorSubtaskResumeListener(actions, mock(ProductOfferRepository.class),
        mock(SubtaskExecutionRepository.class), mock(SubtaskScheduler.class), now, mock(SubtaskOfferWaits.class), mock(ConnectorActionRepository.class),
        handoffs, follows);
    private final UUID leaderId = UUID.randomUUID();
    private final UUID followerId = UUID.randomUUID();


    private ConnectorAction card(UUID id, HandoffOutcome closedAs) {
        ActionHandoff handoff = ActionHandoff.open(HandoffNeed.LOGIN, "TAB", AT);
        if (closedAs != null) {
            handoff.close(AT.plusSeconds(30), closedAs);
        }
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.handoff()).thenReturn(handoff);
        when(actions.findByPublicId(id)).thenReturn(Optional.of(action));
        return action;
    }


    @Test
    @DisplayName("(c) 앞 카드가 로그인을 마쳐 닫히면 따라가던 넘기기도 같은 끝으로 닫아 기다리던 하위 작업이 이어 가게 한다")
    void closesFollowersWhenTheLeaderIsDone() {
        follows.follow(followerId, leaderId, "naver.com");
        card(leaderId, HandoffOutcome.DONE);
        ConnectorAction follower = card(followerId, null);

        listener.onChanged(new ConnectorActionChanged(CONVERSATION, leaderId));

        verify(handoffs).close(follower, false, HandoffOutcome.DONE);
        assertThat(follows.following(followerId)).isEmpty();
    }


    @Test
    @DisplayName("앞 카드를 로그인 확인 없이 이어서 하기로 닫으면 따라가던 넘기기도 확인하지 못한 마침으로 닫는다")
    void closesFollowersAsUnconfirmedWithTheLeader() {
        follows.follow(followerId, leaderId, "naver.com");
        card(leaderId, HandoffOutcome.DONE_UNCONFIRMED);
        ConnectorAction follower = card(followerId, null);

        listener.onChanged(new ConnectorActionChanged(CONVERSATION, leaderId));

        verify(handoffs).close(follower, false, HandoffOutcome.DONE_UNCONFIRMED);
    }


    @Test
    @DisplayName("사이트가 막은 앞 카드를 마침으로 닫으면 따라가던 넘기기에도 막힘을 남기며 닫아 기다리던 하위 작업이 다시 로그인하지 않게 한다")
    void closesFollowersAsBlockedWithTheLeader() {
        follows.follow(followerId, leaderId, "naver.com");
        ConnectorAction leader = card(leaderId, HandoffOutcome.DONE_UNCONFIRMED);
        when(leader.loginDispatch()).thenReturn(LoginCardDispatch.BLOCKED);
        ConnectorAction follower = card(followerId, null);

        listener.onChanged(new ConnectorActionChanged(CONVERSATION, leaderId));

        verify(handoffs).closeBlockedFollower(follower, HandoffOutcome.DONE_UNCONFIRMED);
    }


    @Test
    @DisplayName("앞 카드를 그만두면 따라가던 넘기기는 닫지 않고 따라가기만 풀어 보통 로그인 카드로 둔다")
    void releasesFollowersWhenTheLeaderIsStopped() {
        follows.follow(followerId, leaderId, "naver.com");
        card(leaderId, HandoffOutcome.STOPPED);
        card(followerId, null);

        listener.onChanged(new ConnectorActionChanged(CONVERSATION, leaderId));

        verify(handoffs, never()).close(any(), anyBoolean(), any());
        assertThat(follows.following(followerId)).isEmpty();
    }


    @Test
    @DisplayName("앞 카드가 아직 열려 있을 때의 변경 사건은 따라가기를 그대로 둔다")
    void keepsFollowersWhileTheLeaderIsOpen() {
        follows.follow(followerId, leaderId, "naver.com");
        card(leaderId, null);

        listener.onChanged(new ConnectorActionChanged(CONVERSATION, leaderId));

        verify(handoffs, never()).close(any(), anyBoolean(), any());
        assertThat(follows.following(followerId)).isPresent();
    }
}
