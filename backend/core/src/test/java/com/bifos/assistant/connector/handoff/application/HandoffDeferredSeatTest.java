package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.application.port.YieldedLoginCards;
import com.bifos.assistant.connector.assistantlogin.application.service.LoginWorks;
import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserScreenLifecycle;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.TurnMark;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.connector.handoff.application.port.ContinuedRoots;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;

/** 대화가 바빠 미룬 이어 가기가 브라우저 차례 자리를 지키는지 실제 차례 줄({@link BrowserTurns})로 본다. */
class HandoffDeferredSeatTest {

    private static final CurrentUser OWNER = new CurrentUser(1L, "owner@example.com", "주인", 2L, UserRole.MEMBER);
    private static final Long CONVERSATION_ID = 3L;

    private final TestClock clock = new TestClock();
    private final Map<String, HolderState> states = new ConcurrentHashMap<>();
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final BrowserTurns turns = browserTurns();
    private final TurnCancellation chatTurns = mock(TurnCancellation.class);
    private final ChatService chat = mock(ChatService.class);
    private final List<Runnable> started = new ArrayList<>();


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"그 답이 브라우저를 다시 씀", "3분 지남"})
    @DisplayName("답이 도는 중에 로그인을 마치고 그 답이 브라우저를 더 쓰거나 3분 넘게 돌아도, 답이 끝나면 이어 가는 답이 다른 대화의 일보다 먼저 브라우저를 받는다")
    void continuationKeepsSeatWhileAnswerRuns(String then) {
        HandoffLoginContinuation continuation = continuation();
        execution(5L);
        execution(42L);
        turns.request(OWNER.id(), "turn:5", CONVERSATION_ID, false);
        turns.request(OWNER.id(), "turn:9", 4L, false);
        when(chatTurns.markOf(CONVERSATION_ID)).thenReturn(new TurnMark(true, null));
        when(chatTurns.open(OWNER.id(), CONVERSATION_ID)).thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy")).thenReturn(mock(TurnHandle.class));
        assertThat(continuation.resumeWhenIdle(new LoginContinuationRequest(OWNER, CONVERSATION_ID, 5L, "이어서", () -> true), () -> {
        })).isTrue();

        if (then.startsWith("그 답")) {
            assertThat(turns.request(OWNER.id(), "turn:5", CONVERSATION_ID, false).granted()).isTrue();
        } else {
            clock.advance(Duration.ofMinutes(3));
            turns.refresh(OWNER.id());
        }
        states.put("turn:5", HolderState.GONE);
        turns.refresh(OWNER.id());
        assertThat(turns.holder(OWNER.id())).as("이어 가기를 열기 전에 줄을 다시 봐도 자리를 지킨다").contains("turn:5");
        assertThat(continuation.start(CONVERSATION_ID)).isTrue();
        turns.refresh(OWNER.id());

        assertThat(turns.holder(OWNER.id())).as("이어 가는 답을 기다린다").contains("turn:5");
        started.forEach(Runnable::run);
        turns.refresh(OWNER.id());
        assertThat(turns.holder(OWNER.id())).as("이어 가는 답이 받았다").contains("turn:42");
    }


    private HandoffLoginContinuation continuation() {
        ConversationAccess access = mock(ConversationAccess.class);
        when(access.requireOwn(OWNER, CONVERSATION_ID)).thenReturn(Conversation.startedBy(OWNER.id(), "대화", 4L, Instant.EPOCH));
        AgentService agents = mock(AgentService.class);
        Agent agent = mock(Agent.class);
        when(agent.code()).thenReturn("assistant");
        when(agents.requireById(4L)).thenReturn(agent);
        DeployIntake intake = mock(DeployIntake.class);
        when(intake.admitFollowUp()).thenAnswer(call -> Optional.of(new Admission(() -> {
        })));
        BackgroundTasks tasks = mock(BackgroundTasks.class);
        when(tasks.start(anyString(), any())).thenAnswer(call -> {
            started.add(call.getArgument(1));
            return null;
        });
        doAnswer(call -> {
            call.<Consumer<ChatEvent>>getArgument(5).accept(ChatEvent.started(null, 42L, null));
            return null;
        }).when(chat).runContinuation(any(), anyLong(), any(), anyString(), anyLong(), any());
        HandoffLoginTurns loginTurns = new HandoffLoginTurns(executions, turns, mock(ConnectorHandoffRepository.class),
            mock(ApplicationEventPublisher.class), mock(ContinuedRoots.class), mock(LoginWorks.class), clock, mock(BrowserHumanCharge.class), mock(BrowserLoginHold.class),
            mock(ConnectorHandoffs.class), mock(BrowserLeftTabs.class), mock(ConnectorCatalogCache.class), cardKeys(), mock(CardLoginFinish.class), mock(YieldedLoginCards.class));
        return new HandoffLoginContinuation(access, mock(ConversationEntry.class), agents, chatTurns, chat, mock(ConversationEventHub.class), mock(ConversationNotices.class), tasks,
            intake, loginTurns);
    }


    private void execution(Long id) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        when(execution.userId()).thenReturn(OWNER.id());
        when(execution.subtaskId()).thenReturn(null);
        when(execution.treeRootId()).thenReturn(id);
        when(executions.findById(id)).thenReturn(Optional.of(execution));
    }


    private BrowserTurns browserTurns() {
        clock.set(Instant.parse("2026-12-05T00:00:00Z"));
        BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
        when(charge.known(anyLong())).thenReturn(Optional.of(HumanCharge.NOBODY));
        when(charge.read(anyLong())).thenReturn(HumanCharge.NOBODY);
        BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
        when(holders.state(anyLong(), anyString(), any())).thenAnswer(call -> states.getOrDefault(call.<String>getArgument(1), HolderState.ACTIVE));
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(5), Duration.ofHours(1));
        return new BrowserTurns(charge, holders, mock(ApplicationEventPublisher.class), LiveProperties.fixed(BrowserTurnProperties.class, properties),
            clock, mock(BrowserScreenLifecycle.class));
    }
}
