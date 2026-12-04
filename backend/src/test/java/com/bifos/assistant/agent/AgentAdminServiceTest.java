package com.bifos.assistant.agent;

import com.bifos.assistant.testsupport.TestAgentProfileChanges;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.agent.application.AgentRuntimeSetting;
import com.bifos.assistant.quality.application.EvaluationUserService;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.admin.agent.application.AgentAdminService;
import com.bifos.assistant.admin.agent.application.dto.AgentCreateCommand;
import com.bifos.assistant.admin.agent.application.dto.AgentUpdateCommand;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.application.AgentEndpointProbe;
import com.bifos.assistant.agent.application.AgentDefaultToolsets;
import com.bifos.assistant.agent.application.AgentLifecycleService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 관리자가 에이전트를 등록하고 고치는 유스케이스의 결과와 검사 순서를 본다. */
class AgentAdminServiceTest {

    private static final Long ADMIN_ID = 1L;

    private static final CurrentUser ADMIN = new CurrentUser(ADMIN_ID, "admin@example.com", "관리자", 1L, UserRole.ADMIN);

    private static final String API_BASE_URL = "http://127.0.0.1:2/p/group";

    private final AgentRepository agents = mock(AgentRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final AgentLifecycleService lifecycle = mock(AgentLifecycleService.class);
    private final AgentEndpointProbe endpointProbe = mock(AgentEndpointProbe.class);
    private final AgentConnectorBindings connectorBindings = mock(AgentConnectorBindings.class);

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
    @DisplayName("그룹 공개 에이전트를 만들면 저장된 에이전트를 돌려준다")
    void returnsSavedAgentWhenCreatingGroupAgent() {
        when(agents.findByCode("group")).thenReturn(Optional.empty());

        Agent created = service.create(groupCommand());

        assertThat(created)
            .extracting(
                Agent::code,
                Agent::name,
                Agent::hermesProfile,
                Agent::apiBaseUrl,
                Agent::visibility,
                Agent::ownerUserId)
            .containsExactly("group", "Group", "group-profile", API_BASE_URL, AgentVisibility.GROUP, null);
        verify(agents).save(created);
        verify(endpointProbe).requireReachable(API_BASE_URL, "group-profile");
        verify(lifecycle).requireGroupSafe(API_BASE_URL, "group-profile");
        verify(lifecycle).rewriteSandbox(created, created.sandboxOwner());
        verify(defaultToolsets).applyConfiguredAfterCommit(created);
    }


    @Test
    @DisplayName("이미 쓰는 코드면 VALIDATION FAILED 로 거절하고 주소가 닿는지 묻지 않는다")
    void rejectsUsedCodeBeforeProbingEndpoint() {
        when(agents.findByCode("group")).thenReturn(Optional.of(mock(Agent.class)));

        assertThatThrownBy(() -> service.create(groupCommand()))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        verifyNoInteractions(endpointProbe);
        verify(agents, never()).save(any(Agent.class));
    }


    @Test
    @DisplayName("지운 에이전트는 관리 목록에서 빠진다")
    void leavesDeletedAgentsOutOfList() {
        Agent live = mock(Agent.class);
        Agent deleted = mock(Agent.class);
        when(deleted.isDeleted()).thenReturn(true);
        when(agents.findAll()).thenReturn(List.of(live, deleted));

        assertThat(service.list()).containsExactly(live);
    }


    @Test
    @DisplayName("연결이 붙은 에이전트의 주인을 바꾸면 AGENT HAS CONNECTIONS 로 거절하고 저장하지 않는다")
    void rejectsOwnerChangeOfAgentWithConnections() {
        Agent agent = privateAgent(1L);
        AppUser newOwner = mock(AppUser.class);
        when(newOwner.id()).thenReturn(2L);
        when(users.findByEmail("new@example.com")).thenReturn(Optional.of(newOwner));
        when(connectorBindings.hasBindings(agent.id())).thenReturn(true);

        assertThatThrownBy(() -> service.update("dad", privateUpdate("new@example.com")))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_HAS_CONNECTIONS);

        assertThat(agent.ownerUserId()).isEqualTo(1L);
        verify(agents, never()).save(any(Agent.class));
    }


    @Test
    @DisplayName("주인을 바꾸면 같은 잠금 안에서 새 주인으로 실행 공간을 다시 저장한다")
    void rewritesSandboxWhenOwnerChanges() {
        Agent agent = privateAgent(1L);
        AppUser next = mock(AppUser.class);
        when(next.id()).thenReturn(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));

        service.update("dad", privateUpdate("next@example.com"));

        assertThat(agent.ownerUserId()).isEqualTo(2L);
        verify(lifecycle).rewriteSandboxForOwner(argThat(changed -> changed.ownerUserId().equals(2L)), eq("u1"));
        verify(agents).save(agent);
    }


    @Test
    @DisplayName("연결이 붙은 에이전트를 그룹으로 바꾸면 AGENT CONNECTIONS REQUIRE PRIVATE 로 거절한다")
    void rejectsGroupVisibilityOfAgentWithConnections() {
        Agent agent = privateAgent(1L);
        when(connectorBindings.hasBindings(agent.id())).thenReturn(true);

        assertThatThrownBy(() -> service.update("dad", new AgentUpdateCommand(true, AgentVisibility.GROUP, null, null, null, null, null)))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_CONNECTIONS_REQUIRE_PRIVATE);

        assertThat(agent.visibility()).isEqualTo(AgentVisibility.PRIVATE);
        verify(agents, never()).save(any(Agent.class));
        verifyNoInteractions(lifecycle);
    }


    @Test
    @DisplayName("연결이 붙은 에이전트도 주인과 공개 범위를 그대로 두는 수정은 저장한다")
    void savesUpdateKeepingOwnerOfAgentWithConnections() {
        Agent agent = privateAgent(1L);
        when(connectorBindings.hasBindings(agent.id())).thenReturn(true);

        Agent updated = service.update("dad", new AgentUpdateCommand(false, AgentVisibility.PRIVATE, null, null, null, null, null));

        assertThat(updated.enabled()).isFalse();
        assertThat(updated.ownerUserId()).isEqualTo(1L);
        verify(agents).save(agent);
    }


    @Test
    @DisplayName("끄는 접근 변경은 Hermes 의 실행 공간을 다시 저장하지 않는다")
    void keepsAccessChangeWithSameOwner() {
        Agent agent = privateAgent(1L);

        Agent saved = service.update("dad", new AgentUpdateCommand(false, AgentVisibility.PRIVATE, null, null, null, null, null));

        assertThat(saved.enabled()).isFalse();
        assertThat(saved.ownerUserId()).isEqualTo(1L);
        verify(agents).save(agent);
        verify(lifecycle, never()).rewriteSandboxForOwner(any(Agent.class), any());
        verify(lifecycle, never()).rewriteSandbox(any(Agent.class), any());
    }


    @Test
    @DisplayName("그룹 공개를 끄면서 비공개로 바꾸면 Hermes 는 쓰지 않고 끝나지 않은 실행만 본다")
    void checksRunsWhenTurningPrivateWhileDisabling() {
        Agent agent = privateAgent(1L);
        ReflectionTestUtils.setField(agent, "id", 42L);
        agent.changeAccess(true, AgentVisibility.GROUP, 1L);

        service.update("dad", new AgentUpdateCommand(false, AgentVisibility.PRIVATE, null, null, null, null, null));

        verify(lifecycle).requireIdleLeavingAgentSpace(agent, "a42");
        verify(lifecycle, never()).rewriteSandboxForOwner(any(Agent.class), any());
        verify(lifecycle, never()).rewriteSandbox(any(Agent.class), any());
    }


    @Test
    @DisplayName("꺼진 에이전트를 켜면 꺼진 동안 바뀐 공개 범위까지 맞추도록 지금 키로 실행 공간을 다시 저장한다")
    void rewritesSandboxWhenEnabling() {
        Agent agent = privateAgent(1L);
        ReflectionTestUtils.setField(agent, "id", 42L);
        agent.changeAccess(false, AgentVisibility.GROUP, 1L);

        service.update("dad", new AgentUpdateCommand(true, AgentVisibility.GROUP, null, null, null, null, null));

        assertThat(agent.enabled()).isTrue();
        verify(lifecycle).rewriteSandbox(agent, "a42");
        verify(lifecycle, never()).rewriteSandboxForOwner(any(Agent.class), any());
    }


    @Test
    @DisplayName("주인이 그대로여도 그룹으로 바꾸면 에이전트 전용 공간으로 실행 공간을 다시 저장한다")
    void rewritesSandboxWhenChangedToGroup() {
        Agent agent = privateAgent(1L);
        ReflectionTestUtils.setField(agent, "id", 42L);

        service.update("dad", new AgentUpdateCommand(true, AgentVisibility.GROUP, null, null, null, null, null));

        assertThat(agent.sandboxOwner()).isEqualTo("a42");
        verify(lifecycle).requireGroupSafe(API_BASE_URL, "dad-profile");
        verify(lifecycle).rewriteSandboxForOwner(agent, "u1");
        verify(agents).save(agent);
    }


    @Test
    @DisplayName("관리자 자신의 비공개 에이전트는 런타임을 바꾼다")
    void changesRuntimeOfAdminOwnedPrivateAgent() {
        Agent agent = privateAgent(ADMIN_ID);

        Agent saved = service.update("dad", runtimeUpdate(AgentVisibility.PRIVATE, "ACP"));

        assertThat(saved.runtime()).isEqualTo(RuntimeKind.ACP);
        verify(agents).save(agent);
    }


    @Test
    @DisplayName("평가 전용 사용자의 비공개 에이전트는 런타임을 바꾼다")
    void changesRuntimeOfEvaluationOwnedAgent() {
        privateAgent(7L);
        when(evaluationUsers.idIn(ADMIN.groupId())).thenReturn(Optional.of(7L));

        Agent saved = service.update("dad", runtimeUpdate(AgentVisibility.PRIVATE, "ACP"));

        assertThat(saved.runtime()).isEqualTo(RuntimeKind.ACP);
    }


    @Test
    @DisplayName("다른 사용자의 에이전트는 런타임을 바꾸지 못하고 값이 그대로다")
    void rejectsRuntimeChangeOfAnotherUsersAgent() {
        Agent agent = privateAgent(7L);
        when(evaluationUsers.idIn(ADMIN.groupId())).thenReturn(Optional.of(8L));

        assertRuntimeRejected(runtimeUpdate(AgentVisibility.PRIVATE, "ACP"));
        assertThat(agent.runtime()).isEqualTo(RuntimeKind.HERMES);
    }


    @Test
    @DisplayName("그룹 공개 에이전트는 런타임을 바꾸지 못한다")
    void rejectsRuntimeChangeOfGroupAgent() {
        Agent agent = privateAgent(ADMIN_ID);

        assertRuntimeRejected(runtimeUpdate(AgentVisibility.GROUP, "ACP"));
        assertThat(agent.runtime()).isEqualTo(RuntimeKind.HERMES);
    }


    @Test
    @DisplayName("새 런타임의 에이전트는 런타임을 건드리지 않는 수정으로도 그룹에 공개하지 못한다")
    void rejectsPublishingAgentOnAnotherRuntime() {
        Agent agent = privateAgent(ADMIN_ID);
        agent.changeRuntime(RuntimeKind.ACP);

        assertRuntimeRejected(runtimeUpdate(AgentVisibility.GROUP, null));
    }


    @Test
    @DisplayName("모르는 런타임 이름은 VALIDATION FAILED 로 거절한다")
    void rejectsUnknownRuntimeName() {
        privateAgent(ADMIN_ID);

        assertThatThrownBy(() -> service.update("dad", runtimeUpdate(AgentVisibility.PRIVATE, "nanobot")))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }


    @Test
    @DisplayName("서버 설정에서 꺼 둔 런타임은 고르지 못하고 Hermes 로 되돌리기는 된다")
    void rejectsTurnedOffRuntimeButAllowsHermes() {
        service = serviceWith(List.of());
        Agent agent = privateAgent(ADMIN_ID);

        assertRuntimeRejected(runtimeUpdate(AgentVisibility.PRIVATE, "ACP"));

        agent.changeRuntime(RuntimeKind.ACP);
        Agent saved = service.update("dad", runtimeUpdate(AgentVisibility.PRIVATE, "HERMES"));
        assertThat(saved.runtime()).isEqualTo(RuntimeKind.HERMES);
    }


    private void assertRuntimeRejected(AgentUpdateCommand command) {
        assertThatThrownBy(() -> service.update("dad", command))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_RUNTIME_NOT_ALLOWED);
        verify(agents, never()).save(any(Agent.class));
    }


    private static AgentUpdateCommand runtimeUpdate(AgentVisibility visibility, String runtime) {
        return new AgentUpdateCommand(true, visibility, null, null, null, runtime, ADMIN);
    }


    private AgentAdminService serviceWith(List<AgentRuntime> runtimes) {
        return new AgentAdminService(
            agents, users, lifecycle, endpointProbe, connectorBindings,
            new AgentRuntimeSetting(new AgentRuntimes(runtimes)), evaluationUsers, defaultToolsets,
            TestAgentProfileChanges.passthrough());
    }


    private Agent privateAgent(Long ownerId) {
        Agent agent = Agent.of(
            "dad",
            "Dad",
            "dad-profile",
            API_BASE_URL,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            ownerId);
        when(agents.findByCodeForUpdate("dad")).thenReturn(Optional.of(agent));
        return agent;
    }


    private static AgentUpdateCommand privateUpdate(String ownerEmail) {
        return new AgentUpdateCommand(true, AgentVisibility.PRIVATE, ownerEmail, null, null, null, null);
    }


    private static AgentCreateCommand groupCommand() {
        return new AgentCreateCommand(
            "group",
            "Group",
            "group-profile",
            API_BASE_URL,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.GROUP,
            null);
    }
}
