package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.testsupport.TestExecutions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 자리를 청한 답의 사유별 글과 기다림 상한을 본다. 규칙은 {@code docs/features/browser/browser-per-subtask/design.md} 의 「배정과 대기」 다. */
class BrowserTurnRequestsTest {

    private static final Long USER = 7L;
    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");
    private static final BrowserKey TURN = new BrowserKey(USER, "turn:30");

    private final BrowserTurns turns = mock(BrowserTurns.class);
    private final LiveProperties<HermesProperties> hermes = hermes();
    private final BrowserTurnRequests requests = new BrowserTurnRequests(turns,
        LiveProperties.fixed(BrowserTurnProperties.class, new BrowserTurnProperties(Duration.ofSeconds(20), Duration.ofMinutes(5),
            Duration.ofMinutes(1), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(15))),
        hermes, Clock.fixed(NOW, ZoneOffset.UTC));


    @Test
    @DisplayName("이 일이 띄운 카드가 열려 있으면 다시 부르지 말고 끝내라는 글을, 자리가 모자라면 하위 작업은 멈추고 대화의 답은 기다리라는 글을 받는다")
    void reasonTexts() {
        when(turns.request(any(), anyBoolean())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HANDED, 0));
        assertThat(requests.refusal(execution(4L))).contains(BrowserTurnRequests.HANDED);
        assertThat(requests.refusal(execution(null))).contains(BrowserTurnRequests.TURN_HANDED);

        when(turns.request(any(), anyBoolean())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));
        assertThat(requests.refusal(execution(4L))).contains(BrowserTurnRequests.SUBTASK_BLOCKED);
        assertThat(requests.refusal(execution(null))).contains(BrowserTurnRequests.TURN_BLOCKED);
    }


    @Test
    @DisplayName("하위 작업은 자기 하위 작업의 브라우저를, 대화의 답은 그 답의 브라우저를 청한다")
    void asksForItsOwnBrowser() {
        when(turns.request(any(), anyBoolean())).thenReturn(BrowserTurnAnswer.GRANTED);

        assertThat(requests.refusal(execution(4L))).isEmpty();
        assertThat(requests.refusal(execution(null))).isEmpty();

        verify(turns).request(new BrowserKey(USER, "subtask:4"), true);
        verify(turns).request(TURN, false);
    }


    @Test
    @DisplayName("기다림 글은 앞에 선 일이 있을 때만 건수를 붙인다")
    void waitingTexts() {
        assertThat(BrowserTurnRequests.waitingText(2)).isEqualTo("브라우저가 비기를 기다리고 있어요 · 앞에 2건");
        assertThat(BrowserTurnRequests.waitingText(0)).isEqualTo("브라우저가 비기를 기다리고 있어요");
    }


    @Test
    @DisplayName("처음 기다린 때부터 5분이 지나면 기다리지 않고 포기하며 줄에서 뺀다")
    void givesUpAfterWaitLimit() {
        AgentExecution caller = execution(null);
        when(caller.startedAt()).thenReturn(NOW.minusSeconds(30));
        when(turns.waitingSince(TURN)).thenReturn(Optional.of(NOW.minus(Duration.ofMinutes(5))));

        assertThat(requests.await(caller)).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0));
        verify(turns).giveUp(TURN);
        verify(turns, never()).await(any(), any());
    }


    @Test
    @DisplayName("대화의 답은 실행 한도가 1분 아래로 남으면 포기하고, 사람이 없는 실행은 긴 한도로 센다")
    void givesUpBeforeRunLimit() {
        when(turns.await(any(), any())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));
        AgentExecution answer = execution(null);
        when(answer.startedAt()).thenReturn(NOW.minus(Duration.ofMinutes(4)));
        AgentExecution unattended = execution(null);
        when(unattended.startedAt()).thenReturn(NOW.minus(Duration.ofMinutes(4)));
        when(unattended.unattended()).thenReturn(true);

        assertThat(requests.await(answer).reason()).isEqualTo(BrowserTurnReason.GAVE_UP);
        assertThat(requests.await(unattended).reason()).isEqualTo(BrowserTurnReason.OTHER);
    }


    private static AgentExecution execution(Long subtaskId) {
        AgentExecution execution = TestExecutions.execution();
        when(execution.id()).thenReturn(31L);
        when(execution.userId()).thenReturn(USER);
        when(execution.treeRootId()).thenReturn(30L);
        when(execution.subtaskId()).thenReturn(subtaskId);
        when(execution.conversationId()).thenReturn(3L);
        // 감싼 Long 을 돌려주는 mock 의 기본값은 0 이라 맡긴 실행이 아닌 것으로 정해 둔다
        when(execution.parentExecutionId()).thenReturn(null);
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


    @Test
    @DisplayName("도구가 도는 도중 사람이 카드로 넘겨받았으면 차례를 다시 청해, 아직 쓰는 중이면 끝내고 벌써 마쳤으면 이어 간다")
    void interruptedAsksAgain() {
        when(turns.request(any(), anyBoolean())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HANDED, 0), BrowserTurnAnswer.GRANTED);

        assertThat(requests.interrupted(execution(null)).reason()).isEqualTo(BrowserTurnReason.HANDED);
        assertThat(requests.interrupted(execution(null)).granted()).isTrue();
    }
}
