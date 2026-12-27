package com.bifos.assistant.chat.modelchoice.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.application.dto.ProfileModelDefaults;
import com.bifos.assistant.hermes.infra.client.ProfileModelDefaultsClient;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 개인 토큰이 있는 profile 의 기본 모델을 지금 설정에서 읽을 때, 읽지 못한 것과 값이 빈 것을 구분하는지 본다. */
class SharedModelPolicyTest {

    private static final String PROFILE = "owner-profile";

    private final ProfileModelDefaultsClient defaults = mock(ProfileModelDefaultsClient.class);
    private final ModelCategoryAvailability availability = mock(ModelCategoryAvailability.class);
    private final Agent agent = mock(Agent.class);
    private final SharedModelPolicy policy = new SharedModelPolicy(
        mock(ModelVisibilityService.class), mock(ModelOptionsService.class), availability, defaults);


    @BeforeEach
    void agentHasPersonalToken() {
        when(agent.hermesProfile()).thenReturn(PROFILE);
        when(availability.tokenReaders(agent)).thenReturn(Set.of("anthropic"));
    }


    @Test
    @DisplayName("profile 설정을 읽지 못하면 모델이 없다고 하지 않고 HERMES_UNAVAILABLE 로 알린다")
    void unreadableDefaultsAreAnOutage() {
        when(defaults.readCurrent(PROFILE)).thenReturn(null);

        assertThatThrownBy(() -> policy.profileDefault(agent))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
    }


    @Test
    @DisplayName("profile 설정을 읽었는데 기본 모델이 비었으면 MODEL_NOT_CONFIGURED 로 거절한다")
    void emptyDefaultsAreNotConfigured() {
        when(defaults.readCurrent(PROFILE)).thenReturn(new ProfileModelDefaults(null, null, "medium"));

        ModelChoice found = policy.profileDefault(agent);

        assertThat(found.usesDefaultModel()).isTrue();
        assertThatThrownBy(() -> policy.requireRunnable(1L, agent, found))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MODEL_NOT_CONFIGURED));
    }
}
