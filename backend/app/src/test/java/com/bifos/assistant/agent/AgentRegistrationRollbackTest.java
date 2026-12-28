package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentEndpointProbe;
import com.bifos.assistant.agent.application.AgentRegistrationService;
import com.bifos.assistant.agent.application.dto.AgentRegistration;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

/**
 * 등록 저장 뒤에 실행 공간 갱신이 거절되면 그 행이 되돌아가고 기본 도구 작업이 시작하지 않는지 본다.
 *
 * <p>테스트 클래스에 트랜잭션을 두지 않는다. 두면 등록 트랜잭션이 테스트 트랜잭션에 합류해 되돌려진 행이 그대로 보인다.
 */
@BackendIntegrationTest
class AgentRegistrationRollbackTest {

    @Autowired
    AgentRegistrationService registration;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    AgentEndpointProbe endpointProbe;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;


    @Test
    @DisplayName("저장 뒤 실행 공간 갱신이 거절되면 에이전트 행이 없고 기본 도구 작업이 시작하지 않는다")
    void rollsBackRegistrationWhenSandboxRewriteIsRejected() {
        String ownerEmail = "roll-" + UUID.randomUUID() + "@example.com";
        AppUser owner = users.save(AppUser.of(ownerEmail, "주인", 7_403L, UserRole.MEMBER));
        String code = "roll-" + UUID.randomUUID().toString().substring(0, 8);
        doNothing().when(endpointProbe).requireReachable(anyString(), anyString());
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("terminal"));
        doThrow(new HermesRequestRejected(
            ErrorCode.AGENT_SANDBOX_UNAVAILABLE,
            "unlisted",
            new HttpClientErrorException(HttpStatus.CONFLICT),
            true))
                .when(toolsets)
                .writeApiServerInSandbox(anyString(), anyList(), anyString());

        assertThatThrownBy(() -> registration.register(registrationOf(code, owner.email())))
            .isInstanceOf(ApiException.class)
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.AGENT_SANDBOX_UNAVAILABLE);

        verify(toolsets).writeApiServerInSandbox(anyString(), anyList(), anyString());
        assertThat(agents.findByCode(code)).isEmpty();
        assertThat(backgroundTasks.named("default-toolsets-" + code)).isFalse();
    }


    private static AgentRegistration registrationOf(String code, String ownerEmail) {
        return new AgentRegistration(
            code,
            code,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            ownerEmail);
    }
}
