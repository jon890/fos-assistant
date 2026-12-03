package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.domain.ModelResolutionFailure;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 개인 구독의 자격을 다시 읽은 뒤 실행 줄을 커밋할 때까지 사본 지우기를 막는다. */
@Component
@RequiredArgsConstructor
public class ModelExecutionStart {

    private final AgentProfileChanges profileChanges;


    public <T> StartedModelExecution<T> start(
        CurrentUser user, Agent agent, Function<Agent, ResolvedModelTier> resolve, BiFunction<Agent, ResolvedModelTier, T> begin) {
        ResolvedModelTier first = resolve(() -> resolve.apply(agent));
        if (first.category() == null) {
            return new StartedModelExecution<>(first, begin.apply(agent, first));
        }
        return profileChanges.locked(agent.id(), current -> {
            ResolvedModelTier fresh = resolve(() -> {
                if (!current.isReadableBy(user.id())) {
                    throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
                }
                if (!current.enabled()) {
                    throw new ApiException(ErrorCode.AGENT_DISABLED, "this agent is disabled");
                }
                return resolve.apply(current);
            });
            return new StartedModelExecution<>(fresh, begin.apply(current, fresh));
        });
    }


    private static ResolvedModelTier resolve(Supplier<ResolvedModelTier> resolver) {
        try {
            return resolver.get();
        } catch (RuntimeException ex) {
            throw new ModelResolutionFailure(ex);
        }
    }
}
