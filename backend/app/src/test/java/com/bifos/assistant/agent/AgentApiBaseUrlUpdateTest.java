package com.bifos.assistant.agent;

import com.bifos.assistant.testsupport.TestAgentProfileChanges;
import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.AgentRegistrationService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.application.AgentRuntimeSetting;
import com.bifos.assistant.quality.application.EvaluationUserService;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.admin.agent.application.AgentAdminService;
import com.bifos.assistant.admin.agent.presentation.AgentAdminController;
import com.bifos.assistant.admin.agent.presentation.AgentAdminDtos.AdminAgentView;
import com.bifos.assistant.admin.agent.presentation.AgentAdminDtos.CreateAgentRequest;
import com.bifos.assistant.admin.agent.presentation.AgentAdminDtos.UpdateAgentRequest;
import com.bifos.assistant.agent.application.AgentDefaultToolsets;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.application.AgentEndpointProbe;
import com.bifos.assistant.agent.config.PeopleProperties;
import com.bifos.assistant.agent.application.port.ProfileSkillFiles;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.UserIds;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 관리 화면이 에이전트를 등록하고 Hermes 주소를 고치는 길을 검사한다. */
class AgentApiBaseUrlUpdateTest {

    private static final String CURRENT_URL = "http://127.0.0.1:1/p/dad";

    private final AgentRepository agents = mock(AgentRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final HermesToolsetClient hermesToolsets = mock(HermesToolsetClient.class);
    private final AgentEndpointProbe endpointProbe = mock(AgentEndpointProbe.class);

    private final AgentDefaultToolsets defaultToolsets = new AgentDefaultToolsets(
        hermesToolsets,
        mock(ProfileSkillFiles.class),
        mock(AgentConnectorBindings.class),
        mock(BackgroundTasks.class),
        mock(PeopleProperties.class),
        agents,
        mock(TransactionTemplate.class));

    private final AgentAdminController controller = new AgentAdminController(
        new AgentAdminService(
            new AgentRegistrationService(
                agents,
                endpointProbe,
                new AgentRuntimeSetting(new AgentRuntimes(List.of())),
                defaultToolsets,
                TestAgentProfileChanges.passthrough(),
                new UserIds(users),
                mock(AgentCapabilitiesReader.class),
                mock(PrimaryAgents.class)),
            mock(EvaluationUserService.class)),
        currentUser);

    private Agent agent;


    @BeforeEach
    void seed() {
        agent = Agent.of(
            "dad",
            "Dad",
            "dad",
            CURRENT_URL,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            1L);
        when(agents.findByCode("dad")).thenReturn(Optional.of(agent));
        when(agents.findByCodeForUpdate("dad")).thenAnswer(call -> Optional.of(agent));
        when(agents.save(any(Agent.class))).thenAnswer(call -> call.getArgument(0));
        // 운영에서는 관리 요청의 트랜잭션이 연다. 끝나는 때는 각 테스트가 complete 로 정한다
        TransactionSynchronizationManager.initSynchronization();
    }


    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }


    @Test
    @DisplayName("주소를 바꿔 저장하면 그 값이 남는다")
    void persistsUpdatedBaseUrl() {
        AdminAgentView view = controller.update("dad", request("http://127.0.0.1:2/p/dad"));

        assertThat(view.apiBaseUrl()).isEqualTo("http://127.0.0.1:2/p/dad");
        assertThat(agent.apiBaseUrl()).isEqualTo("http://127.0.0.1:2/p/dad");
        verify(agents).save(agent);
    }


    @Test
    @DisplayName("주소를 비워 보내면 지금 값이 그대로 남는다")
    void keepsCurrentUrlWhenBlankSent() {
        controller.update("dad", request(null));
        controller.update("dad", request("   "));

        assertThat(agent.apiBaseUrl()).isEqualTo(CURRENT_URL);
        verify(endpointProbe, never()).requireReachable(anyString(), anyString());
    }


    @Test
    @DisplayName("끝에 슬래시를 붙여 보내면 떼고 저장한다")
    void stripsTrailingSlashBeforeSaving() {
        controller.update("dad", request("http://127.0.0.1:2/p/dad/"));

        assertThat(agent.apiBaseUrl()).isEqualTo("http://127.0.0.1:2/p/dad");
    }


    @Test
    @DisplayName("확인이 실패하면 저장하지 않고 값이 그대로다")
    void keepsValueWhenProbeFails() {
        doThrow(new ApiException(ErrorCode.VALIDATION_FAILED, "the new address answered 404"))
            .when(endpointProbe)
            .requireReachable(anyString(), anyString());

        assertThatThrownBy(() -> controller.update("dad", request("http://127.0.0.1:2/p/dad")))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("404");

        assertThat(agent.apiBaseUrl()).isEqualTo(CURRENT_URL);
        verify(agents, never()).save(any(Agent.class));
    }


    @Test
    @DisplayName("확인은 그 에이전트의 profile 로 나간다")
    void sendsProbeWithAgentProfile() {
        controller.update("dad", request("http://127.0.0.1:2/p/dad"));

        verify(endpointProbe).requireReachable("http://127.0.0.1:2/p/dad", "dad");
    }


    @Test
    @DisplayName("provider 없이 에이전트를 등록하면 주소만 확인하고 저장한다")
    void onlyProbesUrlForAgentWithoutProvider() {
        when(agents.findByCode("mom")).thenReturn(Optional.empty());
        AppUser owner = owner(7L);
        when(users.findByEmail("mom@example.com")).thenReturn(Optional.of(owner));

        AdminAgentView view = controller.create(privateRequest("mom", "http://127.0.0.1:2/p/mom/"));

        assertThat(view)
            .extracting(
                AdminAgentView::code,
                AdminAgentView::apiBaseUrl,
                AdminAgentView::ownerUserId)
            .containsExactly("mom", "http://127.0.0.1:2/p/mom", 7L);
        verify(endpointProbe).requireReachable("http://127.0.0.1:2/p/mom/", "mom-profile");
        verify(agents).save(any(Agent.class));
        // 실행 공간을 맞추려고 켜진 도구를 읽기만 하고, 실행 공간 도구가 꺼져 있어 쓰지 않는다.
        verify(hermesToolsets).readEnabled("http://127.0.0.1:2/p/mom", "mom-profile");
        verifyNoMoreInteractions(hermesToolsets);
    }


    @Test
    @DisplayName("등록할 주소가 닿지 않으면 거절하고 저장하지 않는다")
    void rejectsUnreachableUrlOnRegister() {
        when(agents.findByCode("mom")).thenReturn(Optional.empty());
        AppUser owner = owner(7L);
        when(users.findByEmail("mom@example.com")).thenReturn(Optional.of(owner));
        doThrow(new ApiException(ErrorCode.VALIDATION_FAILED, "the new address answered 404 for /v1/capabilities"))
            .when(endpointProbe)
            .requireReachable("http://127.0.0.1:2/p/mom", "mom-profile");

        assertThatThrownBy(() -> controller.create(privateRequest("mom", "http://127.0.0.1:2/p/mom")))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
        verify(agents, never()).save(any(Agent.class));
    }


    @Test
    @DisplayName("에이전트를 끄는 요청은 도구를 읽지 않는다")
    void skipsToolReadWhenDisablingAgent() {
        AdminAgentView view = controller.update("dad", new UpdateAgentRequest(false, null, null));

        assertThat(view.enabled()).isFalse();
        verifyNoInteractions(hermesToolsets);
    }


    private static CreateAgentRequest privateRequest(String code, String apiBaseUrl) {
        return new CreateAgentRequest(
            code,
            "Mom",
            code + "-profile",
            apiBaseUrl,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            code + "@example.com");
    }


    private static AppUser owner(Long id) {
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(id);
        return user;
    }


    private static UpdateAgentRequest request(String apiBaseUrl) {
        return new UpdateAgentRequest(true, apiBaseUrl, null);
    }
}
