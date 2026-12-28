package com.bifos.assistant.mcp.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.List;
import java.util.Set;
import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.orchestration.trace.application.DelegationParentResolver;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * MCP 도구 호출의 요청자를 정한다(ADR-032).
 *
 * <p>서명 확인, origin 실행 찾기(ADR-037), 그 실행의 사용자 읽기를 차례로 한다. 토큰은 profile 만 증명하므로
 * 토큰에서 사용자를 읽지 않는다.
 *
 * <p>어느 단계에서 실패하든 밖에는 같은 {@link ErrorCode#MCP_CALL_CONTEXT_INVALID} 하나만 보인다. 서명이 틀린
 * 것과 남의 profile 이 도는 것을 밖에서 나누지 못하게 해, 다른 사용자가 지금 실행 중인지 훑어 알아내지 못하게
 * 한다. 이유는 로그에만 남기고 토큰 해시와 {@code sig} 는 적지 않는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class McpCallerResolver {
    /** 합성 평가 세션에서 받는 도구다. */
    private static final Set<McpToolName> SYNTHETIC_TOOLS = Set.of(McpToolName.TASK_KNOWLEDGE_READ, McpToolName.BROWSER_PAGE_READ, McpToolName.BROWSER_PAGE_CLICK,
        McpToolName.BROWSER_PAGE_ACT, McpToolName.BROWSER_HANDOFF);

    private final SessionOwnerResolver owners;
    private final AppUserRepository users;
    private final DelegationParentResolver parents;
    private final AgentExecutionRepository executions;
    private final TypedMessages typed;


    public boolean unattended(McpCaller caller) {
        return caller.unattended(executions::findById);
    }


    /**
     * 부탁한 사용자가 없는 실행인가. {@link McpToolRule#ATTENDED_ONLY} 도구와 멈춘 예약 작업의 켜기가 함께 쓴다. 무인 표시가 없는 실행도 있어 출처까지 본다. 예약에서
     * 이어진 답이라도 도는 중에 사용자가 직접 쓴 글이 들어갔으면 사람이 보고 부탁한 대화다.
     */
    public boolean withoutPerson(McpCaller caller) {
        return (caller.fromUnattendedWork() || unattended(caller)) && !typedInto(caller);
    }


    /** 이 답에 사용자가 직접 쓴 글이 들어갔는가. Hermes 내장 위임의 자식은 부모 실행으로 풀리지만 그 글을 받지 않으므로 session 을 견주어 뺀다. */
    private boolean typedInto(McpCaller caller) {
        return caller.context().sessionId().equals(caller.context().rootSessionId())
            && !typed.ofTurn(caller.user().id(), List.of(), List.of(caller.executionId())).isEmpty();
    }


    /**
     * @param principal 요청을 인증한 토큰
     * @param toolName 서버 쪽 도구 이름. 서명할 글에 들어간다
     * @param fosCtx 원래 도구 인자의 {@code _fos_ctx}. 없으면 null
     * @throws ApiException {@link ErrorCode#MCP_CALL_CONTEXT_INVALID}. 요청자를 정하지 못했을 때
     */
    @Transactional(readOnly = true)
    public McpCaller resolve(McpPrincipal principal, McpToolName toolName, JsonNode fosCtx) {
        return resolve(principal, toolName, fosCtx, false);
    }


    /** 원본 조회 전용이다. hook이 추가 서명한 최상위 사슬만 현재 루트 실행으로 해석한다. */
    @Transactional(readOnly = true)
    public McpCaller resolveAttachmentInspection(McpPrincipal principal, JsonNode fosCtx, boolean topLevel) {
        return resolve(principal, McpToolName.ATTACHMENT_INSPECT, fosCtx, topLevel);
    }


    private McpCaller resolve(McpPrincipal principal, McpToolName tool, JsonNode fosCtx, boolean topLevel) {
        String toolName = tool.wire();
        if (principal == null) {
            throw reject(toolName, "인증 주체가 MCP 토큰이 아니다");
        }
        McpCallContext context = McpCallContext.verify(toolName, fosCtx, principal.tokenHash());
        AgentExecution origin = topLevel
            ? parents.resolve(principal.profileName(), context.rootSessionId())
            : owners.resolve(principal.profileName(), context.rootSessionId(), context.sessionId());
        if (topLevel && owners.rootCancelled(origin)) {
            throw reject(toolName, "origin 실행 트리의 루트가 중지됐다");
        }
        if (RunSession.withoutTools(context.rootSessionId()) || RunSession.withoutTools(context.sessionId())
            || RunSession.withoutTools(origin.hermesSessionId())) {
            throw reject(toolName, "도구 없이 답하는 판단 실행이다");
        }
        AppUser user = findUser(origin.userId()).orElseThrow(() -> reject(toolName, "origin 실행의 사용자가 없다"));
        if (RunSession.synthetic(context.rootSessionId()) || RunSession.synthetic(context.sessionId())
            || RunSession.synthetic(origin.hermesSessionId())) {
            if (!user.evaluation() || !RunSession.synthetic(context.rootSessionId()) || !RunSession.synthetic(origin.hermesSessionId())
                || !SYNTHETIC_TOOLS.contains(tool)) {
                throw reject(toolName, "합성 평가 세션에서 허용하지 않는 호출이다");
            }
        }
        return new McpCaller(current(user), origin, context, origin.startedFromUnattendedWork(executions::findById));
    }


    private Optional<AppUser> findUser(Long userId) {
        return userId == null ? Optional.empty() : users.findById(userId);
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    /** 이유는 로그에만 남긴다. 밖으로 나가는 문구는 서명 실패와 같다. */
    private static ApiException reject(String toolName, String reason) {
        log.warn("MCP 호출의 요청자를 정하지 못했다 tool={} reason={}", toolName, reason);
        return new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "call context is invalid");
    }
}
