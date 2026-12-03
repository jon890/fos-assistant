package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.hermes.application.dto.ProfileModelDefaults;
import com.bifos.assistant.hermes.infra.ProfileModelDefaultsClient;
import com.bifos.assistant.model.domain.ModelChoice;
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


    public void requireRunnable(Long groupId, Agent agent, ModelChoice choice) {
        HiddenModels hidden = visibility.hiddenFor(groupId);
        Set<String> tokenReaders = availability.tokenReaders(agent);
        if (hidden.isEmpty() && tokenReaders.isEmpty()) {
            return;
        }
        boolean profileDefault = choice.usesDefaultModel();
        ModelChoice effective = profileDefault ? profileDefault(agent, tokenReaders) : choice;
        boolean hiddenModel = profileDefault
            ? hidden.hidesProfileDefault(effective.provider(), effective.model())
            : hidden.hides(effective.provider(), effective.model());
        if (hiddenModel || effective.provider() != null && tokenReaders.contains(effective.provider())) {
            throw new ApiException(ErrorCode.MODEL_HIDDEN, "the selected model cannot be used for a shared run");
        }
    }


    private ModelChoice profileDefault(Agent agent, Set<String> tokenReaders) {
        if (tokenReaders.isEmpty()) {
            return modelOptions.profileDefaultOf(agent);
        }
        ProfileModelDefaults current = profileDefaults.readCurrent(agent.hermesProfile());
        if (current == null || current.provider() == null) {
            throw new ApiException(ErrorCode.MODEL_HIDDEN, "the current profile provider could not be checked for a shared run");
        }
        return ModelChoice.stored(current.provider(), current.model(), current.reasoningEffort());
    }
}
