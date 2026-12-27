package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.application.port.ModelRunBegin;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures;
import com.bifos.assistant.chat.modelchoice.domain.ModelResolutionFailure;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 에이전트 잠금 안에서 그 에이전트를 다시 읽어 권한과 모델을 정하고 실행 줄을 만든다.
 *
 * <p>개인 구독 범주는 실행 줄을 커밋할 때까지 사본 지우기를 막는다. 공용 범주도 같은 잠금을 쓴다. 공개 범위 바꾸기가 같은 잠금 안에서 끝나지
 * 않은 실행을 보고 실행 공간을 옮기므로, 그룹 공개일 때 받아 둔 위임이나 turn 이 비공개로 되돌린 뒤 주인 공간에서 시작하지 못한다.
 */
@Component
@RequiredArgsConstructor
public class ModelExecutionStart {

    private final AgentProfileChanges profileChanges;
    private final ObjectProvider<PersonalCredentialFailures> failures;
    private final SharedQuotaGate quotaGate;


    /** 앞서 저장한 것이 없어 하루 한도를 여기서 처음 보는 실행이다. */
    public <T> StartedModelExecution<T> start(
        CurrentUser user, Agent agent, StartKind kind, Function<Agent, ResolvedModelTier> resolve, ModelRunBegin<T> begin) {
        return start(user, agent, kind, null, resolve, begin);
    }


    /**
     * 공용 한도를 다 써 시작하지 못하면 모델을 정하지 못한 것과 같이 {@link ModelResolutionFailure} 로 끝나고 {@code begin} 을 부르지 않는다.
     *
     * @param kind 실행의 시작 종류. 새로 생기는 자리가 하루 한도를 볼지를 빠뜨리지 못하게 꼭 받는다
     * @param quota 질문을 저장하기 전에 {@link SharedQuotaGate#before} 가 낸 결과. 없으면 null 이고 여기서 판정한다
     */
    public <T> StartedModelExecution<T> start(
        CurrentUser user, Agent agent, StartKind kind, SharedQuotaDecision quota, Function<Agent, ResolvedModelTier> resolve,
        ModelRunBegin<T> begin) {
        AtomicBoolean switched = new AtomicBoolean();
        StartedModelExecution<T> started = profileChanges.locked(agent.id(), current -> {
            SharedQuotaDecision decision = resolve(() -> {
                if (!current.isReadableBy(user.id())) {
                    throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
                }
                if (!current.enabled()) {
                    throw new ApiException(ErrorCode.AGENT_DISABLED, "this agent is disabled");
                }
                return quotaGate.settle(user, current, kind, quota, () -> resolve.apply(current));
            });
            switched.set(decision.switched());
            ResolvedModelTier fresh = decision.model();
            // 실행 줄을 만들기 전에 읽는다. 이 잠금 밖에서 새 토큰이 반영되면 이 실행은 옛 번호를 든다
            String applied = appliedRevision(current.id(), fresh.category());
            return new StartedModelExecution<>(fresh, begin.begin(current, fresh, fresh.quotaScope(kind == StartKind.EVALUATION)), applied);
        });
        // 알림은 사용자 줄을 잠그므로 에이전트 잠금을 놓은 뒤에, 실제로 시작한 실행에만 낸다
        if (switched.get()) {
            quotaGate.switched(user);
        }
        return started;
    }


    private String appliedRevision(Long agentId, String category) {
        if (category == null) {
            return null;
        }
        PersonalCredentialFailures reader = failures.getIfAvailable();
        return reader == null ? null : reader.appliedRevision(agentId, category);
    }


    private static SharedQuotaDecision resolve(Supplier<SharedQuotaDecision> resolver) {
        try {
            return resolver.get();
        } catch (RuntimeException ex) {
            throw new ModelResolutionFailure(ex);
        }
    }
}
