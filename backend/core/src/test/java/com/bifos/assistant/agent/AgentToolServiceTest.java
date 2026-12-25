package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.port.ProfileSkillFiles;
import com.bifos.assistant.agent.application.dto.AgentToolView;
import com.bifos.assistant.agent.application.dto.AgentToolsetsView;
import com.bifos.assistant.agent.application.AgentPendingToolsets;
import com.bifos.assistant.agent.application.AgentToolService;
import com.bifos.assistant.agent.application.ToolsetVisibilityService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient.ToolsetCatalogEntry;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

/** Hermes 설정 저장 뒤의 재조회와 대시보드 실패 처리를 본다. */
class AgentToolServiceTest {

    private final HermesToolsetClient toolsets = mock(HermesToolsetClient.class);
    private final ProfileSkillFiles skillFiles = mock(ProfileSkillFiles.class);
    private final AgentConnectorBindings connectorBindings = mock(AgentConnectorBindings.class);
    private final AgentRepository agents = mock(AgentRepository.class);
    private final AgentService agentService = mock(AgentService.class);
    private final AgentToolService service = new AgentToolService(
        toolsets,
        skillFiles,
        agentService,
        agents,
        connectorBindings,
        mock(ToolsetVisibilityService.class),
        mock(AgentPendingToolsets.class));
    private final CurrentUser owner = new CurrentUser(1L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private final CurrentUser admin = new CurrentUser(2L, "admin@example.com", "관리자", 1L, UserRole.ADMIN);
    private final Agent agent = Agent.of(
        "tools",
        "도구",
        "tools-profile",
        "http://listener.test/p/tools-profile",
        CostMode.SUBSCRIPTION,
        CredentialScope.SHARED_HOUSEHOLD,
        AgentVisibility.PRIVATE,
        1L);


    @BeforeEach
    void setUp() {
        when(agents.findByCodeForUpdate(agent.code())).thenReturn(Optional.of(agent));
        when(agentService.requireReadableForUpdate(owner, agent.code())).thenReturn(agent);
        when(toolsets.readCatalog()).thenReturn(List.of(new ToolsetCatalogEntry("web", "Web", "검색")));
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile())).thenReturn(List.of(), List.of());
    }


    @Test
    @DisplayName("기존 개인 profile에 원본 조회를 자동 제공하고 도구 설정을 보존한다")
    void originalInspectionIsAddedAutomaticallyToExistingPrivateProfile() {
        when(connectorBindings.connectorServers(agent.id())).thenReturn(Set.of("mcp-demo"));
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("web"), List.of("web", "fos-attachments"));
        service.ensureAttachmentInspection(agent);
        Mockito.verify(toolsets)
            .writeApiServer(
                agent.hermesProfile(),
                List.of("web", "fos-assistant", "fos-attachments", "mcp-demo"),
                agent.sandboxOwner());
    }


    @Test
    @DisplayName("공유 profile에는 원본 조회를 자동 제공하지 않는다")
    void sharedProfilesAreNotGivenOriginalInspection() {
        Agent shared = mock(Agent.class);
        when(shared.acceptsAttachments()).thenReturn(false);
        service.ensureAttachmentInspection(shared);
        Mockito.verifyNoInteractions(toolsets);
    }


    @Test
    @DisplayName("화면을 연 뒤 다른 곳에서 셸을 껐어도 도구 하나를 켜는 저장은 셸을 다시 켜지 않고 커넥터 서버를 남긴다")
    void togglingOneToolKeepsStateChangedElsewhere() {
        when(connectorBindings.connectorServers(agent.id())).thenReturn(Set.of("mcp-demo"));
        when(toolsets.readCatalog()).thenReturn(List.of(
            new ToolsetCatalogEntry("web", "Web", "검색"),
            new ToolsetCatalogEntry("todo", "Todo", "할 일"),
            new ToolsetCatalogEntry("terminal", "Terminal", "셸")));
        // 화면은 terminal 이 켜진 목록을 들고 있지만 서버의 지금 목록에는 없다.
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("todo", "fos-assistant", "mcp-demo"), List.of("todo", "web", "fos-assistant", "mcp-demo"));

        AgentToolsetsView result = service.toggleAsAdmin(admin, agent.code(), "web", true);

        assertThat(result.toolsets()).filteredOn(AgentToolView::enabled)
            .extracting(AgentToolView::name)
            .containsExactly("web", "todo");
        verify(toolsets).writeApiServer(
            agent.hermesProfile(), List.of("todo", "web", "fos-assistant", "mcp-demo"), agent.sandboxOwner());
    }


    @Test
    @DisplayName("도구 하나를 끄면 그 도구만 빠지고, 모르는 이름은 VALIDATION_FAILED 다")
    void toggleTurnsOffOnlyThatToolAndRejectsUnknownNames() {
        when(toolsets.readCatalog()).thenReturn(List.of(
            new ToolsetCatalogEntry("web", "Web", "검색"), new ToolsetCatalogEntry("todo", "Todo", "할 일")));
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("web", "todo"), List.of("todo"));

        service.toggleAsAdmin(admin, agent.code(), "web", false);

        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("todo", "fos-assistant"), agent.sandboxOwner());
        assertThatThrownBy(() -> service.toggleAsAdmin(admin, agent.code(), "no-such-tool", false))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }


    @Test
    @DisplayName("저장 뒤 다른 목록이 오면 적용되지 않은 오류를 돌린다")
    void returnsNotAppliedErrorWhenDifferentListComesBackAfterSave() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile())).thenReturn(List.of(), List.of());

        assertThatThrownBy(() -> service.writeAsAdmin(admin, agent.code(), List.of("web")))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_TOOLS_NOT_APPLIED);
    }


    @Test
    @DisplayName("이전 도구 화면이 내장 위임을 포함해 저장해도 다시 켜지지 않고 Control Plane MCP 는 남는다")
    void excludesNativeDelegationFromToolScreenSave() {
        when(toolsets.readCatalog()).thenReturn(List.of(
            new ToolsetCatalogEntry("web", "Web", "검색"),
            new ToolsetCatalogEntry("delegation", "내장 위임", "자식 에이전트 실행")));
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("web", "delegation"), List.of("web", "fos-assistant"));

        AgentToolsetsView result = service.writeAsAdmin(admin, agent.code(), List.of("web", "delegation"));

        assertThat(result.toolsets()).extracting(AgentToolView::name).containsExactly("web");
        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("web", "fos-assistant"), "u1");
    }


    @Test
    @DisplayName("대시보드를 읽지 못하면 HERMES UNAVAILABLE을 그대로 돌린다")
    void passesHermesUnavailableThroughWhenDashboardUnreadable() {
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "could not reach Hermes"))
            .when(toolsets)
            .readCatalog();

        assertThatThrownBy(() -> service.read(owner, agent))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
    }


    @Test
    @DisplayName("그룹 에이전트를 읽을 수 있는 다른 사용자도 주인 등급을 바꾸지 못한다")
    void otherUserReadingGroupAgentCannotChangeOwnerTier() {
        HermesToolsetClient isolatedToolsets = mock(HermesToolsetClient.class);
        AgentService isolatedAgents = mock(AgentService.class);
        AgentToolService isolatedService = new AgentToolService(
            isolatedToolsets,
            mock(ProfileSkillFiles.class),
            isolatedAgents,
            mock(AgentRepository.class),
            mock(AgentConnectorBindings.class),
            mock(ToolsetVisibilityService.class),
            mock(AgentPendingToolsets.class));
        Agent groupAgent = Agent.of(
            "group-tools",
            "그룹 도구",
            "group-tools-profile",
            "http://listener.test/p/group-tools-profile",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.GROUP,
            null);
        CurrentUser reader = new CurrentUser(2L, "reader@example.com", "읽는 사람", 1L, UserRole.MEMBER);
        when(isolatedAgents.requireReadableForUpdate(reader, groupAgent.code())).thenReturn(groupAgent);

        assertThatThrownBy(() -> isolatedService.toggleReadable(reader, groupAgent.code(), "web", false))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.FORBIDDEN);

        verifyNoInteractions(isolatedToolsets);
    }


    @Test
    @DisplayName("그룹 에이전트를 읽을 수 있는 다른 사용자도 도구 목록을 읽지 못한다")
    void otherUserReadingGroupAgentCannotReadToolList() {
        HermesToolsetClient isolatedToolsets = mock(HermesToolsetClient.class);
        AgentToolService isolatedService = new AgentToolService(
            isolatedToolsets,
            mock(ProfileSkillFiles.class),
            mock(AgentService.class),
            mock(AgentRepository.class),
            mock(AgentConnectorBindings.class),
            mock(ToolsetVisibilityService.class),
            mock(AgentPendingToolsets.class));
        Agent groupAgent = Agent.of(
            "group-read",
            "그룹 도구",
            "group-read-profile",
            "http://listener.test/p/group-read-profile",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.GROUP,
            null);
        CurrentUser reader = new CurrentUser(2L, "reader@example.com", "읽는 사람", 1L, UserRole.MEMBER);

        assertThatThrownBy(() -> isolatedService.read(reader, groupAgent))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.FORBIDDEN);

        verifyNoInteractions(isolatedToolsets);
    }


    @Test
    @DisplayName("policy에 없는 켜진 toolset은 별도 목록으로 돌린다")
    void returnsEnabledToolsetsMissingFromPolicyAsSeparateList() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("web", "connections", "memory"));

        AgentToolsetsView result = service.read(owner, agent);

        Assertions.assertThat(result.toolsets()).extracting(AgentToolView::name).containsExactly("web");
        Assertions.assertThat(result.unclassifiedEnabled()).containsExactly("connections");
    }


    @Test
    @DisplayName("붙은 커넥터 서버는 미분류 목록에 없고 저장할 때 목록 끝에 함께 보낸다")
    void leavesConnectorServersOutOfUnclassifiedAndSendsThemOnWrite() {
        when(connectorBindings.connectorServers(agent.id())).thenReturn(Set.of("demo"));
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("web", "demo", "connections"), List.of("web", "demo"), List.of("web", "demo"));

        AgentToolsetsView read = service.read(owner, agent);
        AgentToolsetsView written = service.writeAsAdmin(admin, agent.code(), List.of("web", "demo"));

        assertThat(read.unclassifiedEnabled()).containsExactly("connections");
        assertThat(written.unclassifiedEnabled()).isEmpty();
        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("web", "fos-assistant", "demo"), "u1");
    }


    @Test
    @DisplayName("저장 뒤 자동으로 켜진 미분류 toolset은 성공 응답에 남긴다")
    void keepsAutoEnabledUnclassifiedToolsetInSuccessResponse() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of(), List.of("web", "connections"));

        AgentToolsetsView result = service.writeAsAdmin(admin, agent.code(), List.of("web"));

        assertThat(result.unclassifiedEnabled()).containsExactly("connections");
        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("web", "fos-assistant"), "u1");
    }


    @Test
    @DisplayName("저장 뒤 예상하지 않은 policy known toolset은 거절한다")
    void rejectsUnexpectedPolicyKnownToolsetAfterSave() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of(), List.of("web", "terminal"));

        assertThatThrownBy(() -> service.writeAsAdmin(admin, agent.code(), List.of("web")))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_TOOLS_NOT_APPLIED);
    }


    @Test
    @DisplayName("실행 공간이 준비되지 않아 저장이 거절되면 AGENT_SANDBOX_UNAVAILABLE 을 그대로 돌린다")
    void passesSandboxUnavailableThroughWhenWriteIsRejected() {
        doThrow(new ApiException(ErrorCode.AGENT_SANDBOX_UNAVAILABLE, "the isolated shell workspace is not configured"))
            .when(toolsets)
            .writeApiServer(agent.hermesProfile(), List.of("web", "fos-assistant"), "u1");

        assertThatThrownBy(() -> service.writeAsAdmin(admin, agent.code(), List.of("web")))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.AGENT_SANDBOX_UNAVAILABLE));
    }


    @Test
    @DisplayName("올린 스킬이 있으면 skills 를 끄는 저장을 거절하고 Hermes 를 부르지 않는다")
    void rejectsDisablingSkillsWhenUploadedSkillsExistAndSkipsHermes() {
        when(skillFiles.hasUploaded(agent.hermesProfile())).thenReturn(true);

        assertThatThrownBy(() -> service.writeAsAdmin(admin, agent.code(), List.of("web")))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        verify(toolsets, Mockito.never())
            .writeApiServer(ArgumentMatchers.anyString(), ArgumentMatchers.anyList(), ArgumentMatchers.anyString());
    }


    @Test
    @DisplayName("올린 스킬이 있어도 skills 를 둔 저장은 그대로 쓴다")
    void keepsSaveThatLeavesSkillsOnEvenWithUploadedSkills() {
        when(skillFiles.hasUploaded(agent.hermesProfile())).thenReturn(true);
        when(toolsets.readCatalog())
            .thenReturn(List.of(
                new ToolsetCatalogEntry("web", "Web", "검색"),
                new ToolsetCatalogEntry("skills", "Skills", "스킬")));
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("skills"), List.of("web", "skills"));

        AgentToolsetsView result = service.writeAsAdmin(admin, agent.code(), List.of("web", "skills"));

        assertThat(result.toolsets()).extracting(AgentToolView::name).containsExactly("web", "skills");
        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("web", "skills", "fos-assistant"), "u1");
    }


    @Test
    @DisplayName("비밀 요청 스킬이 올라간 에이전트에 terminal 을 켜면 AGENT_SKILL_REQUESTS_SECRETS 로 거절하고 Hermes 에 쓰지 않는다")
    void rejectsEnablingTerminalWhenUploadedSkillRequestsSecrets() {
        when(skillFiles.uploadedRequestingSecrets(agent.hermesProfile())).thenReturn(List.of("legacy-env"));
        when(toolsets.readCatalog())
            .thenReturn(List.of(
                new ToolsetCatalogEntry("web", "Web", "검색"),
                new ToolsetCatalogEntry("terminal", "Terminal", "셸")));

        assertThatThrownBy(() -> service.writeAsAdmin(admin, agent.code(), List.of("web", "terminal")))
            .isInstanceOfSatisfying(ApiException.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.AGENT_SKILL_REQUESTS_SECRETS);
                assertThat(ex.getMessage()).endsWith(": legacy-env");
            });

        verify(toolsets, Mockito.never())
            .writeApiServer(ArgumentMatchers.anyString(), ArgumentMatchers.anyList(), ArgumentMatchers.anyString());
    }


    @Test
    @DisplayName("비밀 요청 스킬이 올라가 있어도 셸 도구가 없는 저장은 그대로 쓴다")
    void keepsSaveWithoutSandboxToolsetEvenWhenUploadedSkillRequestsSecrets() {
        when(skillFiles.uploadedRequestingSecrets(agent.hermesProfile())).thenReturn(List.of("legacy-env"));
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile())).thenReturn(List.of(), List.of("web"));

        AgentToolsetsView result = service.writeAsAdmin(admin, agent.code(), List.of("web"));

        assertThat(result.toolsets()).extracting(AgentToolView::name).containsExactly("web");
        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("web", "fos-assistant"), "u1");
    }


    @Test
    @DisplayName("비밀 요청 스킬이 올라가 있어도 주인은 그림 만들기를 켠다. 그 값에 닿는 것은 셸 계열뿐이다")
    void ownerEnablesImageToolEvenWhenUploadedSkillRequestsSecrets() {
        when(skillFiles.uploadedRequestingSecrets(agent.hermesProfile())).thenReturn(List.of("legacy-env"));
        when(toolsets.readCatalog())
            .thenReturn(List.of(
                new ToolsetCatalogEntry("web", "Web", "검색"),
                new ToolsetCatalogEntry("image_gen", "그림", "그림")));
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("web"), List.of("web", "image_gen"));

        AgentToolsetsView result = service.toggleReadable(owner, agent.code(), "image_gen", true);

        assertThat(result.toolsets()).extracting(AgentToolView::name).containsExactly("web", "image_gen");
        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("web", "image_gen", "fos-assistant"), "u1");
    }
}
