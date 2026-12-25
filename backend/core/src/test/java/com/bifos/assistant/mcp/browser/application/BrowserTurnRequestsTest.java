package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.mcp.application.port.BrowserTakenNotices;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 차례 청하기의 사유별 글과 가져간 일의 넘기기 적기를 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「가져오기와 멈춤」 이다. */
class BrowserTurnRequestsTest {

    private static final Long USER = 7L;
    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");
    private static final HumanCharge TAKEN = new HumanCharge(true, false, Instant.EPOCH, Instant.EPOCH.plusSeconds(60), null);

    private final BrowserTurns turns = mock(BrowserTurns.class);
    private final BrowserTakenNotices notices = mock(BrowserTakenNotices.class);
    private final BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
    private final BrowserTurnSeats seats = mock(BrowserTurnSeats.class);
    private final LiveProperties<HermesProperties> hermes = hermes();
    private final BrowserTurnRequests requests = new BrowserTurnRequests(turns,
        LiveProperties.fixed(BrowserTurnProperties.class, new BrowserTurnProperties(Duration.ofSeconds(20), Duration.ofMinutes(5),
            Duration.ofMinutes(1), Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5))),
        notices, new BrowserLoginHold(), charge, seats, hermes, Clock.fixed(NOW, ZoneOffset.UTC));


    @Test
    @DisplayName("사람이 쥔 동안 하위 작업은 멈추라는 글을, 대화의 답은 기다리라는 글을 받고 넘기기는 적지 않는다")
    void humanReasonTexts() {
        when(turns.request(anyLong(), anyString(), any(), anyBoolean())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));

        assertThat(requests.refusal(execution(4L))).contains(BrowserTurnRequests.SUBTASK_HUMAN);
        assertThat(requests.refusal(execution(null))).contains(BrowserTurnRequests.TURN_HUMAN);
        verify(notices, never()).record(any());
    }


    @Test
    @DisplayName("가져간 일의 다음 호출은 가져오기가 아직 있으면 넘기기를 한 번 적고 짧게 끝내라는 글을 받는다")
    void takenRecordsNotice() {
        AgentExecution caller = execution(null);
        when(turns.request(anyLong(), anyString(), any(), anyBoolean())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.TAKEN, 0));
        when(charge.read(USER)).thenReturn(TAKEN);

        assertThat(requests.refusal(caller)).contains(BrowserTurnRequests.TAKEN);
        verify(notices, times(1)).record(caller);
    }


    @Test
    @DisplayName("TAKEN 을 받은 사이 돌려주기가 먼저 끝났으면 넘기기를 적지 않고 차례를 다시 청해 이어 간다")
    void givenBackBeforeNoticeContinues() {
        when(turns.request(anyLong(), anyString(), any(), anyBoolean()))
            .thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.TAKEN, 0), BrowserTurnAnswer.GRANTED);
        when(charge.read(USER)).thenReturn(HumanCharge.NOBODY);

        assertThat(requests.refusal(execution(null))).isEmpty();
        verify(notices, never()).record(any());
    }


    @Test
    @DisplayName("도구가 도는 도중 가져갔으면 차례를 청하지 않고 멈춘 일을 한 번 적는다")
    void interruptedRecordsNotice() {
        AgentExecution caller = execution(null);
        when(charge.read(USER)).thenReturn(TAKEN);

        assertThat(requests.interrupted(caller).reason()).isEqualTo(BrowserTurnReason.TAKEN);
        verify(notices, times(1)).record(caller);
        verify(turns, never()).request(anyLong(), anyString(), any(), anyBoolean());
    }


    @Test
    @DisplayName("도구가 도는 도중 가져갔다가 답이 나가기 전에 돌려줬으면 멈춘 일을 적지 않고 차례를 다시 받는다")
    void interruptedThenGivenBackContinues() {
        when(charge.read(USER)).thenReturn(HumanCharge.NOBODY);
        when(turns.request(anyLong(), anyString(), any(), anyBoolean())).thenReturn(BrowserTurnAnswer.GRANTED);

        assertThat(requests.interrupted(execution(null)).granted()).isTrue();
        verify(notices, never()).record(any());
    }


    @Test
    @DisplayName("다른 일이 쓰는 중이면 앞에 선 수를 붙인 기다림 글이고, 사람이 쥐었으면 돌려달라는 글이다")
    void waitingTexts() {
        assertThat(BrowserTurnRequests.waitingText(2, false)).isEqualTo("다른 작업이 브라우저를 쓰는 중이에요 · 앞에 2건");
        assertThat(BrowserTurnRequests.waitingText(0, false)).isEqualTo("다른 작업이 브라우저를 쓰는 중이에요");
        assertThat(BrowserTurnRequests.waitingText(1, true)).isEqualTo("브라우저를 돌려주시면 이어 할게요");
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


    private static AgentExecution execution(Long subtaskId) {
        AgentExecution execution = mock(AgentExecution.class);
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
}
