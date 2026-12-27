package com.bifos.assistant.orchestration.trace.application;

import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * MCP 호출 하나가 어느 FOS 실행(origin 실행)에 속하는지 정한다. 판정 순서는 ADR-037 의 「판정 순서」 다.
 *
 * <p>호출한 session 의 등록이 있으면 그 줄의 origin 실행이다. origin 실행이 끝났어도 쓰되, origin 실행이나 그
 * 실행 트리의 루트 실행이 {@code CANCELLED} 면 거절한다. 하위 에이전트는 부모 turn 이 끝난 뒤에도 돌 수 있고, 그때
 * 최근 실행을 고르면 다른 turn 이나 다른 사용자로 돈다. 중지해도 그 하위 에이전트는 계속 돌 수 있어, 사용자가 멈춘
 * turn 의 권한을 쓰지 못하게 막는다. 위임한 자식은 제 session 으로 돌아 origin 이 되고, 루트 turn 을 멈출 때 이미 끝난
 * 자식은 {@code CANCELLED} 가 되지 않으므로 루트도 본다. 루트와 origin 사이의 중간 실행은 보지 않는다.
 * {@code FAILED} 는 서버가 다시 떠 끝낸 경우가 섞여 있어 그대로 쓴다.
 * 등록이 없으면 호출한 session 이 루트 session 과 같을 때만 루트에서 도는 실행 하나를 찾는다. 둘이 다른데 등록이
 * 없으면 등록이 빠진 하위 에이전트와 압축 교체된 최상위 session 을 나눌 수 없어 추측하지 않고 거절한다.
 *
 * <p>{@code mcp} 패키지를 모르게 하려고 문자열 셋을 받는다. 실패는 서명이 틀렸을 때와 같은
 * {@link ErrorCode#MCP_CALL_CONTEXT_INVALID} 하나다. 이유는 로그에만 남기고 사용자 번호와 session 값은 적지 않는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SessionOwnerResolver {

    private final HermesSessionBindingRepository bindings;
    private final AgentExecutionRepository executions;
    private final DelegationParentResolver parents;
    private final LoginJudgeExecutions judges;


    /**
     * @param profileName 토큰이 증명한 profile
     * @param rootSessionId {@code _fos_ctx} 에서 서명을 확인한 루트 session
     * @param sessionId {@code _fos_ctx} 에서 서명을 확인한, 도구를 부른 session
     * @throws ApiException {@link ErrorCode#MCP_CALL_CONTEXT_INVALID}. origin 실행을 정하지 못했을 때
     */
    public AgentExecution resolve(String profileName, String rootSessionId, String sessionId) {
        if (isBlank(profileName) || isBlank(rootSessionId) || isBlank(sessionId)) {
            throw reject(profileName, "profile 이나 session 이 비었다");
        }
        Optional<HermesSessionBinding> binding = bindings.findByProfileNameAndSessionId(profileName, sessionId);
        if (binding.isPresent()) {
            if (!binding.get().rootSessionId().equals(rootSessionId)) {
                throw reject(profileName, "등록의 루트가 서명한 루트와 다르다");
            }
            AgentExecution origin = executions
                .findById(binding.get().originExecutionId())
                .orElseThrow(() -> reject(profileName, "등록의 origin 실행이 없다"));
            // 중지해도 Hermes 하위 에이전트는 계속 돌 수 있다. 사용자가 멈춘 turn 의 권한을 그 자식이 쓰지 못하게 한다.
            if (origin.status() != ExecutionStatus.RUNNING && judges.judgeSession(profileName, rootSessionId, sessionId)) {
                throw reject(profileName, "끝난 판단 실행이다");
            }
            if (origin.status() == ExecutionStatus.CANCELLED) {
                throw reject(profileName, "중지된 origin 실행이다 ORIGIN_CANCELLED");
            }
            if (rootCancelled(origin)) {
                throw reject(profileName, "origin 실행 트리의 루트가 중지됐다 ORIGIN_CANCELLED");
            }
            return origin;
        }
        if (sessionId.equals(rootSessionId)) {
            AgentExecution origin = parents.resolve(profileName, rootSessionId);
            if (rootCancelled(origin)) {
                throw reject(profileName, "origin 실행 트리의 루트가 중지됐다 ORIGIN_CANCELLED");
            }
            return origin;
        }
        throw reject(profileName, "등록이 없는 하위 session 이다 SUBAGENT_SESSION_UNREGISTERED");
    }


    /**
     * {@link #resolve} 와 같고, 그 session 이 지금 도는지까지 본다. 연결 값 받기가 쓴다(docs/features/platform/user-secret-store/design.md 의
     * 「지금 도는 실행」). 루트 session 은 {@code RUNNING} 인 실행만 받는 판정이 이미 본다. 등록된 하위 에이전트 session 은 끝 소식이 없고
     * 등록 뒤 내장 위임 기한({@link NativeDelegationSweep#DEADLINE})이 지나지 않았을 때만 돈다고 본다.
     *
     * @return 정하지 못했거나 지금 돌지 않으면 빈 값이다. 까닭은 {@link #resolve} 가 로그에 남긴다
     */
    public Optional<AgentExecution> resolveRunning(String profileName, String rootSessionId, String sessionId, Instant now) {
        final AgentExecution origin;
        try {
            origin = resolve(profileName, rootSessionId, sessionId);
        } catch (ApiException ex) {
            return Optional.empty();
        }
        Optional<HermesSessionBinding> binding = bindings.findByProfileNameAndSessionId(profileName, sessionId);
        if (binding.isEmpty()) {
            return Optional.of(origin);
        }
        boolean live = binding.get().stoppedAt() == null
            && binding.get().createdAt().plus(NativeDelegationSweep.DEADLINE).isAfter(now);
        return live ? Optional.of(origin) : Optional.empty();
    }


    /** 그 session 이 origin 실행에서 시작한 하위 에이전트로 등록됐는가. 하위 에이전트가 받은 글은 부모 session 의 맥락에 들어가지 않는다. */
    public boolean subagentSession(AgentExecution origin, String sessionId) {
        return bindings.findByProfileNameAndSessionId(origin.profileName(), sessionId).isPresent();
    }


    /**
     * 그 실행의 트리 루트가 사람이 없는 실행(예약 작업, 먼저 살펴보기)인가. 위임 자식은 루트로 판정한다. 루트 줄을 찾지 못하면
     * 사람이 없는 쪽으로 본다. 도구 판정이 닫히는 쪽으로 읽게 한다.
     */
    public boolean unattendedTree(AgentExecution execution) {
        Long rootId = execution.treeRootId();
        return executions.countUnattendedIn(List.of(rootId)) > 0 || !executions.existsById(rootId);
    }


    /** 루트가 중지됐는지 본다. 판단은 원래 실행(부모)이 중지된 경우에도 도구를 부르지 못한다. */
    public boolean rootCancelled(AgentExecution origin) {
        Long rootId = origin.rootExecutionId();
        if (rootId != null && !rootId.equals(origin.id()) && cancelled(rootId)) {
            return true;
        }
        Long parentId = origin.parentExecutionId();
        return parentId != null && !parentId.equals(rootId)
            && judges.judgeSession(origin.profileName(), origin.hermesSessionId(), origin.hermesSessionId())
            && cancelled(parentId);
    }


    private boolean cancelled(Long id) {
        return executions.findById(id).map(row -> row.status() == ExecutionStatus.CANCELLED).orElse(false);
    }


    /** 이유는 로그에만 남긴다. 밖으로 나가는 문구는 서명 실패와 같다. */
    private static ApiException reject(String profileName, String reason) {
        log.warn("MCP 호출의 origin 실행을 정하지 못했다 profile={} reason={}", profileName, reason);
        return new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "call context is invalid");
    }


    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
