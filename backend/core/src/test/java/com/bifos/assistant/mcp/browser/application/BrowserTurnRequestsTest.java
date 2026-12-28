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
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.browser.lock.application.dto.BrowserBusyWork;
import com.bifos.assistant.browser.lock.application.dto.BrowserWork;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder.Kind;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder.State;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 차례 청하기의 사유별 글을 본다. */
class BrowserTurnRequestsTest {

    private static final Long USER = 7L;
    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");

    private final BrowserTurns turns = mock(BrowserTurns.class);
    private final BrowserTurnSeats seats = mock(BrowserTurnSeats.class);
    private final BrowserOwnership ownership = mock(BrowserOwnership.class);
    private final LiveProperties<HermesProperties> hermes = hermes();
    private final BrowserTurnRequests requests = new BrowserTurnRequests(turns,
        LiveProperties.fixed(BrowserTurnProperties.class, new BrowserTurnProperties(Duration.ofSeconds(20), Duration.ofMinutes(5),
            Duration.ofMinutes(1), Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5))),
        seats, ownership, hermes, Clock.fixed(NOW, ZoneOffset.UTC));


    @Test
    @DisplayName("사람이 쥔 동안 하위 작업은 멈추라는 글을, 대화의 답은 기다리라는 글을 받는다")

    void humanReasonTexts() {
        when(turns.request(anyLong(), anyString(), any(), anyBoolean())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));

        assertThat(requests.refusal(execution(4L))).contains(BrowserTurnRequests.SUBTASK_HUMAN);
        assertThat(requests.refusal(execution(null))).contains(BrowserTurnRequests.TURN_HUMAN);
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


    @Test
    @DisplayName("쥔 일은 종류, 감싼 이름, 상태, 대화 링크로 주고 하위 작업에는 주지 않는다")
    void holderTellsNameStateAndLink() {
        UUID conversation = UUID.randomUUID();
        when(ownership.busy(USER, "turn:30")).thenReturn(Optional.of(new BrowserBusyWork(null, new BrowserWork("쇼핑몰 로그인", conversation, UUID.randomUUID()), true, 1)));

        BrowserHolder holder = requests.holder(execution(null)).orElseThrow();

        assertThat(holder).isEqualTo(new BrowserHolder(Kind.CARD, ExternalData.wrap("쇼핑몰 로그인"), State.AWAITING_USER, "/chat/" + conversation, 1));
        assertThat(requests.holder(execution(4L))).isEmpty();
        assertThat(BrowserTurnRequests.guide(holder, BrowserTurnReason.HUMAN)).contains("link 의 대화에 있는 카드를 끝내거나 그만두면 풀린다", "네가 정한다");
        assertThat(BrowserTurnRequests.guide(holder, BrowserTurnReason.GAVE_UP)).contains("holder").doesNotContain("더 기다릴지");
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource({"subtask:3, SUBTASK", "turn:5, CONVERSATION", "action:0b0e8a4e-6f0e-4a55-9b7f-000000000001, APPROVED_ACTION"})
    @DisplayName("차례를 쥔 일의 종류는 열쇠로 정하고, 하는 중이면 사용자가 할 일이 없다고 안내한다")
    void holderKindFollowsKey(String key, Kind kind) {
        when(ownership.busy(USER, "turn:30")).thenReturn(Optional.of(new BrowserBusyWork(key, new BrowserWork("일", null, null), false, 0)));

        BrowserHolder holder = requests.holder(execution(null)).orElseThrow();

        assertThat(holder).isEqualTo(new BrowserHolder(kind, ExternalData.wrap("일"), State.WORKING, null, null));
        assertThat(BrowserTurnRequests.guide(holder, BrowserTurnReason.OTHER)).contains("사용자가 할 일은 없다");
    }


    @Test
    @DisplayName("이름을 찾지 못하면 상태만 주고, 쥔 일을 읽다가 실패하면 비워 거절은 그대로 나간다")
    void holderWithoutNameOrFailure() {
        when(ownership.busy(USER, "turn:30")).thenReturn(Optional.of(new BrowserBusyWork("turn:9", null, false, 0)))
            .thenThrow(new IllegalStateException("db"));

        assertThat(requests.holder(execution(null))).contains(new BrowserHolder(null, null, State.WORKING, null, null));
        assertThat(requests.holder(execution(null))).isEmpty();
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


    @Test
    @DisplayName("다른 일이 확인을 기다리며 브라우저를 쥐었으면, 대화의 비서에게 앞서 본 상태 대신 지금 무엇을 기다리는지 다시 읽고 말하게 한다")
    void heldTurnAsksToReadCurrentState() {
        assertThat(BrowserTurnRequests.text(BrowserTurnReason.HELD, false)).contains("browser_turn_wait", "agent_status", "앞서 본 상태는 바뀌었을 수 있다");
        assertThat(BrowserTurnRequests.text(BrowserTurnReason.HELD, true)).as("하위 작업은 다른 일의 상태를 말하지 않는다").doesNotContain("agent_status");
        assertThat(BrowserTurnRequests.text(BrowserTurnReason.OTHER, false)).as("사람을 기다리지 않는 일").doesNotContain("agent_status");
    }
}
