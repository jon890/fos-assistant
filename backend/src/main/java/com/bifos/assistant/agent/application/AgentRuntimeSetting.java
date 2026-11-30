package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 에이전트의 런타임을 바꾸고, Hermes 가 아닌 런타임으로 남아도 되는 에이전트인지 본다
 * (docs/features/runtime-abstraction/spec.md DECISION14, DECISION18).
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
            if (!mayLeaveHermes(agent, adminUserId, evaluationUserId)) {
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


    /**
     * 관리 화면이 이 에이전트에서 고르게 할 런타임이다. {@link #apply} 가 받아 주는 값과 같다.
     *
     * <p>Hermes 와 지금 런타임은 늘 든다. 다른 런타임은 이 에이전트가 Hermes 를 떠나도 되고 서버 설정에서 켜 둔 것만 든다.
     * 순서는 {@link RuntimeKind} 의 선언 순서다.
     */
    public List<RuntimeKind> choices(Agent agent, Long adminUserId, Long evaluationUserId) {
        boolean mayLeave = mayLeaveHermes(agent, adminUserId, evaluationUserId);
        return Arrays.stream(RuntimeKind.values())
            .filter(kind -> kind == RuntimeKind.HERMES
                || kind == agent.runtime()
                || mayLeave && runtimes.supports(kind))
            .toList();
    }


    private static boolean mayLeaveHermes(Agent agent, Long adminUserId, Long evaluationUserId) {
        Long owner = agent.ownerUserId();
        boolean ownedByAdminOrEvaluation = owner != null && (owner.equals(adminUserId) || owner.equals(evaluationUserId));
        return agent.visibility() == AgentVisibility.PRIVATE && ownedByAdminOrEvaluation;
    }


    private static RuntimeKind kindOf(String runtime) {
        try {
            return RuntimeKind.valueOf(runtime.strip().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "no such runtime");
        }
    }
}
