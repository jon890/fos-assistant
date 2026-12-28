package com.bifos.assistant.mcp.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.UUID;
import java.util.List;
import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.orchestration.trace.application.DelegationParentResolver;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.HexFormat;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 서명이 맞아도 요청자 판정이 거절하는 Control Plane 도구 호출을 고정한다.
 *
 * <p>서명이 맞고 origin 실행도 찾았는데 거절하는 경우라, 서명이 틀린 호출과 같은 코드로 답하는지를 함께 본다.
 */
class McpCallerResolverTest {

    private static final String TOKEN = "test-mcp-token-0001";
    private static final String PROFILE = "connector-profile";
    private static final String ROOT_SESSION_ID = "fos-00000000-0000-4000-8000-000000000001";
    private static final McpToolName TOOL = McpToolName.MEMORY_READ;
    private static final Long AGENT_ID = 7L;
    private static final Long USER_ID = 11L;

    private final SessionOwnerResolver owners = mock(SessionOwnerResolver.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final AgentExecution origin = mock(AgentExecution.class);
    private final McpPrincipal principal = new McpPrincipal(1L, PROFILE, AgentTokenService.hash(TOKEN));
    private final DelegationParentResolver parents = mock(DelegationParentResolver.class);
    private final McpCallerResolver resolver = new McpCallerResolver(owners, users, parents, mock(AgentExecutionRepository.class),
        mock(TypedMessages.class));


    @BeforeEach
    void setUp() {
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(USER_ID);
        when(user.email()).thenReturn("owner@example.com");
        when(user.displayName()).thenReturn("가");
        when(user.groupId()).thenReturn(1L);
        when(user.role()).thenReturn(UserRole.MEMBER);
        when(users.findById(USER_ID)).thenReturn(Optional.of(user));
        when(origin.userId()).thenReturn(USER_ID);
        when(origin.agentId()).thenReturn(AGENT_ID);
        when(owners.resolve(PROFILE, ROOT_SESSION_ID, ROOT_SESSION_ID)).thenReturn(origin);
    }


    @Test
    @DisplayName("합성 실행의 서명이 맞아도 주소 열기와 다른 도구, 일반 사용자로 바꾸기는 거절한다")
    void syntheticCallerOnlyUsesIsolatedTools() {
        String root = RunSession.syntheticSession(RunSession.newQualitySessionId(UUID.randomUUID()));
        when(owners.resolve(PROFILE, root, root)).thenReturn(origin);
        when(origin.hermesSessionId()).thenReturn(root);
        McpToolName read = McpToolName.BROWSER_PAGE_READ;
        assertThatThrownBy(() -> resolver.resolve(principal, read, McpCallSigner.context(TOKEN, read.wire(), root)))
            .isInstanceOf(ApiException.class);
        var evaluation = users.findById(USER_ID).orElseThrow();
        when(evaluation.evaluation()).thenReturn(true);
        assertThat(resolver.resolve(principal, read, McpCallSigner.context(TOKEN, read.wire(), root)).originExecution()).isSameAs(origin);
        McpToolName handoff = McpToolName.BROWSER_HANDOFF;
        assertThat(resolver.resolve(principal, handoff, McpCallSigner.context(TOKEN, handoff.wire(), root)).originExecution()).isSameAs(origin);
        for (McpToolName name : List.of(McpToolName.PAYMENT_HANDOFF, McpToolName.PAYMENT_ORDERS_REPORT, McpToolName.BROWSER_PAGE_OPEN, McpToolName.BROWSER_PAGE_SCREENSHOT, McpToolName.APPROVAL_RESUME, McpToolName.AGENT_DELEGATE, McpToolName.MEMORY_READ,
            McpToolName.ACCOUNT_LIST, McpToolName.ACCOUNT_SAVE, McpToolName.ACCOUNT_CARD)) {
            assertThatThrownBy(() -> resolver.resolve(principal, name, McpCallSigner.context(TOKEN, name.wire(), root))).isInstanceOf(ApiException.class);
        }
    }


    @Test
    @DisplayName("압축한 최상위 session은 현재 루트를 쓰고 하위 session은 origin을 유지한다")
    void inspectUsesCurrentRootForProvenTopLevelCompressionAndKeepsSubagentOrigin() {
        String session = "compressed-session";
        var ctx = JsonMapper.builder().build().createObjectNode();
        ctx.put("v", 1)
            .put("root_session_id", ROOT_SESSION_ID)
            .put("session_id", session)
            .put("tool_call_id", "actual")
            .put(
                "sig",
                HexFormat.of()
                    .formatHex(McpCallContext.hmac(
                        principal.tokenHash(),
                        String.join(
                            "\n",
                            "v1",
                            "attachment_inspect",
                            ROOT_SESSION_ID,
                            session,
                            "actual"))));
        AgentExecution past = mock(AgentExecution.class);
        when(past.userId()).thenReturn(USER_ID);
        when(parents.resolve(PROFILE, ROOT_SESSION_ID)).thenReturn(origin);
        when(owners.resolve(PROFILE, ROOT_SESSION_ID, ROOT_SESSION_ID)).thenReturn(past);
        when(owners.resolve(PROFILE, ROOT_SESSION_ID, session)).thenReturn(past);
        assertThat(resolver.resolveAttachmentInspection(principal, ctx, true).originExecution())
            .isSameAs(origin);
        assertThat(resolver.resolveAttachmentInspection(principal, ctx, false).originExecution())
            .isSameAs(past);
        when(owners.rootCancelled(origin)).thenReturn(true);
        assertThatThrownBy(() -> resolver.resolveAttachmentInspection(principal, ctx, true)).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("origin 실행의 에이전트가 일반 에이전트이면 요청자는 origin 실행의 사용자다")
    void resolvesOriginUserForOrdinaryAgentRun() {

        McpCaller caller = resolver.resolve(principal, TOOL, signedContext());

        assertThat(caller.user().id()).as("요청자의 사용자 번호").isEqualTo(USER_ID);
        assertThat(caller.originExecution()).isSameAs(origin);
    }


    @Test
    @DisplayName("origin 실행의 에이전트 행이 없으면 거절하지 않는다")
    void doesNotRejectWhenAgentRowIsMissing() {

        McpCaller caller = resolver.resolve(principal, TOOL, signedContext());

        assertThat(caller.user().id()).as("요청자의 사용자 번호").isEqualTo(USER_ID);
    }


    @Test
    @DisplayName("origin 실행에 에이전트 번호가 없으면 거절하지 않는다")
    void doesNotRejectWhenOriginHasNoAgentId() {
        when(origin.agentId()).thenReturn(null);

        McpCaller caller = resolver.resolve(principal, TOOL, signedContext());

        assertThat(caller.user().id()).as("요청자의 사용자 번호").isEqualTo(USER_ID);
    }


    private static JsonNode signedContext() {
        return McpCallSigner.context(TOKEN, TOOL.wire(), ROOT_SESSION_ID);
    }


    private static Agent agent() {
        return Agent.of(
            "calendar",
            "일정",
            PROFILE,
            "http://agent-runtime.test/p/calendar",
            CostMode.SUBSCRIPTION,
            CredentialScope.DEDICATED,
            USER_ID);
    }


    @Test
    @DisplayName("예약 작업이 시킨 쓰기를 읽는 판단의 session 은 어떤 도구도 부르지 못한다")
    void directedWriteJudgeCannotCallTools() {
        String root = RunSession.newDirectedWriteJudgeSession();
        when(owners.resolve(PROFILE, root, root)).thenReturn(origin);
        when(origin.hermesSessionId()).thenReturn(root);

        for (McpToolName name : List.of(TOOL, McpToolName.TASK_CREATE, McpToolName.BROWSER_PAGE_OPEN)) {
            assertThatThrownBy(() -> resolver.resolve(principal, name, McpCallSigner.context(TOKEN, name.wire(), root))).isInstanceOf(ApiException.class);
        }
    }
}
