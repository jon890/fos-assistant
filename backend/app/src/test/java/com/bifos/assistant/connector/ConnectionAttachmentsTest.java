package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectorListItem;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectorListItem.Attachment;
import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.AgentLifecycleService;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.approval.application.ConnectorPolicyService;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorBindingApplier;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.ConnectorListings;
import com.bifos.assistant.connector.connection.application.ConnectionAttachments;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.DueBinding;
import com.bifos.assistant.connector.connection.domain.type.BindingOrigin;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.entity.DetachedCompanionId;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.infra.repository.DetachedCompanionRepository;
import com.bifos.assistant.connector.secret.application.ConnectorCredentials;
import com.bifos.assistant.connector.secret.application.ConnectorPolicyCredentials;
import com.bifos.assistant.connector.secret.application.dto.CredentialRejection;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.domain.ConnectorCompanion;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.SoulDocument;
import com.bifos.assistant.hermes.application.port.ConnectorInstallConflict;
import com.bifos.assistant.hermes.application.port.ConnectorProfileRejected;
import com.bifos.assistant.hermes.application.port.ConnectorSandboxUnavailable;
import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.application.port.HermesDashboardClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.connector.connection.application.ConnectorBindingAlerts;
import com.bifos.assistant.connector.connection.application.dto.AdminConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionView;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectionAttachment;
import com.bifos.assistant.connector.connection.application.dto.ResyncOutcome;
import com.bifos.assistant.connector.connection.application.dto.ConnectionAttachment.Status;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usecase.application.UseCases;
import com.bifos.assistant.usecase.application.dto.UseCaseCard;
import com.bifos.assistant.hermes.domain.ConnectorUseCase;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 준비된 연결을 기본 비서에 저절로 붙이고 독립 기능 플러그인만 그 기능의 에이전트에 붙이는지, 빠진 연결을 다시 붙이는지 본다
 * (docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」).
 *
 * <p>에이전트 만들기, 성격 쓰기, 붙이기는 실제 빈이다. 대시보드, 커넥터, 스킬, 도구 목록 경로만 대역이다.
 */
@BackendIntegrationTest
class ConnectionAttachmentsTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String DEMO = "demo-notes";
    private static final String SINGLE = "demo-single";
    private static final Map<String, String> VALUES = Map.of("token", "demo_ok_0123456789");
    private static final ConnectorManifest DEMO_MANIFEST = new ConnectorManifest(
        DEMO,
        "검사용 메모",
        "",
        List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)),
        "list_scopes",
        "demo",
        2,
        List.of(new ConnectorTool("list_scopes", "READ", "none", null, null)),
        List.of());
    private static final ConnectorManifest SINGLE_MANIFEST = new ConnectorManifest(
        SINGLE,
        "하나에만 붙는 메모",
        "",
        DEMO_MANIFEST.fields(),
        "list_scopes",
        "single",
        2,
        DEMO_MANIFEST.tools(),
        List.of(),
        ConnectorAppearance.NONE,
        true,
        false,
        null);
    private static final String SHELL = "demo-shell";
    /** 에이전트용 스킬이 셸 env 를 요구하는 플러그인이다. */
    private static final ConnectorManifest SHELL_MANIFEST = new ConnectorManifest(
        SHELL, "셸 메모", "", DEMO_MANIFEST.fields(), "list_scopes", "shell", 2, DEMO_MANIFEST.tools(), List.of(),
        ConnectorAppearance.NONE, false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null,
        null, true);
    @Autowired
    ConnectionAttachments attachments;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ConnectorPolicyService policies;

    @Autowired
    ConnectorPolicyCredentials policyCredentials;

    @Autowired
    ConnectorCredentials credentials;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    AgentCapabilitiesReader capabilities;

    @Autowired
    AgentService agentService;

    @Autowired
    ConnectorListings listings;

    @Autowired
    ConnectorBindingAlerts alerts;

    @Autowired
    AgentLifecycleService lifecycle;

    @Autowired
    UseCases useCases;

    @Autowired
    ConnectorBindingService bindingService;

    @Autowired
    ConnectorBindingApplier applier;

    @Autowired
    TestClock clock;

    @Autowired
    ConnectorConnectionService connectionService;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    DetachedCompanionRepository detachedCompanions;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    HermesDashboardClient dashboard;

    @Autowired
    HermesSkillClient skills;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    HermesProfileKeyStore keyStore;

    @Autowired
    TestPrimaryAgents primaries;

    private final List<String> createdProfiles = new ArrayList<>();


    @BeforeEach
    void setUp() {
        when(connector.readCatalog()).thenReturn(List.of(DEMO_MANIFEST, SINGLE_MANIFEST, SHELL_MANIFEST));
        when(connector.call(anyString(), anyString(), anyMap()))
            .thenReturn(CallResult.success(MAPPER.readTree("{\"ok\":true}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(new InstallResult(false, false, true));
        when(connector.unbindConnector(anyString(), anyString(), anyString())).thenReturn(new InstallResult(false, false));
        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of("list_scopes")));
        when(skills.list(anyString())).thenReturn(List.of());
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "skills", "todo"));
        when(dashboard.readSoul(anyString())).thenReturn(new SoulDocument("기본 성격", true));
    }


    @AfterEach
    void tearDown() {
        agents.findAll().stream()
            .filter(Agent::profileManaged)
            .map(Agent::hermesProfile)
            .forEach(createdProfiles::add);
        createdProfiles.forEach(keyStore::delete);
        detachedCompanions.deleteAll();
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("담당 비서와 동반 연결을 어느 순서로 준비해도 같은 연결이 두 비서에 붙는다")
    void attachesCompanionInEitherOrder(boolean hostFirst) {
        companionCatalog();
        CurrentUser owner = member();
        Agent primary = primary(owner);
        if (!hostFirst) {
            connectAndAttach(owner, DEMO);
        }
        Agent specialist = connectSpecialist(owner);
        if (hostFirst) {
            connectAndAttach(owner, DEMO);
        }

        ConnectorBinding onSpecialist = companionOf(specialist);
        assertThat(onSpecialist.origin()).isEqualTo(BindingOrigin.COMPANION);
        assertThat(bindingsOf(primary)).singleElement().satisfies(binding -> {
            assertThat(binding.connection().id()).isEqualTo(onSpecialist.connection().id());
            assertThat(binding.origin()).isEqualTo(BindingOrigin.MANUAL);
        });
    }


    @Test
    @DisplayName("동반 연결이 만료되면 자동 설치만 거두고 다시 준비되면 예약 점검이 다시 붙인다")
    void withdrawsExpiredCompanionAndRestoresIt() {
        companionCatalog();
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent specialist = connectSpecialist(owner);
        connectAndAttach(owner, DEMO);
        Long firstBindingId = companionOf(specialist).id();
        transactions.executeWithoutResult(status -> connections.findByUserIdAndConnectorId(owner.id(), DEMO)
            .orElseThrow().pending(Instant.now()));

        attachments.retryMissing();

        assertThat(bindingsOf(specialist)).extracting(binding -> binding.connection().connectorId()).containsExactly(SHELL);
        assertThat(bindingsOf(primary)).hasSize(1);
        verify(connector).unbindConnector(eq(specialist.hermesProfile()), eq(DEMO), nullable(String.class));

        connect(owner, DEMO);
        attachments.retryMissing();
        assertThat(companionOf(specialist).id()).isNotEqualTo(firstBindingId);
    }


    @Test
    @DisplayName("동반 연결을 해제하면 담당 비서와 기본 비서에서 모두 뗀다")
    void disconnectRemovesCompanion() {
        companionCatalog();
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent specialist = connectSpecialist(owner);
        connectAndAttach(owner, DEMO);

        connectionService.disconnect(owner, DEMO);
        attachments.retryMissing();

        assertThat(bindingsOf(specialist)).extracting(binding -> binding.connection().connectorId()).containsExactly(SHELL);
        assertThat(bindingsOf(primary)).isEmpty();
    }


    @Test
    @DisplayName("담당 비서에서 직접 뗀 연결은 예약이 다시 붙이지 않고, 주인이 다시 붙인 줄은 확인 대기에도 거두지 않는다")
    void remembersOwnerDetachAndKeepsManualBinding() {
        companionCatalog();
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent specialist = connectSpecialist(owner);
        connectAndAttach(owner, DEMO);

        bindingService.unbind(owner, specialist.code(), DEMO);
        attachments.retryMissing();

        assertThat(bindingsOf(specialist)).extracting(binding -> binding.connection().connectorId()).containsExactly(SHELL);
        assertThat(bindingsOf(primary)).hasSize(1);

        bindingService.bind(owner, specialist.code(), DEMO);
        transactions.executeWithoutResult(status -> connections.findByUserIdAndConnectorId(owner.id(), DEMO)
            .orElseThrow().pending(Instant.now()));
        attachments.retryMissing();

        assertThat(companionOf(specialist).origin()).isEqualTo(BindingOrigin.MANUAL);
    }


    @Test
    @DisplayName("다른 사용자의 준비된 연결은 담당 비서에 붙이지 않는다")
    void doesNotUseAnotherOwnersConnection() {
        companionCatalog();
        CurrentUser owner = member();
        CurrentUser other = member();
        primary(other);
        Agent specialist = connectSpecialist(owner);
        connectAndAttach(other, DEMO);

        attachments.retryMissing();

        assertThat(bindingsOf(specialist)).extracting(binding -> binding.connection().connectorId()).containsExactly(SHELL);
    }


    @Test
    @DisplayName("함께 쓰는 선언이 없으면 준비된 일반 연결은 기본 비서에만 붙는다")
    void undeclaredCompanionStaysOnPrimary() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent specialist = connectSpecialist(owner);
        connectAndAttach(owner, DEMO);
        attachments.retryMissing();

        assertThat(bindingsOf(specialist)).extracting(binding -> binding.connection().connectorId()).containsExactly(SHELL);
        assertThat(bindingsOf(primary)).extracting(binding -> binding.connection().connectorId()).containsExactly(DEMO);
    }


    @Test
    @DisplayName("동반 연결 설치가 연속 세 번 실패하면 멈추고 사용자가 연결을 다시 확인하면 재시도한다")
    void stopsRepeatedCompanionInstallFailures() {
        companionCatalog();
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent specialist = connectSpecialist(owner);
        when(connector.bindConnector(eq(specialist.hermesProfile()), eq(DEMO), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));

        connectAndAttach(owner, DEMO);
        assertThat(companionView(owner, specialist).preparing()).isTrue();
        for (int round = 0; round < 4; round++) {
            attachments.retryMissing();
        }

        assertThat(companionView(owner, specialist).installStalled()).isTrue();
        verify(connector, times(3)).bindConnector(eq(specialist.hermesProfile()), eq(DEMO), anyString(), anyString());
        assertThat(bindingsOf(primary)).extracting(binding -> binding.connection().connectorId()).containsExactly(DEMO);

        doReturn(new InstallResult(false, false, true)).when(connector)
            .bindConnector(eq(specialist.hermesProfile()), eq(DEMO), anyString(), anyString());
        attachments.attachReady(owner, DEMO);

        assertThat(companionOf(specialist).desiredEnabled()).isTrue();
    }


    @ParameterizedTest
    @EnumSource(value = ResyncOutcome.class, names = {"READY", "APPLY_SCHEDULED", "PROBE_FAILED"})
    @DisplayName("관리자 설치가 받아들여지면 준비 완료, 반영 대기, 도구 확인 실패 뒤에도 동반 연결을 다시 붙일 수 있다")
    void restoredCompanionCanAttachAgainAfterHostReconnects(ResyncOutcome outcome) {
        CurrentUser owner = member();
        Agent specialist = stopCompanionInstallation(owner);
        boolean reloadPending = outcome == ResyncOutcome.APPLY_SCHEDULED;
        doReturn(new InstallResult(false, false, reloadPending)).when(connector)
            .bindConnector(eq(specialist.hermesProfile()), eq(DEMO), anyString(), anyString());
        if (outcome == ResyncOutcome.PROBE_FAILED) {
            when(connector.probe(specialist.hermesProfile(), "demo")).thenReturn(new ProbeResult(false, List.of()));
        }
        CurrentUser administrator = admin();
        if (outcome == ResyncOutcome.READY) {
            assertThat(bindingService.confirmApplied(administrator, specialist.code(), DEMO, null).status())
                .isEqualTo(BindingStatus.READY);
        } else {
            ErrorCode expected = reloadPending ? ErrorCode.CONNECTOR_APPLY_SCHEDULED : ErrorCode.CONNECTOR_TOOLS_UNVERIFIED;
            assertThatThrownBy(() -> bindingService.confirmApplied(administrator, specialist.code(), DEMO, null))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(expected));
            assertThat(companionOf(specialist).status()).isEqualTo(BindingStatus.PENDING);
        }
        assertCompanionReattaches(owner, specialist);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("관리자 설치 뒤 상태나 도구 확인이 끊기면 오류를 알리고 주 연결을 다시 이을 때 동반 연결을 붙인다")
    void reattachesAfterInterruptedConfirmation(boolean duringProbe) {
        CurrentUser owner = member();
        Agent specialist = stopCompanionInstallation(owner);
        doReturn(new InstallResult(false, false)).when(connector)
            .bindConnector(eq(specialist.hermesProfile()), eq(DEMO), anyString(), anyString());
        if (duringProbe) {
            when(connector.probe(specialist.hermesProfile(), "demo")).thenThrow(new IllegalStateException("도구 확인이 끊겼다"));
        } else {
            when(connector.readConnector(specialist.hermesProfile(), DEMO)).thenThrow(new IllegalStateException("상태 확인이 끊겼다"));
        }

        assertAdminCallFailed(specialist);
        assertCompanionReattaches(owner, specialist);
    }


    @Test
    @DisplayName("관리자 설치 요청 자체가 끊기면 동반 연결의 재시도 중단 기록을 유지한다")
    void keepsCompanionStoppedAfterFailedAdminInstall() {
        CurrentUser owner = member();
        Agent specialist = stopCompanionInstallation(owner);

        assertAdminCallFailed(specialist);
        attachments.retryMissing();

        assertThat(companionView(owner, specialist).installStalled()).isTrue();
        verify(connector, times(4)).bindConnector(eq(specialist.hermesProfile()), eq(DEMO), anyString(), anyString());
    }


    private Agent stopCompanionInstallation(CurrentUser owner) {
        companionCatalog();
        primary(owner);
        Agent specialist = connectSpecialist(owner);
        when(connector.bindConnector(eq(specialist.hermesProfile()), eq(DEMO), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));
        connectAndAttach(owner, DEMO);
        attachments.retryMissing();
        attachments.retryMissing();
        assertThat(companionView(owner, specialist).installStalled()).isTrue();
        return specialist;
    }


    private void assertAdminCallFailed(Agent specialist) {
        CurrentUser administrator = admin();
        assertThatThrownBy(() -> bindingService.confirmApplied(administrator, specialist.code(), DEMO, null))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.CONNECTOR_OPERATION_FAILED));
        assertThat(companionOf(specialist).status()).isEqualTo(BindingStatus.PENDING);
    }


    private void assertCompanionReattaches(CurrentUser owner, Agent specialist) {
        Long restored = companionOf(specialist).id();

        connectionService.disconnect(owner, SHELL);
        attachments.retryMissing();
        assertThat(bindingsOf(specialist)).isEmpty();

        connectAndAttach(owner, SHELL);
        assertThat(companionOf(specialist).id()).isNotEqualTo(restored);
    }


    @Test
    @DisplayName("동반 연결의 첫 설치 응답이 끊겨도 이미 반영됐다면 재시도에서 준비 상태로 바꾼다")
    void companionRetryConfirmsAlreadyInstalledBinding() {
        companionCatalog();
        CurrentUser owner = member();
        primary(owner);
        Agent specialist = connectSpecialist(owner);
        when(connector.bindConnector(eq(specialist.hermesProfile()), eq(DEMO), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"))
            .thenReturn(new InstallResult(false, false));

        connectAndAttach(owner, DEMO);
        attachments.retryMissing();

        assertThat(companionOf(specialist).status()).isEqualTo(BindingStatus.READY);
    }


    @Test
    @DisplayName("담당 비서의 주 연결이 설치 중일 때 예약이 동반 연결을 거두지 않는다")
    void keepsCompanionWhileHostInstallationIsInFlight() {
        companionCatalog();
        CurrentUser owner = member();
        primary(owner);
        Agent specialist = connectSpecialist(owner);
        connectAndAttach(owner, DEMO);
        Long companionId = companionOf(specialist).id();
        transactions.executeWithoutResult(status -> bindings.findByAgentId(specialist.id()).stream()
            .filter(binding -> binding.connection().connectorId().equals(SHELL))
            .findFirst().orElseThrow().beginInstall(UUID.randomUUID(), Instant.now()));

        attachments.retryMissing();

        assertThat(companionOf(specialist).id()).isEqualTo(companionId);
    }


    @Test
    @DisplayName("직접 다시 붙인 줄이 남으면 설치 호출이 끊겨도 직접 뗀 선택을 비운다")
    void clearsDetachPreferenceWhenManualBindingSurvivesInstallFailure() {
        companionCatalog();
        CurrentUser owner = member();
        primary(owner);
        Agent specialist = connectSpecialist(owner);
        connectAndAttach(owner, DEMO);
        DetachedCompanionId pair = new DetachedCompanionId(companionOf(specialist).connection().id(), specialist.id());
        bindingService.unbind(owner, specialist.code(), DEMO);
        when(connector.bindConnector(eq(specialist.hermesProfile()), eq(DEMO), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));

        assertThatThrownBy(() -> bindingService.bind(owner, specialist.code(), DEMO)).isInstanceOf(ApiException.class);

        assertThat(companionOf(specialist).origin()).isEqualTo(BindingOrigin.MANUAL);
        assertThat(detachedCompanions.existsById(pair)).isFalse();
    }


    @Test
    @DisplayName("직접 다시 붙인 연결은 뗀 기록을 지우고 예약 확인이 끊겨도 자동으로 복구한다")
    void clearsDetachPreferenceAndRetriesScheduledCheck() {
        companionCatalog();
        CurrentUser owner = member();
        primary(owner);
        Agent specialist = connectSpecialist(owner);
        connectAndAttach(owner, DEMO);
        DetachedCompanionId pair = new DetachedCompanionId(companionOf(specialist).connection().id(), specialist.id());
        bindingService.unbind(owner, specialist.code(), DEMO);
        assertThat(detachedCompanions.existsById(pair)).isTrue();
        when(connector.bindConnector(eq(specialist.hermesProfile()), eq(DEMO), anyString(), anyString()))
            .thenReturn(new InstallResult(false, false, true))
            .thenThrow(DashboardCallFailed.timeout())
            .thenReturn(new InstallResult(false, false));

        bindingService.bind(owner, specialist.code(), DEMO);

        assertThat(detachedCompanions.existsById(pair)).isFalse();
        Instant scheduledAt = companionOf(specialist).applyDueAt();
        assertThat(scheduledAt).isNotNull();
        clock.set(scheduledAt);
        applier.applyDue();

        ConnectorBinding retrying = companionOf(specialist);
        assertThat(retrying.preparing(clock.instant())).isTrue();
        assertThat(retrying.applyDueAt()).isAfter(scheduledAt);
        clock.set(retrying.applyDueAt());
        applier.applyDue();
        assertThat(companionOf(specialist).status()).isEqualTo(BindingStatus.READY);
        assertThat(companionOf(specialist).origin()).isEqualTo(BindingOrigin.MANUAL);
        assertThat(detachedCompanions.existsById(pair)).isFalse();
    }


    private AgentConnectionView companionView(CurrentUser owner, Agent agent) {
        return bindingService.listForAgent(owner, agent.code()).connections().stream()
            .filter(view -> view.connectorId().equals(DEMO)).findFirst().orElseThrow();
    }


    @Test
    @DisplayName("두 담당 비서는 각자 연결 값만 받고 상대 연결 번호로 바꾼 요청은 거절한다")
    void companionCredentialsStayWithTheirOwner() {
        companionCatalog();
        CurrentUser owner = member();
        CurrentUser other = member();
        primary(owner);
        primary(other);
        Agent specialist = connectSpecialist(owner);
        Agent otherSpecialist = connectSpecialist(other);
        String otherValue = "demo_other_9876543210";
        connectAndAttach(owner, DEMO);
        connectionService.register(other, DEMO, Map.of("token", otherValue));
        attachments.attachReady(other, DEMO);
        AgentExecution run = startCompanionRun(owner, specialist);
        AgentExecution otherRun = startCompanionRun(other, otherSpecialist);
        try {
            ConnectorConnection mine = companionOf(specialist).connection();
            ConnectorConnection theirs = companionOf(otherSpecialist).connection();

            assertThat(mine.userId()).isEqualTo(owner.id());
            assertThat(theirs.userId()).isEqualTo(other.id());
            assertOnlyOwnCredentials(run, mine, theirs, VALUES.get("token"));
            assertOnlyOwnCredentials(otherRun, theirs, mine, otherValue);
        } finally {
            jdbc.update("delete from work_log where execution_id in (?, ?)", run.id(), otherRun.id());
            actions.deleteAll();
            executions.deleteAll(List.of(run, otherRun));
        }
    }


    private AgentExecution startCompanionRun(CurrentUser owner, Agent specialist) {
        Long bindingId = companionOf(specialist).id();
        transactions.executeWithoutResult(status -> bindings.findById(bindingId).orElseThrow().ready(Instant.now()));
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(specialist.id())
            .conversationId(7L)
            .profileName(specialist.hermesProfile())
            .hermesSessionId("fos-" + UUID.randomUUID())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.now())
            .build());
    }


    private void assertOnlyOwnCredentials(
        AgentExecution run, ConnectorConnection own, ConnectorConnection foreign, String expectedValue) {
        var accepted = credentials.redeem(companionTicket(run), own.vault(), DEMO);
        assertThat(accepted.rejection()).isNull();
        assertThat(accepted.values()).containsExactlyEntriesOf(Map.of("token", expectedValue));

        var rejected = credentials.redeem(companionTicket(run), foreign.vault(), DEMO);
        assertThat(rejected.rejection()).isEqualTo(CredentialRejection.CONNECTION_MISMATCH);
        assertThat(rejected.values()).isNull();
    }


    private String companionTicket(AgentExecution run) {
        String session = run.hermesSessionId();
        String callId = UUID.randomUUID().toString();
        var answer = policies.decide(run.profileName(), session, session, callId, "mcp__demo__list_scopes", "list_scopes", "{}");
        assertThat(answer.allowed()).isTrue();
        return policyCredentials.issue(answer, run.profileName(), session, session, callId).orElseThrow();
    }


    private void companionCatalog() {
        ConnectorManifest host = new ConnectorManifest(
            SHELL, "셸 메모", "", DEMO_MANIFEST.fields(), "list_scopes", "shell", 2, DEMO_MANIFEST.tools(), List.of(),
            ConnectorAppearance.NONE, false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null,
            null, true, null, null, List.of(), null, List.of(new ConnectorCompanion(DEMO, "메모를 함께 읽어요.")));
        when(connector.readCatalog()).thenReturn(List.of(host, DEMO_MANIFEST, SINGLE_MANIFEST));
    }


    private Agent connectSpecialist(CurrentUser owner) {
        return agents.findByCode(connectAndAttach(owner, SHELL).agentCode()).orElseThrow();
    }


    private ConnectionAttachment connectAndAttach(CurrentUser owner, String connectorId) {
        connect(owner, connectorId);
        return attachments.attachReady(owner, connectorId);
    }


    private ConnectorBinding companionOf(Agent agent) {
        return bindingsOf(agent).stream().filter(binding -> binding.connection().connectorId().equals(DEMO)).findFirst().orElseThrow();
    }


    @Test
    @DisplayName("독립 기능이 아닌 플러그인을 연결하면 기본 비서에 붙고 에이전트는 생기지 않는다")
    void attachesToPrimaryWithoutMakingAgent() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, DEMO);

        ConnectionAttachment result = attachments.attachReady(owner, DEMO);

        assertThat(result).isEqualTo(ConnectionAttachment.attached(primary.code(), "비서"));
        assertThat(bindingsOf(primary)).hasSize(1);
        assertThat(agentCount(owner)).isEqualTo(1);
        assertThat(attachments.attachReady(owner, DEMO))
            .as("다시 확인해도 또 붙이지 않는다")
            .isEqualTo(ConnectionAttachment.skipped(ConnectionAttachment.ALREADY_BOUND));
        assertThat(bindingsOf(primary)).hasSize(1);
    }


    @Test
    @DisplayName("독립 기능 플러그인이면 그 기능의 에이전트를 만들어 셸을 켠 뒤 붙이고 기본 비서에는 붙이지 않는다")
    void shellPluginGetsItsOwnAgent() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, SHELL);

        ConnectionAttachment result = attachments.attachReady(owner, SHELL);

        assertThat(result.status()).isEqualTo(Status.ATTACHED);
        assertThat(result.agentName()).isEqualTo("셸 메모 담당");
        Agent made = agents.findByCode(result.agentCode()).orElseThrow();
        assertThat(made.description()).isEqualTo("셸 메모 일을 맡아요");
        assertThat(made.ownerUserId()).isEqualTo(owner.id());
        verify(toolsets).writeApiServerInSandbox(
            eq(made.hermesProfile()), argThat(list -> list.contains("terminal")), nullable(String.class));
        assertThat(bindingsOf(made)).hasSize(1);
        assertThat(bindingsOf(primary)).isEmpty();
        assertThat(attachments.retryMissing()).as("예약도 독립 기능은 비서에 붙이지 않는다").isZero();
        assertThat(bindingsOf(primary)).isEmpty();
    }


    @Test
    @DisplayName("독립 기능 플러그인을 끊었다 다시 연결하기를 되풀이해도 쓰던 에이전트에 다시 붙고 에이전트가 늘지 않는다")
    void reconnectingShellPluginReusesItsAgent() {
        CurrentUser owner = member();
        primary(owner);
        connect(owner, SHELL);
        String first = attachments.attachReady(owner, SHELL).agentCode();
        jdbc.update("UPDATE agent SET name = '바꾼 이름' WHERE code = ?", first);

        for (int i = 0; i < 3; i++) {
            connectionService.disconnect(owner, SHELL);
            connect(owner, SHELL);
            assertThat(attachments.attachReady(owner, SHELL)).isEqualTo(ConnectionAttachment.attached(first, "바꾼 이름"));
        }
        assertThat(agentCount(owner)).isEqualTo(2);
    }


    @Test
    @DisplayName("사용자가 자기 에이전트에도 붙여 둘이 함께 쓰다 다시 연결하면, 떨어진 순서와 상관없이 그 기능의 에이전트로 만든 쪽에 붙는다")
    void reconnectPrefersAgentMadeForThePlugin() {
        CurrentUser owner = member();
        primary(owner);
        Agent mine = plainAgent(owner, "내가 만든 에이전트");
        connect(owner, SHELL);
        String made = attachments.attachReady(owner, SHELL).agentCode();
        bindingService.bind(owner, mine.code(), SHELL);

        for (int i = 0; i < 2; i++) {
            connectionService.disconnect(owner, SHELL);
            connect(owner, SHELL);
            assertThat(attachments.attachReady(owner, SHELL).agentCode()).isEqualTo(made);
            bindingService.bind(owner, mine.code(), SHELL);
        }

        lifecycle.delete(owner, made);
        connectionService.disconnect(owner, SHELL);
        connect(owner, SHELL);
        assertThat(attachments.attachReady(owner, SHELL).agentCode()).as("만든 에이전트를 지운 뒤에도 쓰던 에이전트가 있었으면 거기에 붙는다")
            .isEqualTo(mine.code());
        assertThat(agentCount(owner)).isEqualTo(2);
    }


    @Test
    @DisplayName("사용자가 직접 떼어 붙은 곳이 없으면 연결을 다시 확인해도 만들거나 붙이지 않고 비서에게 까닭과 에이전트 화면을 주며, 끊었다 다시 연결하면 원래 에이전트에 붙는다")
    void detachedByOwnerStaysDetachedUntilReconnected() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, SHELL);
        String made = attachments.attachReady(owner, SHELL).agentCode();

        bindingService.unbind(owner, made, SHELL);
        for (int i = 0; i < 2; i++) {
            assertThat(attachments.attachReady(owner, SHELL))
                .isEqualTo(ConnectionAttachment.skipped(ConnectionAttachment.DETACHED_BY_OWNER));
        }
        assertThat(agentCount(owner)).isEqualTo(2);
        assertThat(attachments.stopped(owner, SHELL)).as("멈춘 것이 아니다").isEmpty();
        assertThat(detachedNames(made)).as("맡기는 모델이 볼 떨어진 연결").containsExactly("셸 메모");
        assertThat(listings.list(owner, primary.id())).filteredOn(item -> SHELL.equals(item.id())).singleElement()
            .satisfies(item -> {
                assertThat(item).returns(Attachment.NONE, ConnectorListItem::thisAgent).returns("/agents/" + made, ConnectorListItem::link);
                assertThat(item.reason()).contains("직접 뗐다");
            });

        connectionService.disconnect(owner, SHELL);
        connect(owner, SHELL);
        assertThat(attachments.attachReady(owner, SHELL).agentCode()).isEqualTo(made);
        assertThat(agentCount(owner)).isEqualTo(2);
    }


    @Test
    @DisplayName("직접 뗀 연결이 준비 상태가 아니면 다시 붙일 수 없으므로 떨어진 연결로 알리지 않는다")
    void hidesDetachedConnectionThatIsNotReady() {
        CurrentUser owner = member();
        primary(owner);
        connect(owner, SHELL);
        String made = attachments.attachReady(owner, SHELL).agentCode();
        bindingService.unbind(owner, made, SHELL);

        jdbc.update("update connector_connection set status = 'PENDING' where user_id = ? and connector_id = ?", owner.id(), SHELL);

        assertThat(detachedNames(made)).isEmpty();
    }


    @Test
    @DisplayName("원래 에이전트에서 직접 뗀 뒤 다른 에이전트로 쓰다가 연결을 끊었다 다시 연결해도 원래 에이전트에 붙는다")
    void reconnectReturnsToHomeAgentEvenAfterOwnerDetachedIt() {
        CurrentUser owner = member();
        primary(owner);
        Agent mine = plainAgent(owner, "내가 만든 에이전트");
        connect(owner, SHELL);
        String made = attachments.attachReady(owner, SHELL).agentCode();
        bindingService.bind(owner, mine.code(), SHELL);
        bindingService.unbind(owner, made, SHELL);

        assertThat(attachments.attachReady(owner, SHELL)).as("다른 에이전트가 쓰고 있다")
            .isEqualTo(ConnectionAttachment.skipped(ConnectionAttachment.ALREADY_BOUND));
        connectionService.disconnect(owner, SHELL);
        connect(owner, SHELL);
        assertThat(attachments.attachReady(owner, SHELL).agentCode()).isEqualTo(made);
        assertThat(bindingsOf(mine)).isEmpty();
    }


    @Test
    @DisplayName("직접 뗀 뒤 다시 붙이면 뗀 기록이 지워지고, 뗀 에이전트를 지우면 다시 확인할 때 새로 만든다")
    void detachRecordEndsWhenAttachedAgainOrAgentDeleted() {
        CurrentUser owner = member();
        primary(owner);
        connect(owner, SHELL);
        String made = attachments.attachReady(owner, SHELL).agentCode();
        bindingService.unbind(owner, made, SHELL);
        bindingService.bind(owner, made, SHELL);
        assertThat(attachments.detachedByOwner(owner, SHELL)).isEmpty();
        assertThat(detachedNames(made)).isEmpty();

        bindingService.unbind(owner, made, SHELL);
        lifecycle.delete(owner, made);
        ConnectionAttachment replaced = attachments.attachReady(owner, SHELL);
        assertThat(replaced.status()).isEqualTo(Status.ATTACHED);
        assertThat(replaced.agentCode()).isNotEqualTo(made);
    }


    @Test
    @DisplayName("직접 뗀 뒤 다시 붙이기가 거절되면 뗀 기록이 남아, 연결을 다시 확인해도 저절로 붙이지 않는다")
    void rejectedReattachKeepsDetachRecord() {
        CurrentUser owner = member();
        primary(owner);
        Agent mine = plainAgent(owner, "내가 만든 에이전트");
        connect(owner, SHELL);
        String made = attachments.attachReady(owner, SHELL).agentCode();
        bindingService.unbind(owner, made, SHELL);

        for (RuntimeException rejected : List.of(
            new ConnectorProfileRejected(), new ConnectorInstallConflict(), new ConnectorSandboxUnavailable())) {
            for (String target : List.of(made, mine.code())) {
                doThrow(rejected).when(connector).bindConnector(anyString(), anyString(), anyString(), anyString());
                assertThatThrownBy(() -> bindingService.bind(owner, target, SHELL)).isInstanceOf(ApiException.class);
                doReturn(new InstallResult(false, false, true)).when(connector)
                    .bindConnector(anyString(), anyString(), anyString(), anyString());

                assertThat(attachments.attachReady(owner, SHELL)).as(rejected.getClass().getSimpleName())
                    .isEqualTo(ConnectionAttachment.skipped(ConnectionAttachment.DETACHED_BY_OWNER));
                assertThat(detachedNames(made)).containsExactly("셸 메모");
            }
        }
        assertThat(agentCount(owner)).isEqualTo(3);
    }


    @Test
    @DisplayName("직접 뗀 뒤 두 에이전트에 겹쳐 붙이다 모두 거절돼도 뗀 기록이 남아 저절로 붙이지 않고, 붙이는 동안에는 떨어진 연결로 보이지 않는다")
    void overlappingRejectedReattachesKeepDetachRecord() throws Exception {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent mine = plainAgent(owner, "내가 만든 에이전트");
        connect(owner, SHELL);
        String made = attachments.attachReady(owner, SHELL).agentCode();
        bindingService.unbind(owner, made, SHELL);
        String madeProfile = agents.findByCode(made).orElseThrow().hermesProfile();
        CountDownLatch firstSent = new CountDownLatch(1);
        CountDownLatch rejectFirst = new CountDownLatch(1);
        doAnswer(call -> {
            firstSent.countDown();
            assertThat(rejectFirst.await(30, TimeUnit.SECONDS)).isTrue();
            throw new ConnectorProfileRejected();
        }).when(connector).bindConnector(eq(madeProfile), anyString(), anyString(), anyString());
        CompletableFuture<Void> first = new CompletableFuture<>();
        List<String> detachedWhileAttaching = new ArrayList<>();
        List<ConnectionAttachment> checkedWhileAttaching = new ArrayList<>();
        List<Object> reasonsWhileAttaching = new ArrayList<>();
        // 뒤에 시작한 붙이기가 설치를 보내는 동안 먼저 시작한 붙이기가 거절된다.
        doAnswer(call -> {
            rejectFirst.countDown();
            assertThatThrownBy(() -> first.get(30, TimeUnit.SECONDS)).hasCauseInstanceOf(ApiException.class);
            detachedWhileAttaching.addAll(detachedNames(made));
            checkedWhileAttaching.add(attachments.attachReady(owner, SHELL));
            listings.list(owner, primary.id()).stream().filter(item -> SHELL.equals(item.id()))
                .map(ConnectorListItem::reason).filter(Objects::nonNull).forEach(reasonsWhileAttaching::add);
            throw new ConnectorProfileRejected();
        }).when(connector).bindConnector(eq(mine.hermesProfile()), anyString(), anyString(), anyString());

        // 대역 설정과 호출이 스레드 사이에서 섞이지 않게 설정을 모두 마친 뒤 시작한다.
        CompletableFuture.runAsync(() -> bindingService.bind(owner, made, SHELL))
            .whenComplete((done, failure) -> first.completeExceptionally(failure == null ? new IllegalStateException("붙었다") : failure.getCause()));
        assertThat(firstSent.await(30, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> bindingService.bind(owner, mine.code(), SHELL)).isInstanceOf(ApiException.class);

        assertThat(checkedWhileAttaching).containsExactly(ConnectionAttachment.skipped(ConnectionAttachment.ALREADY_BOUND));
        assertThat(detachedWhileAttaching).as("붙이는 동안").isEmpty();
        assertThat(reasonsWhileAttaching).as("붙이는 동안에는 직접 뗀 까닭이 아니라 준비하는 중이라고 준다").singleElement()
            .satisfies(reason -> assertThat((String)reason).contains("준비하는 중").doesNotContain("직접 뗐다"));
        doReturn(new InstallResult(false, false, true)).when(connector)
            .bindConnector(anyString(), anyString(), anyString(), anyString());
        assertThat(attachments.attachReady(owner, SHELL))
            .isEqualTo(ConnectionAttachment.skipped(ConnectionAttachment.DETACHED_BY_OWNER));
        assertThat(detachedNames(made)).containsExactly("셸 메모");
        assertThat(bindingsOf(mine)).isEmpty();
    }


    @Test
    @DisplayName("독립 기능이 배포 전부터 기본 비서와 담당에 함께 붙어 있어도, 끊었다 다시 연결하면 비서를 원래 에이전트로 적지 않고 담당에 붙는다")
    void reconnectSkipsPrimaryAsHomeAgent() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent specialist = plainAgent(owner, "셸 메모 담당");
        connect(owner, SHELL);
        bindingService.bind(owner, primary.code(), SHELL);
        bindingService.bind(owner, specialist.code(), SHELL);

        reconnectShell(owner);

        assertThat(attachments.attachReady(owner, SHELL).agentCode()).isEqualTo(specialist.code());
        assertThat(bindingsOf(primary)).isEmpty();
        assertThat(agentCount(owner)).isEqualTo(2);
    }


    @Test
    @DisplayName("기본 비서에만 붙은 옛 연결을 떼고 내 에이전트로 쓰다 끊었다 다시 연결하면 새로 만들지 않고 쓰던 에이전트에 붙는다")
    void reconnectUsesAgentAttachedAfterLeavingPrimary() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent mine = plainAgent(owner, "내가 만든 에이전트");
        connect(owner, SHELL);
        bindingService.bind(owner, primary.code(), SHELL);
        bindingService.unbind(owner, primary.code(), SHELL);
        bindingService.bind(owner, mine.code(), SHELL);

        reconnectShell(owner);

        assertThat(attachments.attachReady(owner, SHELL).agentCode()).isEqualTo(mine.code());
        assertThat(agentCount(owner)).isEqualTo(2);
    }


    @Test
    @DisplayName("원래 에이전트로 기본 비서가 이미 적혀 있으면 끊을 때 떨어진 에이전트로 바꿔 적고, 다시 연결하면 그 에이전트에 붙는다")
    void disconnectReplacesPrimaryRecordedAsHome() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent mine = plainAgent(owner, "내가 만든 에이전트");
        connect(owner, SHELL);
        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), SHELL).orElseThrow();
        connection.leftHome(primary.id());
        connections.save(connection);
        bindingService.bind(owner, mine.code(), SHELL);

        reconnectShell(owner);

        assertThat(attachments.attachReady(owner, SHELL).agentCode()).isEqualTo(mine.code());
        assertThat(agentCount(owner)).isEqualTo(2);
    }


    @Test
    @DisplayName("원래 에이전트에서 직접 뗀 뒤 그 에이전트를 지우고 다른 에이전트로 쓰다 끊었다 다시 연결하면, 쓰던 에이전트에 붙는다")
    void disconnectReplacesDeletedHomeAgent() {
        CurrentUser owner = member();
        primary(owner);
        Agent mine = plainAgent(owner, "내가 만든 에이전트");
        connect(owner, SHELL);
        String made = attachments.attachReady(owner, SHELL).agentCode();
        bindingService.unbind(owner, made, SHELL);
        lifecycle.delete(owner, made);
        bindingService.bind(owner, mine.code(), SHELL);

        reconnectShell(owner);

        assertThat(attachments.attachReady(owner, SHELL).agentCode()).isEqualTo(mine.code());
        assertThat(agentCount(owner)).isEqualTo(2);
    }


    @Test
    @DisplayName("쓰던 에이전트를 지웠으면 새로 만들고, 다시 붙이지 못하면 새로 만들지 않고 실패로 알린다")
    void deletedAgentIsReplacedAndFailedReuseMakesNothing() {
        CurrentUser owner = member();
        primary(owner);
        connect(owner, SHELL);
        String first = attachments.attachReady(owner, SHELL).agentCode();
        connectionService.disconnect(owner, SHELL);
        connect(owner, SHELL);
        String profile = agents.findByCode(first).orElseThrow().hermesProfile();
        when(connector.bindConnector(eq(profile), anyString(), anyString(), anyString())).thenThrow(new ConnectorProfileRejected());

        assertThat(attachments.attachReady(owner, SHELL))
            .isEqualTo(ConnectionAttachment.failed(ErrorCode.CONNECTOR_PROFILE_NOT_READY.name()));
        assertThat(agentCount(owner)).isEqualTo(2);

        lifecycle.delete(owner, first);
        ConnectionAttachment replaced = attachments.attachReady(owner, SHELL);
        assertThat(replaced.status()).isEqualTo(Status.ATTACHED);
        assertThat(replaced.agentCode()).isNotEqualTo(first);
        assertThat(agentCount(owner)).isEqualTo(2);
    }


    @Test
    @DisplayName("연결이 준비되지 않았으면 건너뛰고, 독립 기능 에이전트가 상한에 걸리면 연결을 그대로 두고 실패로 알린다")
    void skipsNotReadyAndReportsLimit() {
        CurrentUser owner = member();
        assertThat(attachments.attachReady(owner, SHELL))
            .isEqualTo(ConnectionAttachment.skipped(ConnectionAttachment.NOT_READY));
        connect(owner, SHELL);
        for (int i = 0; i < 5; i++) {
            plainAgent(owner, "에이전트 " + i);
        }

        assertThat(attachments.attachReady(owner, SHELL))
            .isEqualTo(ConnectionAttachment.failed(ErrorCode.AGENT_LIMIT_REACHED.name()));
        assertThat(connectionService.read(owner, SHELL).status()).isEqualTo(ConnectionStatus.READY);
        assertThat(agentCount(owner)).isEqualTo(5);
    }


    @Test
    @DisplayName("같은 연결로 두 요청이 함께 와도 기본 비서에는 한 번, 독립 기능 에이전트는 하나만 생긴다")
    void concurrentCallsAttachOnce() throws Exception {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        for (String connectorId : List.of(DEMO, SHELL)) {
            connect(owner, connectorId);
            CountDownLatch start = new CountDownLatch(1);
            CompletableFuture<ConnectionAttachment> first = CompletableFuture.supplyAsync(() -> await(start, owner, connectorId));
            CompletableFuture<ConnectionAttachment> second = CompletableFuture.supplyAsync(() -> await(start, owner, connectorId));
            start.countDown();
            assertThat(List.of(first.get(30, TimeUnit.SECONDS).status(), second.get(30, TimeUnit.SECONDS).status()))
                .containsExactlyInAnyOrder(Status.ATTACHED, Status.SKIPPED);
        }

        assertThat(bindingsOf(primary)).hasSize(1);
        assertThat(agentCount(owner)).isEqualTo(2);
    }


    @Test
    @DisplayName("옛 담당에만 붙은 준비된 연결을 예약이 기본 비서에도 붙이고 담당은 그대로 둔다")
    void retryAttachesConnectionHeldByOldSpecialist() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent specialist = plainAgent(owner, "메모 담당");
        connect(owner, DEMO);
        bindingService.bind(owner, specialist.code(), DEMO);

        assertThat(attachments.retryMissing()).isEqualTo(1);

        assertThat(bindingsOf(primary)).hasSize(1);
        assertThat(bindingsOf(specialist)).hasSize(1);
        assertThat(attachments.retryMissing()).as("붙은 뒤에는 할 일이 없다").isZero();
    }


    @Test
    @DisplayName("하나에만 붙는 연결은 옛 담당에 붙어 있는 동안 기다리고, 세 주기가 지나도 멈추지 않으며, 떨어지면 다음 주기에 비서에 붙는다")
    void singleBindingWaitsUntilOldSpecialistIsDetached() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        Agent specialist = plainAgent(owner, "메모 담당");
        connect(owner, SINGLE);
        bindingService.bind(owner, specialist.code(), SINGLE);

        for (int i = 0; i < 4; i++) {
            assertThat(attachments.retryMissing()).isZero();
        }
        assertThat(attachments.stopped(owner, SINGLE)).isEmpty();
        lifecycle.delete(owner, specialist.code());

        assertThat(attachments.retryMissing()).isEqualTo(1);
        assertThat(bindingsOf(primary)).hasSize(1);
    }


    @Test
    @DisplayName("붙이기가 실패하면 예약이 다시 붙이고, 연속 세 번 실패하면 멈춰 까닭을 남기며, 다시 확인하면 처음부터 센다")
    void stopsAfterThreeFailuresAndRestartsOnRecheck() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, DEMO);
        when(connector.bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorProfileRejected());
        String reason = ErrorCode.CONNECTOR_PROFILE_NOT_READY.name();

        assertThat(attachments.attachReady(owner, DEMO)).isEqualTo(ConnectionAttachment.failed(reason));
        attachments.retryMissing();
        assertThat(attachments.stopped(owner, DEMO)).as("두 번까지는 이어서 다시 붙인다").isEmpty();
        attachments.retryMissing();
        assertThat(attachments.stopped(owner, DEMO)).contains(ConnectionAttachment.failed(reason));
        attachments.retryMissing();
        verify(connector, times(3)).bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString());

        attachments.attachReady(owner, DEMO);
        assertThat(attachments.stopped(owner, DEMO)).isEmpty();
        doReturn(new InstallResult(false, false, true)).when(connector)
            .bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString());
        assertThat(attachments.retryMissing()).isEqualTo(1);
        assertThat(bindingsOf(primary)).hasSize(1);
    }


    @Test
    @DisplayName("멈춘 뒤 관리자가 반영해 붙었으면 까닭을 보이지 않고, 실패 기록도 지워 다음 실패를 처음부터 센다")
    void adminConfirmationClearsStoppedState() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, DEMO);
        when(connector.bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));
        attachments.attachReady(owner, DEMO);
        attachments.retryMissing();
        attachments.retryMissing();
        assertThat(attachments.stopped(owner, DEMO)).isPresent();

        doReturn(new InstallResult(false, false, false)).when(connector)
            .bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString());
        bindingService.confirmApplied(admin(), primary.code(), DEMO, null);

        assertThat(attachments.stopped(owner, DEMO)).isEmpty();
        bindings.deleteAll();
        assertThat(attachments.retryMissing()).as("기록이 남았으면 다시 붙이지 않는다").isEqualTo(1);
    }


    @Test
    @DisplayName("멈춘 연결이 다른 길로 붙은 뒤에는 예약 점검도 실패 기록을 지운다")
    void scheduledRunForgetsFailuresOfAttachedConnection() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, DEMO);
        when(connector.bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorProfileRejected());
        attachments.attachReady(owner, DEMO);
        attachments.retryMissing();
        attachments.retryMissing();
        doReturn(new InstallResult(false, false, true)).when(connector)
            .bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString());
        bindingService.bind(owner, primary.code(), DEMO);

        attachments.retryMissing();
        bindings.deleteAll();

        assertThat(attachments.stopped(owner, DEMO)).isEmpty();
        assertThat(attachments.retryMissing()).isEqualTo(1);
    }


    @Test
    @DisplayName("독립 기능을 자기 에이전트에 붙이지 못하면 바로 멈춘 것으로 알리고, 어느 에이전트에든 붙으면 거둔다")
    void shellPluginStopsAtFirstFailure() {
        CurrentUser owner = member();
        primary(owner);
        connect(owner, SHELL);
        for (int i = 0; i < 4; i++) {
            plainAgent(owner, "에이전트 " + i);
        }

        attachments.attachReady(owner, SHELL);
        assertThat(attachments.stopped(owner, SHELL))
            .contains(ConnectionAttachment.failed(ErrorCode.AGENT_LIMIT_REACHED.name()));

        bindingService.bind(owner, plainAgent(owner, "내가 만든 에이전트").code(), SHELL);
        assertThat(attachments.stopped(owner, SHELL)).isEmpty();
    }


    @Test
    @DisplayName("독립 기능을 끊었다 다시 연결할 때 설치가 실패하면 연결 응답이 멈춘 설치로 알리고, 실패 기록이 없어도 그대로다")
    void reconnectWithFailedInstallReportsStalledBinding() {
        CurrentUser owner = member();
        primary(owner);
        connect(owner, SHELL);
        String made = attachments.attachReady(owner, SHELL).agentCode();
        assertThat(connectionService.read(owner, SHELL).bindings()).singleElement()
            .satisfies(binding -> assertThat(binding.installStalled()).as("설치가 나간 바인딩").isFalse());
        connectionService.disconnect(owner, SHELL);
        connect(owner, SHELL);
        String profile = agents.findByCode(made).orElseThrow().hermesProfile();
        doThrow(new IllegalStateException("응답이 끊겼다")).when(connector)
            .bindConnector(eq(profile), anyString(), anyString(), anyString());

        assertThat(attachments.attachReady(owner, SHELL).status()).isEqualTo(Status.FAILED);
        // 실패 기록은 JVM 메모리에만 있어 Control Plane 을 다시 띄우면 사라진다.
        attachments.forgetFailures(owner, SHELL);

        assertThat(attachments.stopped(owner, SHELL)).isEmpty();
        assertThat(connectionService.read(owner, SHELL).bindings()).singleElement().satisfies(binding -> {
            assertThat(binding.agentCode()).isEqualTo(made);
            assertThat(binding.installStalled()).isTrue();
        });
    }


    @Test
    @DisplayName("설치 호출이 끊겨 줄만 남은 연결도 예약이 설치를 다시 보낸다")
    void retryResumesStalledInstall() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, DEMO);
        when(connector.bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));
        assertThat(attachments.attachReady(owner, DEMO))
            .isEqualTo(ConnectionAttachment.failed(ErrorCode.CONNECTOR_OPERATION_FAILED.name()));
        assertThat(bindingsOf(primary)).as("반쯤 반영됐을 수 있어 줄은 남는다").hasSize(1);

        doReturn(new InstallResult(false, false, true)).when(connector)
            .bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString());

        assertThat(attachments.retryMissing()).isEqualTo(1);
        assertThat(bindingsOf(primary)).singleElement().satisfies(binding -> {
            assertThat(binding.desiredEnabled()).isTrue();
            assertThat(binding.applyDueAt()).as("반영 예정을 잡았다").isNotNull();
        });
        assertThat(attachments.retryMissing()).isZero();
    }


    @Test
    @DisplayName("기본 비서의 첫 설치가 실패하면 세 번째 실패 전까지 사용자와 관리자 응답, 비서의 목록이 모두 준비하는 중으로 보고, 세 번 실패하면 모두 멈춘 것으로 본다")
    void failedFirstInstallOnPrimaryIsPreparingUntilRetriesStop() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, DEMO);
        when(connector.bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));

        attachments.attachReady(owner, DEMO);
        assertRetrying(owner, primary);
        attachments.retryMissing();
        assertThat(bindingsOf(primary).getFirst().applyFailedAt()).as("예약의 재시도는 실패 표시를 남긴다").isNotNull();
        assertRetrying(owner, primary);
        assertThat(alerts.notifyDue()).as("다시 할 예정인 동안에는 관리자에게 알리지 않는다").isZero();

        attachments.retryMissing();

        assertStalled(owner, primary);
        assertThat(alerts.notifyDue()).as("멈추면 알린다").isEqualTo(1);
    }


    @Test
    @DisplayName("기본 비서가 아닌 에이전트의 첫 설치가 실패하면 서버가 다시 하지 않으므로 처음부터 멈춘 것으로 본다")
    void failedFirstInstallOnOtherAgentIsStalledAtOnce() {
        CurrentUser owner = member();
        primary(owner);
        Agent other = plainAgent(owner, "메모 담당");
        connect(owner, DEMO);
        when(connector.bindConnector(eq(other.hermesProfile()), anyString(), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));

        assertThatThrownBy(() -> bindingService.bind(owner, other.code(), DEMO)).isInstanceOf(ApiException.class);

        assertStalled(owner, other);
    }


    @Test
    @DisplayName("접근이 철회된 사용자의 첫 설치 실패는 예약이 건너뛰므로 다시 할 예정으로 보지 않는다")
    void failedFirstInstallOfRevokedOwnerIsStalled() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, DEMO);
        when(connector.bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));
        attachments.attachReady(owner, DEMO);
        assertRetrying(owner, primary);

        jdbc.update("UPDATE allowed_person SET enabled = FALSE WHERE email = ?", owner.email());

        assertThat(adminRow(primary).preparing()).isFalse();
        assertThat(adminRow(primary).installStalled()).isTrue();
    }


    @Test
    @DisplayName("값이 거절된 연결과 카탈로그에서 꺼진 플러그인의 첫 설치 실패는 예약도 건너뛰고 다시 할 예정으로도 보지 않으며, 카탈로그를 읽지 못한 동안에는 이번 주기만 건너뛰므로 다시 할 예정이다")
    void scheduledAgreesWithRetry() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, DEMO);
        when(connector.bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));
        attachments.attachReady(owner, DEMO);
        assertRetrying(owner, primary);

        doReturn(List.of(SINGLE_MANIFEST, SHELL_MANIFEST)).when(connector).readCatalog();
        attachments.retryMissing();
        ConnectorCatalogTimes.expire();
        assertThat(adminRow(primary).preparing()).as("꺼진 플러그인").isFalse();
        assertThat(adminRow(primary).installStalled()).isTrue();

        doThrow(new IllegalStateException("down")).when(connector).readCatalog();
        attachments.retryMissing();
        ConnectorCatalogTimes.expire();
        assertThat(adminRow(primary).preparing()).as("카탈로그를 읽지 못했다").isTrue();

        doReturn(List.of(DEMO_MANIFEST, SINGLE_MANIFEST, SHELL_MANIFEST)).when(connector).readCatalog();
        when(connector.call(anyString(), anyString(), anyMap())).thenReturn(CallResult.failure(ConnectorCallError.CREDENTIAL_REJECTED));
        assertThatThrownBy(() -> connectionService.check(owner, DEMO)).isInstanceOf(ApiException.class);
        attachments.retryMissing();
        assertThat(adminRow(primary).preparing()).as("값이 거절된 연결").isFalse();
        assertThat(adminRow(primary).installStalled()).isTrue();
        verify(connector, times(1)).bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString());

        jdbc.update("UPDATE connector_connection SET status = 'READY' WHERE user_id = ?", owner.id());
        assertThat(adminRow(primary).preparing()).isTrue();
        attachments.retryMissing();
        verify(connector, times(2)).bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("관리자 알림과 이미 붙은 연결의 붙이기는 사용자와 에이전트를 잠근 트랜잭션 안에서 카탈로그를 읽지 않는다")
    void readsCatalogOutsideLocks() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        failInstallTwice(owner, primary);
        List<Boolean> insideTransaction = new ArrayList<>();
        doAnswer(call -> {
            insideTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
            return List.of(DEMO_MANIFEST, SINGLE_MANIFEST, SHELL_MANIFEST);
        }).when(connector).readCatalog();

        assertThat(alerts.notifyDue()).isZero();
        assertThat(insideTransaction).as("알림").isNotEmpty().containsOnly(false);

        insideTransaction.clear();
        assertThat(bindingService.bind(owner, primary.code(), DEMO).preparing()).isTrue();
        assertThat(insideTransaction).as("붙이기").isNotEmpty().containsOnly(false);
    }


    @Test
    @DisplayName("앞선 시도의 실패 표시가 남은 연결도 설치를 다시 보내는 동안에는 멈춤이 아니라 준비 중으로 보이고, 또 실패하면 멈춘다")
    void resendingInstallShowsPendingNotStopped() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        failInstallTwice(owner, primary);
        List<Object> during = new ArrayList<>();
        doAnswer(call -> {
            during.add(standing(owner, primary));
            during.add(connectionService.read(owner, DEMO).bindings().getFirst().applyFailed());
            throw new IllegalStateException("응답이 끊겼다");
        }).when(connector).bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString());

        attachments.retryMissing();

        assertThat(during).containsExactly(Attachment.PENDING, false);
        assertThat(standing(owner, primary)).isEqualTo(Attachment.STOPPED);
        assertThat(bindingsOf(primary).getFirst().applyFailedAt()).as("또 실패하면 실패 표시를 다시 남긴다").isNotNull();
    }


    @Test
    @DisplayName("설치가 두 번 끊긴 뒤 재시작이 필요하다는 답으로 성공하면 실패 표시가 지워져 재시작 감지가 그 연결을 이어받는다")
    void restartRequiredAfterTwoFailuresIsPickedUp() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        failInstallTwice(owner, primary);
        jdbc.update("UPDATE agent_connector_binding SET admin_notified_at = waiting_since WHERE agent_id = ?", primary.id());

        doReturn(new InstallResult(true, false)).when(connector)
            .bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString());
        assertThat(attachments.retryMissing()).isEqualTo(1);

        ConnectorBinding resumed = bindingsOf(primary).getFirst();
        assertThat(resumed.applyFailedAt()).as("성공한 뒤에는 실패 표시가 없다").isNull();
        assertThat(resumed.restartRequired()).isTrue();
        assertThat(resumed.waitingSince()).as("새 대기로 다시 센다").isNotNull();
        assertThat(resumed.adminNotifiedAt()).as("새 대기가 길어지면 다시 알릴 수 있다").isNull();
        assertThat(bindings.findRestartWaiting(Instant.now().plusSeconds(60))).extracting(DueBinding::bindingId).containsExactly(resumed.id());
    }


    @Test
    @DisplayName("설치가 두 번 끊긴 뒤 껐다 켜야 한다는 답으로 성공하면 실패 표시가 지워져 껐다 켜기가 그 연결을 이어받는다")
    void cycleRequiredAfterTwoFailuresIsPickedUp() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        failInstallTwice(owner, primary);

        doReturn(new InstallResult(true, false, false, true, false)).when(connector)
            .bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString());
        assertThat(attachments.retryMissing()).isEqualTo(1);

        ConnectorBinding resumed = bindingsOf(primary).getFirst();
        assertThat(resumed.applyFailedAt()).as("성공한 뒤에는 실패 표시가 없다").isNull();
        assertThat(bindings.findCycling()).extracting(DueBinding::bindingId).containsExactly(resumed.id());
    }


    @Test
    @DisplayName("끊은 연결, 접근이 철회된 사용자, 카탈로그를 읽지 못한 주기에는 붙이지 않고 실패로 세지도 않는다")
    void retrySkipsDisconnectedRevokedAndUnreadableCatalog() {
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, DEMO);
        attachments.attachReady(owner, DEMO);
        connectionService.disconnect(owner, DEMO);
        assertThat(attachments.retryMissing()).as("끊은 뒤 다시 붙지 않는다").isZero();
        assertThat(bindingsOf(primary)).isEmpty();

        connect(owner, DEMO);
        when(connector.readCatalog()).thenThrow(new IllegalStateException("down"));
        for (int i = 0; i < 4; i++) {
            assertThat(attachments.retryMissing()).isZero();
        }
        assertThat(attachments.stopped(owner, DEMO)).isEmpty();

        doReturn(List.of(DEMO_MANIFEST, SINGLE_MANIFEST, SHELL_MANIFEST)).when(connector).readCatalog();
        jdbc.update("UPDATE allowed_person SET enabled = FALSE WHERE email = ?", owner.email());
        assertThat(attachments.retryMissing()).as("접근이 철회됐다").isZero();
        jdbc.update("UPDATE allowed_person SET enabled = TRUE WHERE email = ?", owner.email());
        assertThat(attachments.retryMissing()).isEqualTo(1);
    }


    @Test
    @DisplayName("붙인 바인딩이 준비되면 그 플러그인의 사례가 사용 사례의 위 묶음으로 올라간다(spec REQ5)")
    void attachedConnectorCasesMoveToAvailable() {
        when(connector.readCatalog()).thenReturn(List.of(withUseCase(DEMO_MANIFEST), SINGLE_MANIFEST));
        CurrentUser owner = member();
        Agent primary = primary(owner);
        connect(owner, DEMO);
        assertThat(useCases.board(owner).connectable()).extracting(UseCaseCard::connectorId).contains(DEMO);

        attachments.attachReady(owner, DEMO);
        jdbc.update("UPDATE agent_connector_binding SET status = 'READY', restart_required = FALSE WHERE agent_id = ?", primary.id());

        assertThat(useCases.board(owner).available()).extracting(UseCaseCard::connectorId).contains(DEMO);
        assertThat(useCases.board(owner).connectable()).extracting(UseCaseCard::connectorId).doesNotContain(DEMO);
    }


    private ConnectionAttachment await(CountDownLatch start, CurrentUser owner, String connectorId) {
        try {
            start.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
        return attachments.attachReady(owner, connectorId);
    }


    /** 첫 붙이기와 다음 주기의 다시 보내기가 모두 끊겨 자동 반영 실패 표시가 남은 상태로 만든다. */
    private void failInstallTwice(CurrentUser owner, Agent primary) {
        connect(owner, DEMO);
        when(connector.bindConnector(eq(primary.hermesProfile()), anyString(), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));
        attachments.attachReady(owner, DEMO);
        attachments.retryMissing();
        assertThat(bindingsOf(primary)).singleElement().satisfies(binding -> assertThat(binding.applyFailedAt()).isNotNull());
    }


    /** 연결 화면, 에이전트 화면, 관리자 목록, 비서의 목록이 모두 서버가 다시 할 예정인 줄로 보는가. */
    private void assertRetrying(CurrentUser owner, Agent agent) {
        assertStates(owner, agent, false, false, true);
        assertThat(adminRow(agent).recheckable(alerts.staleBefore())).as("관리자가 누를 일이 없다").isFalse();
        assertThat(standing(owner, agent)).isEqualTo(Attachment.PENDING);
    }


    /** 같은 네 곳이 모두 멈춘 줄로 보는가. */
    private void assertStalled(CurrentUser owner, Agent agent) {
        assertStates(owner, agent, bindingsOf(agent).getFirst().applyFailedAt() != null, true, false);
        assertThat(adminRow(agent).recheckable(alerts.staleBefore())).isTrue();
        assertThat(standing(owner, agent)).isEqualTo(Attachment.STOPPED);
    }


    private void assertStates(CurrentUser owner, Agent agent, boolean applyFailed, boolean installStalled, boolean preparing) {
        assertThat(connectionService.read(owner, DEMO).bindings()).as("연결 화면").singleElement()
            .extracting(BoundAgentSummary::applyFailed, BoundAgentSummary::installStalled, BoundAgentSummary::preparing)
            .containsExactly(applyFailed, installStalled, preparing);
        assertThat(bindingService.listForAgent(owner, agent.code()).connections()).as("에이전트 화면").singleElement()
            .extracting(AgentConnectionView::applyFailed, AgentConnectionView::installStalled, AgentConnectionView::preparing)
            .containsExactly(applyFailed, installStalled, preparing);
        assertThat(adminRow(agent)).as("관리자 목록")
            .extracting(AdminConnectionSnapshot::applyFailed, AdminConnectionSnapshot::installStalled, AdminConnectionSnapshot::preparing)
            .containsExactly(applyFailed, installStalled, preparing);
    }


    private AdminConnectionSnapshot adminRow(Agent agent) {
        return connectionService.listForAdmin(admin()).stream()
            .filter(row -> agent.code().equals(row.agentCode())).findFirst().orElseThrow();
    }


    /** 비서의 {@code connector_list} 가 주는 붙은 상태다. */
    private Attachment standing(CurrentUser owner, Agent agent) {
        return listings.list(owner, agent.id()).stream()
            .filter(item -> DEMO.equals(item.id())).findFirst().orElseThrow().thisAgent();
    }


    private void reconnectShell(CurrentUser owner) {
        connectionService.disconnect(owner, SHELL);
        connect(owner, SHELL);
    }


    private Agent primary(CurrentUser owner) {
        return primaries.make(owner, plainAgent(owner, "비서"));
    }


    private List<String> detachedNames(String code) {
        Agent agent = agents.findByCode(code).orElseThrow();
        return capabilities.read(List.of(agent)).get(agent.id()).detachedConnectors();
    }


    private long agentCount(CurrentUser owner) {
        return agents.countByOwnerUserIdAndDeletedAtIsNull(owner.id());
    }


    private static ConnectorManifest withUseCase(ConnectorManifest manifest) {
        return new ConnectorManifest(
            manifest.id(), manifest.title(), manifest.description(), manifest.fields(), manifest.verifyTool(),
            // 사용 사례 탭은 안정 플러그인의 사례만 담는다(connector-tiers 설계).
            manifest.mcpServer(), manifest.schema(), manifest.tools(), manifest.skills(),
            new ConnectorAppearance(null, null, null, null, null, "stable"),
            manifest.singleBinding(), manifest.ownerBrowser(), manifest.ownerBrowserLoginUrl(), null, null, null, null, null,
            null, null, List.of(new ConnectorUseCase("notes", "메모 정리", "오늘 메모를 정리해 줘", null, null, null)));
    }


    private void connect(CurrentUser owner, String connectorId) {
        connectionService.register(owner, connectorId, VALUES);
    }


    private List<ConnectorBinding> bindingsOf(Agent agent) {
        return bindings.findByAgentId(agent.id());
    }


    /** 사람이 등록한 profile 을 쓰는 에이전트다. 지우기가 profile 을 거두지 않는다. */
    private Agent plainAgent(CurrentUser owner, String name) {
        String code = "sp-" + UUID.randomUUID().toString().substring(0, 13);
        return agents.save(Agent.of(
            code,
            name,
            "profile-" + code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            owner.id()));
    }


    private CurrentUser member() {
        return user(UserRole.MEMBER);
    }


    private CurrentUser admin() {
        return user(UserRole.ADMIN);
    }


    private CurrentUser user(UserRole role) {
        String suffix = UUID.randomUUID().toString();
        AppUser saved = users.save(AppUser.of("specialist-" + suffix + "@example.com", suffix, 1L, role));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }

}
