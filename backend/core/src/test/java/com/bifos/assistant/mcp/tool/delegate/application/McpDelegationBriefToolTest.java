package com.bifos.assistant.mcp.tool.delegate.application;

import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegationBrief;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class McpDelegationBriefToolTest {
    private final CurrentUser owner = new CurrentUser(7L, "user@example.com", "사용자", 1L, UserRole.MEMBER);
    private final AgentExecution origin = mock(AgentExecution.class);
    private final WorkDelegations works = mock(WorkDelegations.class);
    private final AgentDelegationService delegations = mock(AgentDelegationService.class);
    private final DelegationWaiter waiter = mock(DelegationWaiter.class);
    private final SentTextAttachments sentTexts = mock(SentTextAttachments.class);
    private final ExecutionProgress progress = mock(ExecutionProgress.class);


    @Test
    @DisplayName("그냥 맡기는 길도 소유자와 원래 지시, 기다리지 않는 선택을 유지하고 선택 브리프에는 원문 넘기기 권한이 없다")
    void keepsPlainDelegationAsynchronous() {
        when(origin.profileName()).thenReturn("assistant");
        when(works.kindOf(origin)).thenReturn(WorkOrigin.PLAIN);
        when(delegations.delegate(eq(owner), eq(origin), any(), eq("worker"), any(), eq(null), any(), any()))
            .thenReturn(DelegationResult.started(5L, ExecutionStatus.RUNNING));
        var tools = DelegateToolBeans.builder().works(works).delegations(delegations).waiter(waiter).sentTexts(sentTexts).progress(progress).build().delegate();
        var caller = new McpCaller(owner, origin, new McpCallContext("root", "root", "call_1"));
        var noWait = JsonMapper.builder().build().readTree("false");
        var brief = new DelegationBrief("합성 목표", "변경 금지", "앱 전용이면 멈춤", "요약");
        var result = tools.call(caller, new AgentDelegateArguments("worker", " 기존 조회 ", null, noWait, null, null, brief));
        assertThat(result.error()).isFalse();
        ArgumentCaptor<DelegationGuidance> sent = ArgumentCaptor.forClass(DelegationGuidance.class);
        verify(delegations).delegate(eq(owner), eq(origin), any(), eq("worker"), eq(" 기존 조회 "), eq(null), eq(" 기존 조회 "), sent.capture());
        assertThat(sent.getValue().text()).contains("합성 목표", "변경 금지", "앱 전용이면 멈춤", "요약").doesNotContain(" 기존 조회 ");
        assertThat(result.text()).contains("RUNNING");
        verify(waiter, never()).await(any(), any());
        verifyNoInteractions(sentTexts);
    }


    @Test
    @DisplayName("맡기기가 거절되면 브리프가 있어도 같은 소유자와 기존 거절을 사용한다")
    void briefDoesNotGrantPermission() {
        when(origin.profileName()).thenReturn("assistant");
        when(works.kindOf(origin)).thenReturn(WorkOrigin.PLAIN);
        when(delegations.delegate(eq(owner), eq(origin), any(), eq("worker"), any(), eq(null), any(), any()))
            .thenReturn(DelegationResult.rejected(DelegationResult.Failure.AGENT_UNAVAILABLE));
        var tools = DelegateToolBeans.builder().works(works).delegations(delegations).waiter(waiter).sentTexts(sentTexts).progress(progress).build().delegate();
        var caller = new McpCaller(owner, origin, new McpCallContext("root", "root", "call_2"));
        var result = tools.call(caller, new AgentDelegateArguments("worker", "조회", null, null, null, null,
            new DelegationBrief("합성 목표", null, null, null)));
        assertThat(result.error()).isTrue();
        assertThat(result.text()).contains("AGENT_UNAVAILABLE").doesNotContain("합성 목표");
        verifyNoInteractions(waiter, sentTexts);
    }
}
