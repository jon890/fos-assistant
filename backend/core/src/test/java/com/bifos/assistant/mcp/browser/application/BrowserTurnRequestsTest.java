package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.mcp.browser.application.port.EarlierLoginCards;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 차례 청하기의 사유별 글을 본다. */
class BrowserTurnRequestsTest {

    private static final Long USER = 7L;
    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");

    private final BrowserTurns turns = mock(BrowserTurns.class);
    private final BrowserTurnSeats seats = mock(BrowserTurnSeats.class);
    private final LiveProperties<HermesProperties> hermes = hermes();
    private final EarlierLoginCards cards = mock(EarlierLoginCards.class);
    private final BrowserTurnRequests requests = new BrowserTurnRequests(turns,
        LiveProperties.fixed(BrowserTurnProperties.class, new BrowserTurnProperties(Duration.ofSeconds(20), Duration.ofMinutes(5),
            Duration.ofMinutes(1), Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5))),
        seats, hermes, Clock.fixed(NOW, ZoneOffset.UTC), provider(cards));


    @Test
    @DisplayName("사람이 쥔 동안 하위 작업은 멈추라는 글을, 대화의 답은 기다리라는 글을 받는다")

    void humanReasonTexts() {
        when(turns.request(anyLong(), anyString(), any(), anyBoolean())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));

        assertThat(requests.refusal(execution(4L))).contains(BrowserTurnRequests.SUBTASK_HUMAN);
        assertThat(requests.refusal(execution(null))).contains(BrowserTurnRequests.TURN_HUMAN);
    }


    @Test
    @DisplayName("사용자가 새로 부탁한 답이 앞 답의 카드로 막히면 그 카드의 자리를 받아 차례를 받는다. 이어 가는 답과 하위 작업은 자리를 받지 않는다")
    void newRequestTakesEarlierCardSeat() {
        when(turns.request(anyLong(), anyString(), any(), anyBoolean()))
            .thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0), BrowserTurnAnswer.GRANTED);
        AgentExecution asked = execution(null);
        when(asked.questionMessageId()).thenReturn(5L);
        when(cards.yieldTo(asked)).thenReturn(true);

        assertThat(requests.refusal(asked)).as("자리를 받은 뒤 다시 청해 받는다").isEmpty();

        when(turns.request(anyLong(), anyString(), any(), anyBoolean())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));
        AgentExecution resumed = execution(null);
        AgentExecution subtask = execution(4L);
        when(subtask.questionMessageId()).thenReturn(5L);
        assertThat(requests.refusal(resumed)).contains(BrowserTurnRequests.TURN_HUMAN);
        assertThat(requests.refusal(subtask)).contains(BrowserTurnRequests.SUBTASK_HUMAN);
        verify(cards, never()).yieldTo(resumed);
        verify(cards, never()).yieldTo(subtask);
    }


    @Test
    @DisplayName("이 답이 띄운 카드나 다른 일이 쓰는 차례로 막혔으면 카드의 자리를 받지 않는다")
    void ownCardAndOtherWorkStay() {
        AgentExecution asked = execution(null);
        when(asked.questionMessageId()).thenReturn(5L);
        when(turns.request(anyLong(), anyString(), any(), anyBoolean()))
            .thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HANDED, 0), BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));

        assertThat(requests.refusal(asked)).contains(BrowserTurnRequests.TURN_HANDED);
        assertThat(requests.refusal(asked)).contains(BrowserTurnRequests.TURN_BLOCKED);
        verify(cards, never()).yieldTo(any());
    }


    @Test
    @DisplayName("도구가 도는 도중 사람이 카드로 넘겨받았으면 차례를 다시 청해, 아직 쓰는 중이면 기다리고 벌써 마쳤으면 이어 간다")
    void interruptedAsksAgain() {
        when(turns.request(anyLong(), anyString(), any(), anyBoolean()))
            .thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0), BrowserTurnAnswer.GRANTED);

        assertThat(requests.interrupted(execution(null)).reason()).isEqualTo(BrowserTurnReason.HUMAN);
        assertThat(requests.interrupted(execution(null)).granted()).isTrue();
    }


    @Test
    @DisplayName("다른 일이 쓰는 중이면 앞에 선 수를 붙인 기다림 글이고, 사람이 쥐었으면 먼저 뜬 카드를 마치면 이어 한다는 글이다")
    void waitingTexts() {
        assertThat(BrowserTurnRequests.waitingText(2, false)).isEqualTo("다른 작업이 브라우저를 쓰는 중이에요 · 앞에 2건");
        assertThat(BrowserTurnRequests.waitingText(0, false)).isEqualTo("다른 작업이 브라우저를 쓰는 중이에요");
        assertThat(BrowserTurnRequests.waitingText(1, true)).isEqualTo("먼저 뜬 카드를 마치시면 이어 할게요");
    }


    @Test
    @DisplayName("처음 기다린 때부터 10분이 지나면 기다리지 않고 포기하며 줄에서 뺀다")
    void givesUpAfterWaitLimit() {
        AgentExecution caller = execution(null);
        when(caller.startedAt()).thenReturn(NOW.minusSeconds(30));
        when(seats.waitingSince(USER, "turn:30")).thenReturn(Optional.of(NOW.minus(Duration.ofMinutes(10))));

        assertThat(requests.await(caller)).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0));
        verify(seats).giveUp(USER, "turn:30");
        verify(turns, never()).await(anyLong(), anyString(), any(), any());
    }


    @Test
    @DisplayName("대화의 답은 실행 한도가 1분 아래로 남으면 포기하고, 사람이 없는 실행은 긴 한도로 센다")
    void givesUpBeforeRunLimit() {
        when(turns.await(anyLong(), anyString(), any(), any())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));
        AgentExecution answer = execution(null);
        when(answer.startedAt()).thenReturn(NOW.minus(Duration.ofMinutes(4)));
        AgentExecution unattended = execution(null);
        when(unattended.startedAt()).thenReturn(NOW.minus(Duration.ofMinutes(4)));
        when(unattended.unattended()).thenReturn(true);

        assertThat(requests.await(answer).reason()).isEqualTo(BrowserTurnReason.GAVE_UP);
        assertThat(requests.await(unattended).reason()).isEqualTo(BrowserTurnReason.OTHER);
    }


    @SuppressWarnings("unchecked")
    private static ObjectProvider<EarlierLoginCards> provider(EarlierLoginCards cards) {
        ObjectProvider<EarlierLoginCards> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(cards);
        return provider;
    }


    private static AgentExecution execution(Long subtaskId) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(31L);
        when(execution.userId()).thenReturn(USER);
        when(execution.treeRootId()).thenReturn(30L);
        when(execution.subtaskId()).thenReturn(subtaskId);
        when(execution.conversationId()).thenReturn(3L);
        // 감싼 Long 을 돌려주는 mock 의 기본값은 0 이라 맡긴 실행이 아닌 것으로 정해 둔다
        when(execution.parentExecutionId()).thenReturn(null);
        when(execution.questionMessageId()).thenReturn(null);
        return execution;
    }


    /** 사람이 기다리는 실행의 한도는 5분, 사람이 없는 실행의 한도는 20분이다. */
    @SuppressWarnings("unchecked")
    private static LiveProperties<HermesProperties> hermes() {
        LiveProperties<HermesProperties> live = mock(LiveProperties.class);
        HermesProperties limits = mock(HermesProperties.class);
        when(limits.runTimeout()).thenReturn(Duration.ofMinutes(5));
        when(limits.backgroundRunTimeout()).thenReturn(Duration.ofMinutes(20));
        when(live.current()).thenReturn(limits);
        return live;
    }
}
