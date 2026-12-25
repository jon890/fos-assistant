package com.bifos.assistant.connector.browserlock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserScreenLifecycle;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;

/** 카드 글로 열린 답이 카드를 띄운 실행의 자리를 물려받는지 실제 차례 줄({@link BrowserTurns})로 본다. */
class CardTurnSeatHandOverTest {

    private static final Long USER = 1L;
    private static final Long CONVERSATION = 3L;

    private final TestClock clock = new TestClock();
    private final Map<String, HolderState> states = new ConcurrentHashMap<>();
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final BrowserTurns turns = browserTurns();
    private final CardTurnSeatHandOver seats = new CardTurnSeatHandOver(executions, handoffs, turns);


    @BeforeEach
    void setUp() {
        turns.request(USER, "turn:5", CONVERSATION, false);
        turns.request(USER, "turn:9", 4L, false);
    }


    @Test
    @DisplayName("도는 답이 브라우저를 더 쓰고 끝나도, 카드 글로 열린 답이 다른 대화의 일보다 먼저 받고 그 답이 끝나면 다른 일이 바로 받는다")
    void startedAnswerTakesSeatThenReleases() {
        execution(5L, USER, CONVERSATION, null);
        turns.hold(USER, "turn:5");
        assertThat(turns.request(USER, "turn:5", CONVERSATION, false).granted()).isTrue();
        states.put("turn:5", HolderState.GONE);
        turns.refresh(USER);

        seats.started(USER, CONVERSATION, List.of(5L), 42L);

        assertThat(turns.request(USER, "turn:42", CONVERSATION, false).granted()).as("마침 글로 열린 답").isTrue();
        assertThat(turns.request(USER, "turn:9", 4L, false).granted()).as("다른 대화의 일").isFalse();
        states.put("turn:42", HolderState.GONE);
        turns.refresh(USER);
        assertThat(turns.request(USER, "turn:9", 4L, false).granted()).as("이어 간 답이 끝났다").isTrue();
    }


    @Test
    @DisplayName("한 답이 카드 두 장의 자리를 함께 물려받아도, 그 답이 끝나면 다른 대화의 일이 바로 받는다")
    void oneAnswerInheritsTwoSeats() {
        turns.request(USER, "turn:6", CONVERSATION, false);
        execution(5L, USER, CONVERSATION, null);
        execution(6L, USER, CONVERSATION, null);
        turns.hold(USER, "turn:5");
        turns.hold(USER, "turn:6");

        seats.started(USER, CONVERSATION, List.of(6L, 5L), 42L);

        assertThat(turns.holder(USER)).contains("turn:42");
        states.put("turn:42", HolderState.GONE);
        turns.refresh(USER);
        assertThat(turns.request(USER, "turn:9", 4L, false).granted()).isTrue();
    }


    @Test
    @DisplayName("같은 실행의 카드 두 장을 마친 글이 한 답으로 묶이면 그 답이 자리를 물려받는다")
    void mergedTextsOfOneOriginInherit() {
        execution(5L, USER, CONVERSATION, null);
        turns.hold(USER, "turn:5");
        turns.hold(USER, "turn:5");

        seats.started(USER, CONVERSATION, List.of(5L, 5L), 42L);

        assertThat(turns.holder(USER)).contains("turn:42");
    }


    @Test
    @DisplayName("같은 실행의 다른 카드가 이어 갈 자리를 붙잡고 있으면 물려받지 않아, 그 카드로 이어 가는 답이 다른 대화의 일보다 먼저 받는다")
    void keepsSeatHeldByOtherCard() {
        execution(5L, USER, CONVERSATION, null);
        turns.hold(USER, "turn:5");
        turns.hold(USER, "turn:5");
        states.put("turn:5", HolderState.GONE);

        seats.started(USER, CONVERSATION, List.of(5L), 42L);
        turns.refresh(USER);

        assertThat(turns.holder(USER)).as("다른 카드의 이어 가기를 기다린다").contains("turn:5");
        turns.handOver(USER, "turn:5", "turn:43");
        assertThat(turns.request(USER, "turn:43", CONVERSATION, false).granted()).as("다른 카드로 이어 가는 답").isTrue();
    }


    @Test
    @DisplayName("같은 실행의 다른 카드가 열려 있으면 물려받지 않고 자기 표만 풀어, 열린 카드의 자리는 그대로 남는다")
    void keepsSeatOfOtherOpenCard() {
        execution(5L, USER, CONVERSATION, null);
        turns.hold(USER, "turn:5");
        when(handoffs.findOpenInTree(5L)).thenReturn(List.of(mock(ConnectorAction.class)));

        seats.started(USER, CONVERSATION, List.of(5L), 42L);

        assertThat(turns.holder(USER)).as("열린 카드의 자리").contains("turn:5");
        states.put("turn:5", HolderState.GONE);
        turns.refresh(USER);
        assertThat(turns.holder(USER)).as("그 카드도 이어 가지 않고 닫혔다").contains("turn:9");
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"다른 사용자", "다른 대화", "하위 작업", "없는 실행"})
    @DisplayName("화면이 보낸 실행 번호가 이 대화의 답이 아니면 자리를 넘기지 않는다")
    void keepsSeatOfUnrelatedOrigin(String origin) {
        switch (origin) {
            case "다른 사용자" -> execution(5L, 2L, CONVERSATION, null);
            case "다른 대화" -> execution(5L, USER, 8L, null);
            case "하위 작업" -> execution(5L, USER, CONVERSATION, 7L);
            default -> when(executions.findById(5L)).thenReturn(Optional.empty());
        }

        seats.started(USER, CONVERSATION, List.of(5L), 42L);

        assertThat(turns.holder(USER)).contains("turn:5");
    }


    private void execution(Long id, Long userId, Long conversationId, Long subtaskId) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.userId()).thenReturn(userId);
        when(execution.conversationId()).thenReturn(conversationId);
        when(execution.subtaskId()).thenReturn(subtaskId);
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
            Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15));
        return new BrowserTurns(charge, holders, mock(ApplicationEventPublisher.class), LiveProperties.fixed(BrowserTurnProperties.class, properties),
            clock, mock(BrowserScreenLifecycle.class));
    }
}
