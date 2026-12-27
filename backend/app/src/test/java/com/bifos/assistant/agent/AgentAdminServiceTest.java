package com.bifos.assistant.agent;

import com.bifos.assistant.testsupport.TestAgentProfileChanges;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.agent.application.AgentRuntimeSetting;
import com.bifos.assistant.quality.application.EvaluationUserService;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.mockito.ArgumentCaptor;

import com.bifos.assistant.admin.agent.application.AgentAdminService;
import com.bifos.assistant.admin.agent.application.dto.AgentCreateCommand;
import com.bifos.assistant.admin.agent.application.dto.AgentUpdateCommand;
import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.AgentRegistrationService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.application.dto.ManagedAgent;
import com.bifos.assistant.agent.application.AgentEndpointProbe;
import com.bifos.assistant.agent.application.AgentDefaultToolsets;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.UserIds;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 관리자가 에이전트를 등록하고 고치는 유스케이스의 결과와 검사 순서를 본다. */
class AgentAdminServiceTest {

    private static final Long ADMIN_ID = 1L;

    private static final CurrentUser ADMIN = new CurrentUser(ADMIN_ID, "admin@example.com", "관리자", 1L, UserRole.ADMIN);

    private static final String OWNER_EMAIL = "kid@example.com";

    private static final String API_BASE_URL = "http://127.0.0.1:2/p/kid";

    private final AgentRepository agents = mock(AgentRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final AgentEndpointProbe endpointProbe = mock(AgentEndpointProbe.class);

    private final AgentRuntime acp = mock(AgentRuntime.class);
    private final EvaluationUserService evaluationUsers = mock(EvaluationUserService.class);
    private final AgentDefaultToolsets defaultToolsets = mock(AgentDefaultToolsets.class);

    private AgentAdminService service;


    @BeforeEach
    void setUp() {
        when(agents.save(any(Agent.class))).thenAnswer(call -> call.getArgument(0));
        when(acp.kind()).thenReturn(RuntimeKind.ACP);
        service = serviceWith(List.of(acp));
    }


    @Test
    @DisplayName("주인 메일로 등록하면 그 사용자가 주인인 에이전트를 돌려준다")
    void returnsSavedAgentOwnedByGivenUser() {
        when(agents.findByCode("kid")).thenReturn(Optional.empty());
        AppUser owner = mock(AppUser.class);
        when(owner.id()).thenReturn(7L);
        when(users.findByEmail(OWNER_EMAIL)).thenReturn(Optional.of(owner));

        ManagedAgent created = service.create(registration(OWNER_EMAIL));

        assertThat(created)
            .extracting(
                ManagedAgent::code,
                ManagedAgent::name,
                ManagedAgent::hermesProfile,
                ManagedAgent::apiBaseUrl,
                ManagedAgent::ownerUserId)
            .containsExactly("kid", "Kid", "kid-profile", API_BASE_URL, 7L);
        ArgumentCaptor<Agent> saved = ArgumentCaptor.forClass(Agent.class);
        verify(agents).save(saved.capture());
        verify(endpointProbe).requireReachable(API_BASE_URL, "kid-profile");
        verify(defaultToolsets).rewriteSandbox(saved.getValue());
        verify(defaultToolsets).applyConfiguredAfterCommit(saved.getValue());
    }


    @Test
    @DisplayName("주인 메일이 없으면 VALIDATION FAILED 로 거절하고 저장하지 않는다")
    void rejectsRegistrationWithoutOwner() {
        when(agents.findByCode("kid")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(registration(null)))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        verifyNoInteractions(endpointProbe);
        verify(agents, never()).save(any(Agent.class));
    }


    @Test
    @DisplayName("관리자는 남의 에이전트를 끄고, 주인 없이 등록한 옛 에이전트도 끈다")
    void adminDisablesOthersAndOwnerlessAgents() {
        Agent others = privateAgent(7L);
        assertThat(service.update("dad", new AgentUpdateCommand(false, null, null, ADMIN)).enabled()).isFalse();
        assertThat(others.ownerUserId()).isEqualTo(7L);

        privateAgent(null);
        assertThat(service.update("dad", new AgentUpdateCommand(false, null, null, ADMIN)).enabled()).isFalse();
    }


    @Test
    @DisplayName("이미 쓰는 코드면 VALIDATION FAILED 로 거절하고 주소가 닿는지 묻지 않는다")
    void rejectsUsedCodeBeforeProbingEndpoint() {
        when(agents.findByCode("kid")).thenReturn(Optional.of(mock(Agent.class)));

        assertThatThrownBy(() -> service.create(registration(OWNER_EMAIL)))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        verifyNoInteractions(endpointProbe);
        verify(agents, never()).save(any(Agent.class));
    }


    @Test
    @DisplayName("지운 에이전트는 관리 목록에서 빠진다")
    void leavesDeletedAgentsOutOfList() {
        Agent live = listedAgent("live");
        Agent deleted = listedAgent("gone");
        deleted.markDeleted(Instant.parse("2026-01-01T00:00:00Z"));
        when(agents.findAll()).thenReturn(List.of(live, deleted));

        assertThat(service.list()).extracting(ManagedAgent::code).containsExactly("live");
    }


    @Test
    @DisplayName("관리자 수정은 주인을 바꾸지 못한다")
    void keepsOwnerOnUpdate() {
        Agent agent = privateAgent(1L);

        service.update("dad", privateUpdate());

        assertThat(agent.ownerUserId()).isEqualTo(1L);
        verify(agents).save(agent);
    }


    @Test
    @DisplayName("끄는 접근 변경은 Hermes 의 실행 공간을 다시 저장하지 않는다")
    void keepsAccessChangeWithSameOwner() {
        Agent agent = privateAgent(1L);

        ManagedAgent saved = service.update("dad", new AgentUpdateCommand(false, null, null, null));

        assertThat(saved.enabled()).isFalse();
        assertThat(saved.ownerUserId()).isEqualTo(1L);
        verify(agents).save(agent);
        verify(defaultToolsets, never()).rewriteSandbox(any(Agent.class));
    }


    @Test
    @DisplayName("꺼진 에이전트를 켜면 지금 주인 키로 실행 공간을 다시 저장한다")
    void rewritesSandboxWhenEnabling() {
        Agent agent = privateAgent(1L);
        agent.changeEnabled(false);

        service.update("dad", new AgentUpdateCommand(true, null, null, null));

        assertThat(agent.enabled()).isTrue();
        verify(defaultToolsets).rewriteSandbox(agent);
    }


    @Test
    @DisplayName("관리자 자신의 에이전트는 런타임을 바꾼다")
    void changesRuntimeOfAdminOwnedPrivateAgent() {
        Agent agent = privateAgent(ADMIN_ID);

        ManagedAgent saved = service.update("dad", runtimeUpdate("ACP"));

        assertThat(saved.runtime()).isEqualTo("ACP");
        verify(agents).save(agent);
    }


    @Test
    @DisplayName("평가 전용 사용자의 에이전트는 런타임을 바꾼다")
    void changesRuntimeOfEvaluationOwnedAgent() {
        privateAgent(7L);
        when(evaluationUsers.idIn(ADMIN.groupId())).thenReturn(Optional.of(7L));

        ManagedAgent saved = service.update("dad", runtimeUpdate("ACP"));

        assertThat(saved.runtime()).isEqualTo("ACP");
    }


    @Test
    @DisplayName("다른 사용자의 에이전트는 런타임을 바꾸지 못하고 값이 그대로다")
    void rejectsRuntimeChangeOfAnotherUsersAgent() {
        Agent agent = privateAgent(7L);
        when(evaluationUsers.idIn(ADMIN.groupId())).thenReturn(Optional.of(8L));

        assertRuntimeRejected(runtimeUpdate("ACP"));
        assertThat(agent.runtime()).isEqualTo(RuntimeKind.HERMES);
    }


    @Test
    @DisplayName("모르는 런타임 이름은 VALIDATION FAILED 로 거절한다")
    void rejectsUnknownRuntimeName() {
        privateAgent(ADMIN_ID);

        assertThatThrownBy(() -> service.update("dad", runtimeUpdate("nanobot")))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }


    @Test
    @DisplayName("서버 설정에서 꺼 둔 런타임은 고르지 못하고 Hermes 로 되돌리기는 된다")
    void rejectsTurnedOffRuntimeButAllowsHermes() {
        service = serviceWith(List.of());
        Agent agent = privateAgent(ADMIN_ID);

        assertRuntimeRejected(runtimeUpdate("ACP"));

        agent.changeRuntime(RuntimeKind.ACP);
        ManagedAgent saved = service.update("dad", runtimeUpdate("HERMES"));
        assertThat(saved.runtime()).isEqualTo("HERMES");
    }


    private void assertRuntimeRejected(AgentUpdateCommand command) {
        assertThatThrownBy(() -> service.update("dad", command))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_RUNTIME_NOT_ALLOWED);
        verify(agents, never()).save(any(Agent.class));
    }


    private static AgentUpdateCommand runtimeUpdate(String runtime) {
        return new AgentUpdateCommand(true, null, runtime, ADMIN);
    }


    private AgentAdminService serviceWith(List<AgentRuntime> runtimes) {
        return new AgentAdminService(
            new AgentRegistrationService(
                agents,
                endpointProbe,
                new AgentRuntimeSetting(new AgentRuntimes(runtimes)),
                defaultToolsets,
                TestAgentProfileChanges.passthrough(),
                new UserIds(users),
                mock(AgentCapabilitiesReader.class),
                mock(PrimaryAgents.class)),
            evaluationUsers);
    }


    private static Agent listedAgent(String code) {
        return Agent.of(
            code,
            code,
            code + "-profile",
            API_BASE_URL,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            null);
    }


    private Agent privateAgent(Long ownerId) {
        Agent agent = Agent.of(
            "dad",
            "Dad",
            "dad-profile",
            API_BASE_URL,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            ownerId);
        when(agents.findByCodeForUpdate("dad")).thenReturn(Optional.of(agent));
        return agent;
    }


    private static AgentUpdateCommand privateUpdate() {
        return new AgentUpdateCommand(true, null, null, null);
    }


    private static AgentCreateCommand registration(String ownerEmail) {
        return new AgentCreateCommand(
            "kid",
            "Kid",
            "kid-profile",
            API_BASE_URL,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            ownerEmail);
    }
}
