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
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.mcp.application.port.BrowserTakenNotices;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 차례 청하기의 사유별 글과 가져간 일의 넘기기 적기를 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「가져오기와 멈춤」 이다. */
class BrowserTurnRequestsTest {

    private static final Long USER = 7L;
    private static final HumanCharge TAKEN = new HumanCharge(true, false, Instant.EPOCH, Instant.EPOCH.plusSeconds(60), null);

    private final BrowserTurns turns = mock(BrowserTurns.class);
    private final BrowserTakenNotices notices = mock(BrowserTakenNotices.class);
    private final BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
    private final BrowserTurnRequests requests = new BrowserTurnRequests(turns,
        LiveProperties.fixed(BrowserTurnProperties.class, new BrowserTurnProperties(Duration.ofSeconds(20), Duration.ofMinutes(5),
            Duration.ofMinutes(1), Duration.ofMinutes(3), Duration.ofSeconds(15))),
        mock(EarlierLoginCards.class), notices, new BrowserLoginHold(), charge);


    @Test
    @DisplayName("사람이 쥔 동안 하위 작업은 멈추라는 글을, 대화의 답은 기다리라는 글을 받고 넘기기는 적지 않는다")
    void humanReasonTexts() {
        when(turns.request(anyLong(), anyString(), any(), anyBoolean())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));

        assertThat(requests.refusal(execution(4L))).contains(BrowserTurnRequests.SUBTASK_HUMAN);
        assertThat(requests.refusal(execution(null))).contains(BrowserTurnRequests.TURN_HUMAN);
        verify(notices, never()).record(any(), any());
    }


    @Test
    @DisplayName("가져간 일의 다음 호출은 가져오기가 아직 있으면 넘기기를 한 번 적고 짧게 끝내라는 글을 받는다")
    void takenRecordsNotice() {
        AgentExecution caller = execution(null);
        when(turns.request(anyLong(), anyString(), any(), anyBoolean())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.TAKEN, 0));
        when(charge.read(USER)).thenReturn(TAKEN);

        assertThat(requests.refusal(caller)).contains(BrowserTurnRequests.TAKEN);
        verify(notices, times(1)).record(caller, null);
    }


    @Test
    @DisplayName("TAKEN 을 받은 사이 돌려주기가 먼저 끝났으면 넘기기를 적지 않고 차례를 다시 청해 이어 간다")
    void givenBackBeforeNoticeContinues() {
        when(turns.request(anyLong(), anyString(), any(), anyBoolean()))
            .thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.TAKEN, 0), BrowserTurnAnswer.GRANTED);
        when(charge.read(USER)).thenReturn(HumanCharge.NOBODY);

        assertThat(requests.refusal(execution(null))).isEmpty();
        verify(notices, never()).record(any(), any());
    }


    @Test
    @DisplayName("다른 일이 쓰는 중이면 앞에 선 수를 붙인 기다림 글이고, 사람이 쥐었으면 돌려달라는 글이다")
    void waitingTexts() {
        assertThat(BrowserTurnRequests.waitingText(2, false)).isEqualTo("다른 작업이 브라우저를 쓰는 중이에요 · 앞에 2건");
        assertThat(BrowserTurnRequests.waitingText(0, false)).isEqualTo("다른 작업이 브라우저를 쓰는 중이에요");
        assertThat(BrowserTurnRequests.waitingText(1, true)).isEqualTo("브라우저를 돌려주시면 이어 할게요");
    }


    private static AgentExecution execution(Long subtaskId) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(31L);
        when(execution.userId()).thenReturn(USER);
        when(execution.treeRootId()).thenReturn(30L);
        when(execution.subtaskId()).thenReturn(subtaskId);
        when(execution.conversationId()).thenReturn(3L);
        return execution;
    }
}
