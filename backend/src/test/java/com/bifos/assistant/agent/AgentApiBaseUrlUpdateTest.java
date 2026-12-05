package com.bifos.assistant.agent;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.testsupport.TestAgentProfileChanges;
import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.application.AgentRuntimeSetting;
import com.bifos.assistant.quality.application.EvaluationUserService;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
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
import com.bifos.assistant.agent.application.AgentSandboxRelocation;
import com.bifos.assistant.agent.application.port.AgentRunningExecutions;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.application.port.AgentConnectorDetacher;
import com.bifos.assistant.agent.application.AgentEndpointProbe;
import com.bifos.assistant.agent.application.AgentLifecycleService;
import com.bifos.assistant.agent.config.AgentProperties;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.config.PeopleProperties;
import com.bifos.assistant.agent.application.port.ProfileProvisioning;
import com.bifos.assistant.agent.application.port.ProfileSkillFiles;
import com.bifos.assistant.hermes.application.port.HermesProfileRunGate;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.agent.application.port.ReservedProfileNames;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;

/** 관리 화면이 에이전트를 등록하고 Hermes 주소를 고치는 길을 검사한다. */
class AgentApiBaseUrlUpdateTest {

    private static final String CURRENT_URL = "http://127.0.0.1:1/p/dad";

    private final AgentRepository agents = mock(AgentRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final HermesToolsetClient hermesToolsets = mock(HermesToolsetClient.class);
    private final AgentEndpointProbe endpointProbe = mock(AgentEndpointProbe.class);
    private final HermesProfileRunGate runGate = mock(HermesProfileRunGate.class);

    private final AgentDefaultToolsets defaultToolsets = new AgentDefaultToolsets(
        hermesToolsets,
        mock(ProfileSkillFiles.class),
        mock(AgentConnectorBindings.class),
        mock(BackgroundTasks.class),
        mock(PeopleProperties.class),
        agents,
        mock(TransactionTemplate.class));

    /** 그룹 공개 검사는 실제 서비스가 한다. 도구 목록을 읽는 대역만 이 테스트가 정한다. */
    private final AgentLifecycleService lifecycle = new AgentLifecycleService(
        agents,
        mock(AgentService.class),
        users,
        mock(ReservedProfileNames.class),
        mock(ProfileProvisioning.class),
        hermesToolsets,
        mock(HermesProperties.class),
        mock(PeopleProperties.class),
        mock(AgentProperties.class),
        mock(ProfileSkillFiles.class),
        mock(AgentConnectorBindings.class),
        mock(AgentConnectorDetacher.class),
        defaultToolsets,
        new AgentSandboxRelocation(defaultToolsets, runGate, mock(AgentRunningExecutions.class)),
        mock(TransactionTemplate.class),
        Clock.systemUTC(), mock(AgentProfileChanges.class));

    private final AgentAdminController controller = new AgentAdminController(
        new AgentAdminService(
            agents,
            users,
            lifecycle,
            endpointProbe,
            mock(AgentConnectorBindings.class),
            new AgentRuntimeSetting(new AgentRuntimes(List.of())),
            mock(EvaluationUserService.class),
            mock(AgentDefaultToolsets.class),
            TestAgentProfileChanges.passthrough()),
        currentUser,
        mock(AgentCapabilitiesReader.class),
        mock(PrimaryAgents.class));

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
            AgentVisibility.GROUP,
            null);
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
    @DisplayName("그룹 공개 전에 도구를 읽지 못하면 접근 범위를 바꾸지 않는다")
    void keepsAccessScopeWhenToolsUnreadableBeforeGroupPublish() {
        agent = Agent.of(
            "dad",
            "Dad",
            "dad",
            CURRENT_URL,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            1L);
        when(agents.findByCode("dad")).thenReturn(Optional.of(agent));
        when(agents.findByCodeForUpdate("dad")).thenAnswer(call -> Optional.of(agent));
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "invalid toolset response"))
            .when(hermesToolsets)
            .readEnabled(CURRENT_URL, "dad");

        assertThatThrownBy(() -> controller.update("dad", request(null)))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_UNAVAILABLE);

        assertThat(agent.visibility()).isEqualTo(AgentVisibility.PRIVATE);
        verify(agents, never()).save(agent);
    }


    @Test
    @DisplayName("그룹 공개와 주소 변경을 함께 보내도 새 주소의 도구를 검사한다")
    void checksToolsOfNewUrlWhenPublishingToGroupAndChangingUrl() {
        agent = Agent.of(
            "dad",
            "Dad",
            "dad",
            CURRENT_URL,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            1L);
        when(agents.findByCode("dad")).thenReturn(Optional.of(agent));
        when(agents.findByCodeForUpdate("dad")).thenAnswer(call -> Optional.of(agent));
        when(hermesToolsets.readEnabled("http://127.0.0.1:2/p/dad", "dad")).thenReturn(List.of("vision"));

        assertThatThrownBy(() -> controller.update("dad", request("http://127.0.0.1:2/p/dad")))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_TOOLS_REQUIRE_PRIVATE);

        assertThat(agent.apiBaseUrl()).isEqualTo(CURRENT_URL);
        assertThat(agent.visibility()).isEqualTo(AgentVisibility.PRIVATE);
        verify(agents, never()).save(agent);
    }


    @Test
    @DisplayName("그룹 에이전트를 새로 만들 때도 private toolset을 거절한다")
    void rejectsPrivateToolsetWhenCreatingGroupAgent() {
        when(agents.findByCode("group")).thenReturn(Optional.empty());
        when(hermesToolsets.readEnabled("http://127.0.0.1:2/p/group", "group-profile"))
            .thenReturn(List.of("vision"));

        assertThatThrownBy(() -> controller.create(new CreateAgentRequest(
            "group",
            "Group",
            "group-profile",
            "http://127.0.0.1:2/p/group",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.GROUP,
            null)))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.AGENT_TOOLS_REQUIRE_PRIVATE);
        verify(agents, never()).save(any(Agent.class));
    }


    @Test
    @DisplayName("provider 없이 자기만 보는 에이전트를 등록하면 주소만 확인하고 저장한다")
    void onlyProbesUrlForPrivateAgentWithoutProvider() {
        when(agents.findByCode("mom")).thenReturn(Optional.empty());
        AppUser owner = owner(7L);
        when(users.findByEmail("mom@example.com")).thenReturn(Optional.of(owner));

        AdminAgentView view = controller.create(privateRequest("mom", "http://127.0.0.1:2/p/mom/"));

        assertThat(view)
            .extracting(
                AdminAgentView::code,
                AdminAgentView::apiBaseUrl,
                AdminAgentView::visibility,
                AdminAgentView::ownerUserId)
            .containsExactly("mom", "http://127.0.0.1:2/p/mom", "PRIVATE", 7L);
        verify(endpointProbe).requireReachable("http://127.0.0.1:2/p/mom/", "mom-profile");
        verify(agents).save(any(Agent.class));
        // 자기만 보는 에이전트는 그룹 공개 검사를 하지 않는다. 실행 공간을 맞추려고 켜진 도구를 읽기만 하고, 실행 공간 도구가 꺼져 있어 쓰지 않는다.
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
    @DisplayName("그룹 에이전트를 끄는 요청은 도구를 읽지 않는다")
    void skipsToolReadWhenDisablingGroupAgent() {
        AdminAgentView view = controller.update("dad", new UpdateAgentRequest(false, AgentVisibility.GROUP, null, null, null, null));

        assertThat(view.enabled()).isFalse();
        verifyNoInteractions(hermesToolsets);
    }


    @Test
    @DisplayName("꺼진 그룹 에이전트를 켜기 전에는 private toolset을 검사한다")
    void checksPrivateToolsetBeforeEnablingDisabledGroupAgent() {
        agent.changeAccess(false, AgentVisibility.GROUP, null);
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenReturn(List.of("vision"));

        assertThatThrownBy(() -> controller.update("dad", request(null)))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_TOOLS_REQUIRE_PRIVATE);

        assertThat(agent.enabled()).isFalse();
        verify(agents, never()).save(agent);
    }


    @Test
    @DisplayName("셸이나 사진 계열만 켜진 에이전트도 주인을 바꾸고 새 주인의 실행 공간으로 다시 저장한다")
    void changesOwnerAndRewritesSandboxForNewOwner() {
        for (List<String> enabled : List.of(List.of("terminal", "web"), List.of("vision"), List.of("image_gen"))) {
            agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
            AppUser next = owner(2L);
            when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
            when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenReturn(enabled);

            controller.update(
                "dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null));

            assertThat(agent.ownerUserId()).as(enabled.toString()).isEqualTo(2L);
            List<String> desired = new ArrayList<>(enabled);
            desired.add("fos-assistant");
            verify(hermesToolsets).writeApiServerInSandbox("dad", desired, "u2");
        }
    }


    @Test
    @DisplayName("정책 밖 profile 이라 새 주인의 공간으로 옮기지 못하면 주인을 바꾸지 않는다")
    void keepsOwnerWhenSandboxCannotMove() {
        agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
        AppUser next = owner(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenReturn(List.of("terminal"));
        doThrow(new HermesRequestRejected(
            ErrorCode.AGENT_SANDBOX_UNAVAILABLE, "unlisted", new HttpClientErrorException(HttpStatus.CONFLICT), true))
                .when(hermesToolsets)
                .writeApiServerInSandbox(anyString(), anyList(), anyString());

        assertThatThrownBy(() -> controller.update(
            "dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null)))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.AGENT_SANDBOX_UNAVAILABLE);

        verify(agents, never()).save(agent);
    }


    @Test
    @DisplayName("주인 바꾸기는 Hermes 를 쓰기 전에 그 profile 의 새 실행을 막고 커밋한 뒤에 푼다")
    void blocksRunsUntilOwnerChangeCommits() {
        agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
        AppUser next = owner(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenReturn(List.of("terminal"));

        controller.update("dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null));

        InOrder order = inOrder(runGate, hermesToolsets);
        order.verify(runGate).close("dad");
        order.verify(hermesToolsets).writeApiServerInSandbox("dad", List.of("terminal", "fos-assistant"), "u2");
        verify(runGate, never()).open(anyString());

        complete(TransactionSynchronization.STATUS_COMMITTED);

        verify(runGate).open("dad");
        verify(hermesToolsets, never()).writeApiServerInSandbox(anyString(), anyList(), eq("u1"));
    }


    @Test
    @DisplayName("주인 바꾸기를 커밋하지 못하면 옛 주인의 실행 공간으로 다시 저장한 뒤 실행을 푼다")
    void restoresPreviousOwnerSandboxWhenCommitFails() {
        agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
        AppUser next = owner(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenReturn(List.of("terminal"));

        controller.update("dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null));
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        InOrder order = inOrder(runGate, hermesToolsets);
        order.verify(hermesToolsets).writeApiServerInSandbox("dad", List.of("terminal", "fos-assistant"), "u2");
        order.verify(hermesToolsets).writeApiServerInSandbox("dad", List.of("terminal", "fos-assistant"), "u1");
        order.verify(runGate).open("dad");
    }


    @Test
    @DisplayName("옛 주인의 실행 공간으로 되돌리지 못해도 그 profile 의 실행 막기를 푼다")
    void reopensRunsWhenRestoreFails() {
        agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
        AppUser next = owner(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenReturn(List.of("terminal"));
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"))
            .when(hermesToolsets)
            .writeApiServerInSandbox(anyString(), anyList(), eq("u1"));

        controller.update("dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null));
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(hermesToolsets).writeApiServerInSandbox("dad", List.of("terminal", "fos-assistant"), "u1");
        verify(runGate).open("dad");
    }


    @Test
    @DisplayName("Hermes 를 읽지 못해 실패한 주인 바꾸기는 실행을 막지 않고 아무것도 쓰지 않는다")
    void doesNotBlockRunsWhenReadFails() {
        agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
        AppUser next = owner(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        assertThatThrownBy(() -> controller.update(
            "dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null)))
                .isInstanceOf(ApiException.class);
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(runGate, never()).close(anyString());
        verify(hermesToolsets, never()).writeApiServerInSandbox(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("정책 밖이라 Hermes 가 바뀌지 않은 주인 바꾸기는 되돌리는 쓰기 없이 실행을 푼다")
    void reopensRunsWithoutRestoreWhenUnlisted() {
        agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
        AppUser next = owner(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenReturn(List.of("terminal"));
        doThrow(new HermesRequestRejected(
            ErrorCode.AGENT_SANDBOX_UNAVAILABLE, "unlisted", new HttpClientErrorException(HttpStatus.CONFLICT), true))
                .when(hermesToolsets)
                .writeApiServerInSandbox(anyString(), anyList(), anyString());

        assertThatThrownBy(() -> controller.update(
            "dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null)))
                .isInstanceOf(ApiException.class);
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(hermesToolsets, never()).writeApiServerInSandbox(anyString(), anyList(), eq("u1"));
        verify(runGate).open("dad");
    }


    @Test
    @DisplayName("커밋 여부를 모르면 되돌리는 쓰기 없이 실행을 푼다")
    void reopensRunsWithoutRestoreWhenOutcomeUnknown() {
        agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
        AppUser next = owner(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenReturn(List.of("terminal"));

        controller.update("dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null));
        complete(TransactionSynchronization.STATUS_UNKNOWN);

        verify(hermesToolsets, never()).writeApiServerInSandbox(anyString(), anyList(), eq("u1"));
        verify(runGate).open("dad");
    }


    @Test
    @DisplayName("Hermes 쓰기가 실패해 되돌려진 주인 바꾸기도 옛 주인 키로 다시 저장하고 실행을 푼다")
    void reopensRunsWhenSandboxWriteFails() {
        agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
        AppUser next = owner(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenReturn(List.of("terminal"));
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"))
            .when(hermesToolsets)
            .writeApiServerInSandbox(anyString(), anyList(), eq("u2"));

        assertThatThrownBy(() -> controller.update(
            "dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null)))
                .isInstanceOf(ApiException.class);
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(hermesToolsets).writeApiServerInSandbox("dad", List.of("terminal", "fos-assistant"), "u1");
        verify(runGate).open("dad");
    }


    @Test
    @DisplayName("셸 도구가 꺼진 에이전트는 주인을 바꿔 저장한다")
    void changesOwnerWhenShellToolsetsOff() {
        agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
        AppUser next = owner(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad")).thenReturn(List.of("web", "fos-assistant"));

        controller.update("dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null));

        assertThat(agent.ownerUserId()).isEqualTo(2L);
    }


    @Test
    @DisplayName("실행 공간을 쓰지 않는 개인 전용 도구만 켜졌으면 주인을 바꿀 수 있다")
    void changesOwnerWhenOnlyNonSandboxPrivateToolsetsOn() {
        agent.changeAccess(true, AgentVisibility.PRIVATE, 1L);
        AppUser next = owner(2L);
        when(users.findByEmail("next@example.com")).thenReturn(Optional.of(next));
        when(hermesToolsets.readEnabled(CURRENT_URL, "dad"))
            .thenReturn(List.of("browser", "session_search", "fos-assistant"));

        controller.update("dad", new UpdateAgentRequest(true, AgentVisibility.PRIVATE, "next@example.com", null, null, null));

        assertThat(agent.ownerUserId()).isEqualTo(2L);
    }


    /** 관리 요청의 트랜잭션이 끝난 것처럼 등록된 동기화를 부른다. */
    private static void complete(int status) {
        List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        registered.forEach(sync -> sync.afterCompletion(status));
    }


    private static CreateAgentRequest privateRequest(String code, String apiBaseUrl) {
        return new CreateAgentRequest(
            code,
            "Mom",
            code + "-profile",
            apiBaseUrl,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            code + "@example.com");
    }


    private static AppUser owner(Long id) {
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(id);
        return user;
    }


    private static UpdateAgentRequest request(String apiBaseUrl) {
        return new UpdateAgentRequest(true, AgentVisibility.GROUP, null, apiBaseUrl, null, null);
    }
}
