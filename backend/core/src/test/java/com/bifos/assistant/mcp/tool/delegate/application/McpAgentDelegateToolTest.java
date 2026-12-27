package com.bifos.assistant.mcp.tool.delegate.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentDelegateTool;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpAgentDelegateToolTest {
    private final CurrentUser user = new CurrentUser(7L, "user@example.com", "사용자", 1L, UserRole.MEMBER);
    private final AgentExecution parent = mock(AgentExecution.class);
    private final WorkDelegations works = mock(WorkDelegations.class);
    private final DelegationWaiter waiter = mock(DelegationWaiter.class);
    private final WorkViews views = mock(WorkViews.class);
    private final McpAgentDelegateTool tools = DelegateToolBeans.builder().works(works).waiter(waiter).views(views).build().delegate();


    @BeforeEach
    void setUp() {
        when(parent.profileName()).thenReturn("assistant");
        when(works.kindOf(parent)).thenReturn(WorkOrigin.WORK);
        when(works.createSingle(eq(user), eq(parent), any(), eq("worker"), eq("조회"), eq(null), any(), eq(Map.of()))).thenReturn(WorkCreated.saved(1L, List.of(1L)));
    }


    @Test
    @DisplayName("자동 답이 먼저 받은 실패는 도구에서 까닭을 중복 전달하지 않고 다음 차례에 결과가 온다고 알린다")
    void alreadyDeliveredFailureComesInLaterTurn() {
        WorkLine failure = new WorkLine(1L, 1L, "조회", "worker", SubtaskStatus.FAILED, List.of(), null, null, null, false, false, false);
        when(waiter.awaitWork(parent, 1L)).thenReturn(new WorkWait(List.of(failure), true, true, false, false));

        assertThat(delegate()).contains("다음 차례에 따로 온다").doesNotContain("한 번만 다시 맡기거나 직접");
    }


    @Test
    @DisplayName("맡긴 답이 결과를 바로 받으면 결제를 넘긴 일의 남은 결제 안내를 함께 준다")
    void deliveredResultCarriesRemainingPaymentNote() {
        WorkLine done = new WorkLine(1L, 1L, "조회", "worker", SubtaskStatus.SUCCEEDED, List.of(), null, "관리비를 냈다", null, false, false, false);
        when(waiter.awaitWork(parent, 1L)).thenReturn(new WorkWait(List.of(done), true, true, false, true));
        when(views.remainingPaymentNote(1L)).thenReturn(Optional.of("남은 결제 안내"));

        assertThat(delegate()).contains("관리비를 냈다", "남은 결제 안내");
    }


    @Test
    @DisplayName("구매를 맡기지 않은 일이 구매 단추 앞에서 멈춘 실패를 바로 받으면, 다시 맡기거나 직접 하라는 안내 대신 읽은 데까지 답하게 한다")
    void blockedPurchaseFailureIsAnsweredNotRedelegated() {
        WorkLine failure = new WorkLine(1L, 1L, "조회", "worker", SubtaskStatus.FAILED, List.of(), null, "누르지 못했다", null, false, false, true);
        when(waiter.awaitWork(parent, 1L)).thenReturn(new WorkWait(List.of(failure), true, true, false, true));

        assertThat(delegate()).contains("사용자가 부탁하지 않은 구매 단추라 누르지 않았다").doesNotContain("한 번만 다시 맡기거나 직접");
    }


    @Test
    @DisplayName("구매 단추 앞에서 멈춘 일과 다른 까닭으로 실패한 일이 섞이면, 나머지 실패에만 다시 맡기는 안내를 준다")
    void mixedFailureKeepsRedelegationForOthers() {
        WorkLine blocked = new WorkLine(1L, 1L, "조회", "worker", SubtaskStatus.FAILED, List.of(), null, "누르지 못했다", null, false, false, true);
        WorkLine other = new WorkLine(2L, 1L, "조사", "worker", SubtaskStatus.FAILED, List.of(), null, "찾지 못했다", null, false, false, false);
        when(waiter.awaitWork(parent, 1L)).thenReturn(new WorkWait(List.of(blocked, other), true, true, false, true));

        assertThat(delegate()).contains("사용자가 부탁하지 않은 구매 단추라 누르지 않았다", "나머지 실패는", "한 번만 다시 맡기거나 직접");
    }


    private String delegate() {
        var caller = new McpCaller(user, parent, new McpCallContext("root", "root", "call_1"));
        return tools.call(caller, new AgentDelegateArguments("worker", "조회", null, null, null, null)).toString();
    }
}
