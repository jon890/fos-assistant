package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.application.port.ProfileSkillFiles;
import com.bifos.assistant.agent.application.AgentDefaultToolsets;
import com.bifos.assistant.agent.config.PeopleProperties;
import com.bifos.assistant.agent.domain.Agent;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Optional;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.application.dto.PendingToolsetOutcome;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 기본 도구를 켤 때 셸 계열이 실행 공간 없이 켜지지 않는지 본다. */
class AgentDefaultToolsetsTest {

    private static final List<String> DEFAULTS = List.of("web", "terminal", "file", "code_execution");

    private final HermesToolsetClient toolsets = mock(HermesToolsetClient.class);
    private final ProfileSkillFiles skillFiles = mock(ProfileSkillFiles.class);
    private final AgentConnectorBindings connectorBindings = mock(AgentConnectorBindings.class);
    private final AgentRepository agents = mock(AgentRepository.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final AgentDefaultToolsets service = new AgentDefaultToolsets(
        toolsets, skillFiles, connectorBindings, mock(BackgroundTasks.class), new PeopleProperties(CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, List.of()), agents,
        transactions);
    private final Agent agent = agent();


    @BeforeEach
    void setUp() {
        doAnswer(call -> {
            call.<Consumer<TransactionStatus>>getArgument(0).accept(null);
            return null;
        }).when(transactions).executeWithoutResult(any());
        when(agents.findByIdForUpdate(any())).thenReturn(Optional.of(agent));
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile())).thenReturn(List.of("delegation"));
        when(connectorBindings.connectorServers(any())).thenReturn(Set.of());
        when(skillFiles.uploadedRequestingSecrets(anyString())).thenReturn(List.of());
    }


    @Test
    @DisplayName("실행 공간이 있으면 내장 위임을 빼고 기본 도구를 더해 실행 공간 쓰기로 쓴다")
    void writesDefaultsInSandboxWhenRegistered() {
        service.apply(agent, DEFAULTS);

        List<String> expected = List.of("web", "terminal", "file", "code_execution", "fos-assistant");
        verify(toolsets).writeApiServerInSandbox(agent.hermesProfile(), expected, "u1");
        verify(toolsets, never()).writeApiServer(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("실행 공간이 없으면 셸 계열을 빼고 web 만 더한다")
    void dropsShellToolsetsWhenSandboxUnavailable() {
        doThrow(new ApiException(ErrorCode.AGENT_SANDBOX_UNAVAILABLE, "no sandbox"))
            .when(toolsets)
            .writeApiServerInSandbox(anyString(), anyList(), anyString());

        service.apply(agent, DEFAULTS);

        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("web", "fos-assistant"), "u1");
    }


    /**
     * 새 profile 의 틀은 원본 조회 도구를 켠다. profile plugin 이 등록한 toolset 이라 목록에서 빠져도 Hermes 가 켜므로, 빼고 보내면 대시보드
     * plugin 이 「요청 목록에 없는 도구가 열린다」 로 거절한다. 로컬 실측에서 새 profile 의 첫 기본 도구 저장이 이렇게 한 번 거절됐다.
     */
    @Test
    @DisplayName("첫 기본 도구 저장은 실행 공간이 있든 없든 켜진 원본 조회 도구를 목록에 남긴다")
    void keepsEnabledAttachmentInspectionInDefaultWrites() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("delegation", "fos-assistant", "fos-attachments"));
        doThrow(new ApiException(ErrorCode.AGENT_SANDBOX_UNAVAILABLE, "no sandbox"))
            .when(toolsets)
            .writeApiServerInSandbox(anyString(), anyList(), anyString());

        service.apply(agent, DEFAULTS);

        verify(toolsets).writeApiServerInSandbox(
            agent.hermesProfile(),
            List.of("web", "terminal", "file", "code_execution", "fos-assistant", "fos-attachments"),
            "u1");
        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("web", "fos-assistant", "fos-attachments"), "u1");
    }


    @Test
    @DisplayName("셸 계열이 이미 켜진 profile 은 실행 공간이 없을 때 다시 쓰지 않는다")
    void skipsFallbackWhenShellAlreadyEnabledWithoutSandbox() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile())).thenReturn(List.of("terminal"));
        doThrow(new ApiException(ErrorCode.AGENT_SANDBOX_UNAVAILABLE, "no sandbox"))
            .when(toolsets)
            .writeApiServerInSandbox(anyString(), anyList(), anyString());

        service.apply(agent, DEFAULTS);

        verify(toolsets, never()).writeApiServer(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("실행 공간이 아닌 까닭의 거절이면 셸 계열을 뺀 쓰기로 넘어가지 않는다")
    void doesNotFallBackOnOtherRejections() {
        doThrow(new ApiException(ErrorCode.CONNECTOR_OPERATION_FAILED, "connector server missing"))
            .when(toolsets)
            .writeApiServerInSandbox(anyString(), anyList(), anyString());

        service.apply(agent, DEFAULTS);

        verify(toolsets, never()).writeApiServer(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("셸 계열이 없는 기본값은 local 금지 칸 없이 쓴다")
    void writesWithoutSandboxRequirementWhenNoShellToolset() {
        service.apply(agent, List.of("web"));

        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("web", "fos-assistant"), "u1");
        verify(toolsets, never()).writeApiServerInSandbox(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("기본값이 비었으면 Hermes 를 부르지 않는다")
    void doesNothingWhenDefaultsAreEmpty() {
        service.apply(agent, List.of());

        verifyNoInteractions(toolsets);
    }


    @Test
    @DisplayName("이미 다 켜져 있으면 쓰지 않는다")
    void skipsWriteWhenAlreadyEnabled() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile())).thenReturn(DEFAULTS);

        service.apply(agent, DEFAULTS);

        verify(toolsets, never()).writeApiServerInSandbox(anyString(), anyList(), anyString());
        verify(toolsets, never()).writeApiServer(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("Hermes 가 실패해도 예외를 올리지 않는다")
    void swallowsHermesFailure() {
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"))
            .when(toolsets)
            .writeApiServerInSandbox(anyString(), anyList(), anyString());

        service.apply(agent, DEFAULTS);

        verify(toolsets, never()).writeApiServer(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("비밀을 요청하는 올린 스킬이 있으면 셸 계열을 켜지 않는다")
    void dropsShellToolsetsWhenSkillRequestsSecrets() {
        when(skillFiles.uploadedRequestingSecrets(agent.hermesProfile())).thenReturn(List.of("leaky"));

        service.apply(agent, DEFAULTS);

        verify(toolsets).writeApiServer(agent.hermesProfile(), List.of("web", "fos-assistant"), "u1");
        verify(toolsets, never()).writeApiServerInSandbox(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("기다리는 셸 계열은 비밀값 요청 스킬이 있으면 켜지 않고, 그림과 동영상 만들기는 스킬과 상관없이 켠다")
    void pendingShellWaitsOnSecretSkillsButImageToolsDoNot() {
        when(skillFiles.uploadedRequestingSecrets(agent.hermesProfile())).thenReturn(List.of("leaky"));

        assertThat(service.enablePending(agent, List.of("terminal", "image_gen")))
            .isEqualTo(PendingToolsetOutcome.SKILL_REQUESTS_SECRETS);
        verify(toolsets, never()).writeApiServerInSandbox(anyString(), anyList(), anyString());

        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("delegation"))
            .thenReturn(List.of("delegation", "image_gen", "video_gen"));
        assertThat(service.enablePending(agent, List.of("image_gen", "video_gen")))
            .isEqualTo(PendingToolsetOutcome.ENABLED);
        verify(toolsets).writeApiServerInSandbox(
            agent.hermesProfile(), List.of("image_gen", "video_gen", "fos-assistant"), "u1");
    }


    @Test
    @DisplayName("실행 공간이 필요 없는 대기 도구는 Control Plane 도구와 켜진 원본 조회 도구를 남겨 저장한다")
    void enablesSafePendingToolsWithInternalToolsets() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(List.of("delegation", "fos-assistant", "fos-attachments"))
            .thenReturn(List.of("web", "fos-assistant", "fos-attachments"));

        assertThat(service.enablePending(agent, List.of("web"))).isEqualTo(PendingToolsetOutcome.ENABLED);

        verify(toolsets).writeApiServer(
            agent.hermesProfile(), List.of("web", "fos-assistant", "fos-attachments"), "u1");
        verify(toolsets, never()).writeApiServerInSandbox(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("붙은 커넥터 서버 이름을 목록 끝에 함께 보낸다")
    void keepsConnectorServersInWrittenList() {
        when(connectorBindings.connectorServers(any())).thenReturn(Set.of("gmail"));

        service.apply(agent, List.of("web"));

        verify(toolsets)
            .writeApiServer(agent.hermesProfile(), List.of("web", "fos-assistant", "gmail"), "u1");
    }


    @Test
    @DisplayName("넘겨받은 에이전트가 아니라 잠그고 다시 읽은 에이전트의 주인 키로 켠다")
    void appliesToLatestLockedEntity() {
        Agent latest = agent();
        ReflectionTestUtils.setField(latest, "ownerUserId", 9L);
        when(agents.findByIdForUpdate(any())).thenReturn(Optional.of(latest));

        service.apply(agent, List.of("web", "terminal", "image_gen"));

        verify(toolsets).writeApiServerInSandbox(
            latest.hermesProfile(), List.of("web", "terminal", "image_gen", "fos-assistant"), "u9");
        verify(toolsets, never()).writeApiServerInSandbox(anyString(), anyList(), eq("u1"));
    }


    @Test
    @DisplayName("이미 켜진 실행 공간 도구를 지금 주인 키로 다시 저장한다")
    void rewritesSandboxWithOwnerKey() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile())).thenReturn(List.of("web", "terminal"));

        service.rewriteSandbox(agent);

        verify(toolsets).writeApiServerInSandbox(agent.hermesProfile(), List.of("web", "terminal", "fos-assistant"), "u1");
    }


    @Test
    @DisplayName("실행 공간 도구가 꺼져 있으면 다시 저장하지 않는다")
    void skipsSandboxRewriteWithoutSandboxTools() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile())).thenReturn(List.of("web"));

        service.rewriteSandbox(agent);

        verify(toolsets, never()).writeApiServerInSandbox(anyString(), anyList(), anyString());
        verify(toolsets, never()).writeApiServer(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("정책 밖 profile 이라 실행 공간을 다시 저장하지 못하면 AGENT_SANDBOX_UNAVAILABLE 로 올린다")
    void failsSandboxRewriteOutsidePolicy() {
        when(toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile())).thenReturn(List.of("terminal"));
        HermesRequestRejected unlisted = mock(HermesRequestRejected.class);
        when(unlisted.profileUnlisted()).thenReturn(true);
        doThrow(unlisted).when(toolsets).writeApiServerInSandbox(anyString(), anyList(), anyString());

        assertThatThrownBy(() -> service.rewriteSandbox(agent))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.AGENT_SANDBOX_UNAVAILABLE));
    }


    @Test
    @DisplayName("잠그고 다시 읽은 에이전트가 없거나 지워졌으면 아무것도 쓰지 않는다")
    void skipsDeletedAgent() {
        when(agents.findByIdForUpdate(any())).thenReturn(Optional.empty());

        service.apply(agent, DEFAULTS);

        verify(toolsets, never()).writeApiServer(anyString(), anyList(), any());
        verify(toolsets, never()).writeApiServerInSandbox(anyString(), anyList(), anyString());
    }


    private static Agent agent() {
        return Agent.of(
            "basic",
            "기본",
            "basic",
            "http://listener.test/p/basic",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            1L);
    }
}
