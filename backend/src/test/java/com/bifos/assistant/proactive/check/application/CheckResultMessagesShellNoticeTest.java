package com.bifos.assistant.proactive.check.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.nextturn.application.RoomNotices;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionStatus;

@DisplayName("결과 재료가 없는 실행의 셸 사용 알림")
class CheckResultMessagesShellNoticeTest {

    private static final Instant NOW = Instant.parse("2026-12-05T03:00:00Z");

    private final ExecutionToolOutcomes toolOutcomes = mock(ExecutionToolOutcomes.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final CheckNotificationPolicy policy = mock(CheckNotificationPolicy.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final ProactiveCheckRun run = mock(ProactiveCheckRun.class);

    private final CheckResultMessages messages = new CheckResultMessages(
        toolOutcomes, null, null, null, null, null, mock(AgentService.class), mock(RoomNotices.class), notifications,
        policy, transactions, Clock.fixed(NOW, ZoneOffset.UTC));


    private void runOf(CheckTrigger trigger, Long rootId, long shellCalls, boolean noticeAllowed) {
        ProactiveCheck check = ProactiveCheck.started(1L, 2L, 3L, trigger, true, NOW);
        check.attachRoot(rootId, rootId == null ? null : "session");
        when(run.check()).thenReturn(check);
        when(run.rootExecutionId()).thenReturn(rootId);
        when(toolOutcomes.shellCalls(anyLong())).thenReturn(shellCalls);
        when(policy.unattendedNoticeAllowed(NOW)).thenReturn(noticeAllowed);
        doAnswer(invocation -> {
            invocation.<Consumer<TransactionStatus>>getArgument(0).accept(null);
            return null;
        }).when(transactions).executeWithoutResult(any());
    }


    @Test
    @DisplayName("사람이 없는 실행이 셸을 썼으면 갈 곳 없는 알림 한 건을 보낸다")
    void notifiesWhenShellWasUsed() {
        runOf(CheckTrigger.EVENT, 7L, 2, true);

        messages.notifyShellUseOnly(run);

        verify(notifications).notify(eq(1L), eq(NotificationKind.SHELL_USED), contains("2"), anyString(), eq(null));
    }


    @Test
    @DisplayName("셸을 쓰지 않았으면 알리지 않는다")
    void silentWithoutShell() {
        runOf(CheckTrigger.EVENT, 7L, 0, true);

        messages.notifyShellUseOnly(run);

        verify(notifications, never()).notify(anyLong(), any(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("조용한 시간에는 알리지 않는다")
    void silentInQuietHours() {
        runOf(CheckTrigger.SCHEDULED, 7L, 3, false);

        messages.notifyShellUseOnly(run);

        verify(notifications, never()).notify(anyLong(), any(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("사람이 단추로 연 살펴보기는 알리지 않는다")
    void silentForManualCheck() {
        runOf(CheckTrigger.MANUAL, 7L, 3, true);

        messages.notifyShellUseOnly(run);

        verify(notifications, never()).notify(anyLong(), any(), anyString(), anyString(), any());
    }
}
