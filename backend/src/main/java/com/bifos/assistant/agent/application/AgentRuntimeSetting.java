package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 에이전트의 런타임을 바꾸고, Hermes 가 아닌 런타임으로 남아도 되는 에이전트인지 본다
 * (docs/features/platform/runtime-abstraction/spec.md DECISION14, DECISION18).
 *
 * <p>관리자 경로만 부른다. 저장과 트랜잭션은 부르는 쪽이 맡는다.
 */
@Service
@RequiredArgsConstructor
public class AgentRuntimeSetting {

    private final AgentRuntimes runtimes;


    /**
     * 접근 범위와 주인을 이미 바꾼 에이전트에 부른다. 그래서 런타임을 건드리지 않는 수정도 새 런타임의 에이전트를 그룹에 공개하거나 다른
     * 사용자에게 넘기지 못한다. Hermes 로 되돌리는 것은 늘 된다. 서버 설정에서 꺼 둔 런타임은 새로 고르지 못한다.
     *
     * @param runtime 새 런타임의 이름. 비어 있으면 지금 값을 그대로 둔다
     * @param adminUserId 요청한 관리자
     * @param evaluationUserId 그 그룹의 평가 전용 사용자. 없으면 null
     */
    public void apply(Agent agent, String runtime, Long adminUserId, Long evaluationUserId) {
        RuntimeKind next = runtime == null || runtime.isBlank() ? agent.runtime() : kindOf(runtime);
        if (next != RuntimeKind.HERMES) {
            Long owner = agent.ownerUserId();
            boolean ownedByAdminOrEvaluation = owner != null && (owner.equals(adminUserId) || owner.equals(evaluationUserId));
            if (agent.visibility() != AgentVisibility.PRIVATE || !ownedByAdminOrEvaluation) {
                throw new ApiException(
                    ErrorCode.AGENT_RUNTIME_NOT_ALLOWED,
                    "only a private agent of the admin or the evaluation user can leave Hermes");
            }
            if (next != agent.runtime() && !runtimes.supports(next)) {
                throw new ApiException(ErrorCode.AGENT_RUNTIME_NOT_ALLOWED, "this runtime is turned off");
            }
        }
        agent.changeRuntime(next);
    }


    private static RuntimeKind kindOf(String runtime) {
        try {
            return RuntimeKind.valueOf(runtime.strip().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "no such runtime");
        }
    }
}
