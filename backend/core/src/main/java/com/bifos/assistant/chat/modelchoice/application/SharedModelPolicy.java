package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.hermes.application.dto.ProfileModelDefaults;
import com.bifos.assistant.hermes.infra.ProfileModelDefaultsClient;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 공용 실행이 그룹에서 숨긴 모델이나 사용자의 개인 토큰을 읽는 provider 로 가는 것을 막는다.
 *
 * <p>profile 기본 모델에도 그룹의 숨김 설정을 적용한다(ADR-20261204 / group-model-visibility).
 */
@Component
@RequiredArgsConstructor
public class SharedModelPolicy {

    private final ModelVisibilityService visibility;
    private final ModelOptionsService modelOptions;
    private final ModelCategoryAvailability availability;
    private final ProfileModelDefaultsClient profileDefaults;


    /**
     * 공용 실행으로 보내도 되는 값인지 본다.
     *
     * @throws ApiException 보낼 모델을 정하지 못했으면 {@code MODEL_NOT_CONFIGURED}, 그룹이 숨긴 모델이거나 개인 토큰을 읽는 provider 면
     * {@code MODEL_HIDDEN}
     */
    public void requireRunnable(Long groupId, Agent agent, ModelChoice choice) {
        if (choice.usesDefaultModel()) {
            if (runsOwnModel(agent)) {
                return;
            }
            throw new ApiException(ErrorCode.MODEL_NOT_CONFIGURED, "no model is configured for a shared run");
        }
        HiddenModels hidden = visibility.hiddenFor(groupId);
        Set<String> tokenReaders = availability.tokenReaders(agent);
        if (hidden.isEmpty() && tokenReaders.isEmpty()) {
            return;
        }
        if (hidden.hides(choice.provider(), choice.model()) || tokenReaders.contains(choice.provider())) {
            throw new ApiException(ErrorCode.MODEL_HIDDEN, "the selected model cannot be used for a shared run");
        }
    }


    /**
     * 단계표가 모두 빈 그룹의 공용 실행이 보낼 profile 의 기본 모델이다. effort 는 비워 profile 의 설정값으로 돈다.
     *
     * <p>profile 에 실제 기본 모델이 없으면(이름만 있는 제공자를 둔 설정이 그렇다) {@link ModelChoice#defaults()} 이고
     * {@link #requireRunnable} 이 거절한다. 개인 토큰이 있는 profile 은 저장해 둔 목록 대신 지금 설정을 읽는다.
     *
     * @throws ApiException {@code HERMES_UNAVAILABLE}. 설정을 읽지 못해 기본 모델이 있는지 모를 때
     */
    ModelChoice profileDefault(Agent agent) {
        if (runsOwnModel(agent)) {
            return ModelChoice.defaults();
        }
        ModelChoice found;
        if (availability.tokenReaders(agent).isEmpty()) {
            found = modelOptions.profileDefaultOf(agent);
        } else {
            ProfileModelDefaults current = profileDefaults.readCurrent(agent.hermesProfile());
            if (current == null) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "the profile model defaults are unreadable");
            }
            found = ModelChoice.stored(current.provider(), current.model(), null);
        }
        return found.provider() == null || found.model() == null ? ModelChoice.defaults() : found;
    }


    /** ACP 런타임은 요청한 모델을 받지 않고 런타임 설정의 모델로 돈다. 비워 보내도 Hermes 의 기본 제공자로 가지 않는다. */
    private static boolean runsOwnModel(Agent agent) {
        return agent.runtime() == RuntimeKind.ACP;
    }
}
