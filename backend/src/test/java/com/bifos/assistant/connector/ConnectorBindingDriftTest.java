package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.ConnectorBindingAlerts;
import com.bifos.assistant.connector.connection.application.ConnectorBindingApplier;
import com.bifos.assistant.connector.connection.application.ConnectorBindingCycles;
import com.bifos.assistant.connector.connection.application.ConnectorGatewayRestarts;
import com.bifos.assistant.connector.connection.application.ConnectorInstallAttempts;
import com.bifos.assistant.connector.connection.config.ConnectorBindingProperties;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.SkippedSkill;
import com.bifos.assistant.connector.connection.domain.ReadyBinding;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorField;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.infra.NotificationRepository;
import com.bifos.assistant.people.domain.AllowedPerson;
import com.bifos.assistant.people.infra.AllowedPersonRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 정의 어긋남 점검이 설치가 어긋난 {@code READY} 바인딩만 다시 맞추고 그룹 관리자에게 알리는지 본다(ADR-20261009 /
 * connector-install-drift).
 *
 * <p>테스트 클래스에 트랜잭션을 두지 않는다. 점검이 바인딩마다 여는 트랜잭션과 주기 끝의 알림 트랜잭션이 실제로 돌아야 한다. 대시보드의
 * 커넥터 경로만 대역이다.
 *
 * <p>점검 위치와 연속 어긋남 횟수는 점검 컴포넌트의 필드다. Spring 이 만든 하나를 함께 쓰면 앞 시험의 값이 남으므로 시험마다 새로 만든다.
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ConnectorBindingDriftTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String DEMO = "demo-notes";
    private static final String PLAIN = "demo-plain";
    /** 이 검사만 쓰는 그룹이다. 정리할 때 이 그룹의 사용자와 알림만 지운다. */
    private static final long GROUP = 7_301L;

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
    private static final ConnectorManifest PLAIN_MANIFEST = new ConnectorManifest(PLAIN, "칸 없는 서버", "", List.of(), "ping", "plain", 1, List.of());
    /** 반영 맞추기의 설치 판정을 통과하는 설치 상태다. */
    private static final ConnectorState INSTALLED = new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND);
    /** manifest 가 바뀌어 그 커넥터 항목만 {@code configured} 가 거짓인 설치 상태다. */
    private static final ConnectorState DRIFTED = new ConnectorState("p", true, false, false, true, HermesConnectorClient.MODE_BIND);

    /** 지금 카탈로그 선언의 금융 보호 해시다. 바인딩 guard 가 이 값과 다르면 낡은 것이다. */
    private static final String DECLARED_SHA = "b".repeat(64);
    /** 주문서 준비처럼 금융 보호를 선언한 같은 커넥터다. 바인딩 guard 해시를 대조하게 한다. */
    private static final ConnectorManifest GUARDED_MANIFEST = new ConnectorManifest(
        DEMO,
        "검사용 메모",
        "",
        List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)),
        "list_scopes",
        "demo",
        2,
        List.of(new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool("prepare", "READ", "none", null, null),
            new ConnectorTool("fill", "PURCHASE", "always", null, null)),
        List.of(), null, false, false, null,
        MAPPER.readTree("""
            {"protocol":"approval-claim-v2","prepare_tool":"prepare","scope_fields":[],
             "operations":{"fill":"CREATE"},"kinds":{"fill":"CHECKOUT"}}"""),
        DECLARED_SHA, null, null);

    /** 자동 반영 실패 알림의 본문 조각이다. 문구는 {@code ConnectorBindingAlerts} 가 갖는다. */
    private static final String FAILED_BODY = "자동으로 반영하지 못했어요";

    @Autowired
    ConnectorBindingService service;

    @Autowired
    ConnectorBindingProperties properties;

    @Autowired
    ConnectorConnectionService connectionService;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    NotificationRepository notificationRows;

    @Autowired
    ConnectorInstallAttempts attempts;

    @Autowired
    ConnectorBindingCycles cycles;

    @Autowired
    ConnectorGatewayRestarts restarts;

    @Autowired
    ConnectorBindingAlerts alerts;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    Clock clock;

    @Autowired
    JdbcTemplate jdbc;

    private ConnectorBindingApplier applier;
    private CurrentUser owner;
    private AppUser admin;
    private AppUser revokedAdmin;
    private Agent agent;
    private ConnectorBinding demo;
    private ConnectorBinding plain;


    @BeforeEach
    void setUp() {
        when(connector.readCatalog()).thenReturn(List.of(DEMO_MANIFEST, PLAIN_MANIFEST));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(MAPPER.readTree("{\"ok\":true}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(true, false));
        when(connector.readConnector(anyString(), anyString())).thenReturn(INSTALLED);
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of("list_scopes")));

        owner = member();
        admin = user(UserRole.ADMIN);
        revokedAdmin = user(UserRole.ADMIN);
        transactions.executeWithoutResult(status -> {
            AllowedPerson person = people.save(
                AllowedPerson.of(revokedAdmin.email(), "사용자", "revoked-" + revokedAdmin.id()));
            person.disable();
            people.saveAndFlush(person);
        });
        agent = agent(owner);
        connectionService.register(owner, DEMO, Map.of("token", "demo_ok_0123456789"));
        connectionService.register(owner, PLAIN, Map.of());
        service.bind(owner, agent.code(), DEMO);
        service.bind(owner, agent.code(), PLAIN);
        // 붙이기는 재시작 대기로 끝난다. 관리자가 반영 완료를 마친 READY 바인딩으로 둔다.
        jdbc.update(
            "UPDATE agent_connector_binding SET status = 'READY', restart_required = FALSE,"
                + " restart_required_since = NULL, apply_due_at = NULL WHERE agent_id = ?",
            agent.id());
        demo = binding(DEMO);
        plain = binding(PLAIN);
        // 점검은 READY 바인딩 전체를 읽는다. 다른 검사가 남긴 것이 있으면 읽는 순서와 호출 수가 달라진다.
        assertThat(bindings.findReadyAfter(BindingStatus.READY, 0L, PageRequest.of(0, 100)))
            .extracting(ReadyBinding::bindingId)
            .as("이 검사가 만든 READY 바인딩만 있다")
            .containsExactly(demo.id(), plain.id());
        applier = applier(properties);
        clearInvocations(connector);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM notification WHERE user_id IN (SELECT id FROM app_user WHERE group_id = ?)", GROUP);
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        jdbc.update("DELETE FROM allowed_person WHERE email IN (SELECT email FROM app_user WHERE group_id = ?)", GROUP);
        jdbc.update("DELETE FROM app_user WHERE group_id = ?", GROUP);
    }


    @Test
    @DisplayName("같은 profile 의 READY 바인딩 가운데 설치가 어긋난 하나만 다시 설치하고 자동으로 끝날 재시작 대기는 관리자에게 알리지 않는다")
    void reinstallsOnlyDriftedBindingAndNotifiesActiveAdmins(CapturedOutput output) {
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(DRIFTED);

        assertThat(applier.resyncDrifted()).isEqualTo(1);

        verify(connector, times(1))
            .bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), nullable(String.class));
        verify(connector, never())
            .bindConnector(anyString(), eq(PLAIN), anyString(), anyString(), nullable(String.class));
        ConnectorBinding drifted = reload(demo);
        assertThat(drifted.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(drifted.restartRequired()).as("재시작 대기").isTrue();
        assertThat(reload(plain).status()).isEqualTo(BindingStatus.READY);
        assertThat(drifted.waitingSince()).as("24시간을 세는 대기 시각").isNotNull();
        assertThat(alerts.notifyDue()).isZero();
        assertThat(notificationsOf(admin.id())).isEmpty();
        assertThat(output.getAll()).contains("connector " + DEMO + " drifted: NOT_INSTALLED");
    }


    @Test
    @DisplayName("선언이 바뀐 뒤 바인딩 guard 의 해시가 낡았으면 다시 설치해 새 해시를 쓰고, 해시가 같으면 다시 설치하지 않는다")
    void reinstallsBindingWhoseGuardHashIsStale(CapturedOutput output) {
        when(connector.readCatalog()).thenReturn(List.of(GUARDED_MANIFEST, PLAIN_MANIFEST));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class), any(JsonNode.class)))
            .thenReturn(new InstallResult(true, false));
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(guarded("c".repeat(64)));

        assertThat(applier.resyncDrifted()).isEqualTo(1);

        ArgumentCaptor<JsonNode> sent = ArgumentCaptor.forClass(JsonNode.class);
        verify(connector, times(1)).bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(),
            nullable(String.class), sent.capture());
        assertThat(sent.getValue().path("manifestSha256").stringValue()).isEqualTo(DECLARED_SHA);
        assertThat(output.getAll()).contains("connector " + DEMO + " drifted: GUARD_STALE");

        // 새 해시로 설치된 바인딩은 어긋나지 않는다.
        jdbc.update("UPDATE agent_connector_binding SET status = 'READY', restart_required = FALSE,"
            + " restart_required_since = NULL, apply_due_at = NULL WHERE id = ?", demo.id());
        clearInvocations(connector);
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(guarded(DECLARED_SHA));

        assertThat(applier.resyncDrifted()).isZero();
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class), any(JsonNode.class));
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.READY);
    }


    @Test
    @DisplayName("다시 보낸 설치의 빠진 스킬로 바인딩의 기록을 덮어쓰고 빈 목록이면 비운다")
    void reinstallOverwritesSkippedSkills() {
        jdbc.update("UPDATE agent_connector_binding SET skipped_skills = ? WHERE id = ?",
            "[{\"name\":\"demo-runner\",\"reasons\":[\"terminal_off\"]}]", demo.id());
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(DRIFTED);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(true, false, false, false, false, List.of(
                new HermesConnectorClient.SkippedSkill("demo-runner", List.of("sandbox_unregistered")))));

        applier.resyncDrifted();

        assertThat(reload(demo).skippedSkills())
            .containsExactly(new SkippedSkill(
                "demo-runner", List.of("sandbox_unregistered")));

        // 관리자가 반영 완료를 마친 것처럼 READY 로 되돌려 다음 어긋남을 다시 맞추게 한다.
        jdbc.update("UPDATE agent_connector_binding SET status = 'READY', restart_required = FALSE,"
            + " restart_required_since = NULL, apply_due_at = NULL WHERE id = ?", demo.id());
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(true, false));

        applier.resyncDrifted();

        // 설치 상태는 여전히 어긋남으로 읽혀 반영 확인은 실패한다. 설치 응답은 받았으므로 기록은 그 응답으로 바뀐다.
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.PENDING);
        assertThat(reload(demo).skippedSkills()).as("조건을 채운 다시 설치").isEmpty();
        assertThat(reload(demo).skippedSkillsJson()).isNull();
    }


    @Test
    @DisplayName("설치가 반영된 상태여도 대시보드가 답한 빠진 스킬로 기록을 맞추고 칸이 없으면 지우지 않는다")
    void syncsSkippedSkillsFromInstalledState() {
        ConnectorState taken = new ConnectorState(
            "p", true, true, false, true, HermesConnectorClient.MODE_BIND, null, false,
            List.of(new HermesConnectorClient.SkippedSkill("demo-runner", List.of("name_taken"))));
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(taken);

        applier.resyncDrifted();

        assertThat(reload(demo).skippedSkills()).containsExactly(new SkippedSkill("demo-runner", List.of("name_taken")));
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.READY);
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));

        // 옛 대시보드는 칸을 내지 않는다. 그 응답으로 기록을 지우지 않는다.
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(INSTALLED);
        applier.resyncDrifted();
        assertThat(reload(demo).skippedSkills()).extracting(SkippedSkill::name).containsExactly("demo-runner");

        // 빈 목록은 빠진 스킬이 없다는 답이라 기록을 비운다.
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(new ConnectorState(
            "p", true, true, false, true, HermesConnectorClient.MODE_BIND, null, false, List.of()));
        applier.resyncDrifted();
        assertThat(reload(demo).skippedSkills()).isEmpty();
    }


    @Test
    @DisplayName("상태를 읽는 동안 바인딩이 바뀌었으면 오래된 빠진 스킬 답으로 기록을 덮지 않는다")
    void doesNotOverwriteSkippedSkillsWhenBindingChangedWhileReading() {
        ConnectorState stale = new ConnectorState(
            "p", true, true, false, true, HermesConnectorClient.MODE_BIND, null, false,
            List.of(new HermesConnectorClient.SkippedSkill("demo-runner", List.of("terminal_off"))));
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenAnswer(invocation -> {
            // 점검이 응답을 받은 뒤 수동 확인이 새 사유를 저장하고 바인딩을 다시 READY 로 만든 순서다.
            jdbc.update("UPDATE agent_connector_binding SET skipped_skills = ?,"
                + " updated_at = updated_at + INTERVAL '1' SECOND WHERE id = ?",
                "[{\"name\":\"demo-runner\",\"reasons\":[\"name_taken\"]}]", demo.id());
            return stale;
        });

        applier.resyncDrifted();

        assertThat(reload(demo).skippedSkills()).containsExactly(new SkippedSkill("demo-runner", List.of("name_taken")));
    }


    @Test
    @DisplayName("다시 보낸 설치가 실패하면 빠진 스킬의 옛 기록을 둔다")
    void failedReinstallKeepsSkippedSkills() {
        String recorded = "[{\"name\":\"demo-runner\",\"reasons\":[\"terminal_off\"]}]";
        jdbc.update("UPDATE agent_connector_binding SET skipped_skills = ? WHERE id = ?", recorded, demo.id());
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(DRIFTED);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenThrow(new IllegalStateException("down"));

        applier.resyncDrifted();

        verify(connector, times(1))
            .bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), nullable(String.class));
        assertThat(reload(demo).skippedSkills())
            .extracting(SkippedSkill::name)
            .containsExactly("demo-runner");
    }


    @Test
    @DisplayName("다시 맞춘 바인딩은 READY 가 아니어서 다음 점검이 설치를 다시 보내지 않고 알림도 만들지 않는다")
    void doesNotReinstallAgainOnNextRun() {
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(DRIFTED);
        applier.resyncDrifted();
        clearInvocations(connector);

        assertThat(applier.resyncDrifted()).isZero();

        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.PENDING);
        alerts.notifyDue();
        assertThat(notificationsOf(admin.id())).isEmpty();
    }


    @Test
    @DisplayName("다시 보낸 설치가 바뀐 것이 없다고 답하고 probe 가 실패하면 실패 표시가 남고 관리자에게 다시 확인을 알린다")
    void asksOnlyForConfirmWhenProbeFailsAfterReinstall() {
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(DRIFTED, INSTALLED);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(false, List.of()));

        assertThat(applier.resyncDrifted()).isEqualTo(1);

        ConnectorBinding drifted = reload(demo);
        assertThat(drifted.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(drifted.restartRequired()).isFalse();
        assertThat(drifted.applyFailedAt()).as("자동 반영 실패").isNotNull();
        assertThat(alerts.notifyDue()).isEqualTo(1);
        List<Notification> sent = notificationsOf(admin.id());
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).body()).contains(FAILED_BODY).contains("「다시 확인」");
    }


    @Test
    @DisplayName("다시 보낸 설치가 reload_pending 이면 반영 예정 확인이 맡으므로 알림을 만들지 않는다")
    void doesNotNotifyWhenReinstallIsPendingReload() {
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(DRIFTED);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));

        assertThat(applier.resyncDrifted()).isEqualTo(1);

        ConnectorBinding drifted = reload(demo);
        assertThat(drifted.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(drifted.applyDueAt()).as("반영 예정 시각").isNotNull();
        alerts.notifyDue();
        assertThat(notificationsOf(admin.id())).isEmpty();
    }


    @Test
    @DisplayName("설치 상태를 읽지 못하면 그 바인딩만 건너뛰어 READY 로 남고 설치를 보내지 않는다")
    void skipsBindingWhenInstallStateReadFails(CapturedOutput output) {
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenThrow(new IllegalStateException("down"));

        assertThat(applier.resyncDrifted()).isZero();

        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.READY);
        assertThat(reload(plain).status()).isEqualTo(BindingStatus.READY);
        assertThat(notificationsOf(admin.id())).isEmpty();
        assertThat(output.getAll()).contains("connector " + DEMO + " failed at drift-check: IllegalStateException");
    }


    @Test
    @DisplayName("다시 맞춰 READY 가 된 뒤 또 어긋나기를 세 번 되풀이하면 세 번째는 설치를 보내지 않고 PENDING 으로 두고 알린다")
    void stopsReinstallingOnThirdConsecutiveDrift() {
        // 주기마다 점검의 읽기는 어긋나고, 다시 보낸 뒤의 읽기는 맞는다. 세 번째 주기는 점검의 읽기만 한다.
        when(connector.readConnector(agent.hermesProfile(), DEMO))
            .thenReturn(DRIFTED, INSTALLED, DRIFTED, INSTALLED, DRIFTED);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));

        assertThat(applier.resyncDrifted()).as("첫 번째").isEqualTo(1);
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.READY);
        assertThat(applier.resyncDrifted()).as("두 번째").isEqualTo(1);
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.READY);
        assertThat(notificationsOf(admin.id())).as("READY 로 다시 맞춘 주기").isEmpty();

        assertThat(applier.resyncDrifted()).as("세 번째").isZero();

        verify(connector, times(2))
            .bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), nullable(String.class));
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.PENDING);
        assertThat(alerts.notifyDue()).isEqualTo(1);
        List<Notification> sent = notificationsOf(admin.id());
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).body()).contains(FAILED_BODY);
    }


    @Test
    @DisplayName("상한으로 PENDING 이 된 바인딩이 관리자 다시 확인으로 READY 가 된 뒤 다시 어긋나면 1 부터 세어 설치를 다시 보낸다")
    void countsFromOneAfterLimitPendingBindingBecomesReadyAgain() {
        // 앞 세 주기는 상한 시험과 같다. 네 번째 주기는 READY 로 되돌린 뒤 어긋난 읽기와 다시 보낸 뒤 맞는 읽기다.
        when(connector.readConnector(agent.hermesProfile(), DEMO))
            .thenReturn(DRIFTED, INSTALLED, DRIFTED, INSTALLED, DRIFTED, DRIFTED, INSTALLED);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        assertThat(applier.resyncDrifted()).as("첫 번째").isEqualTo(1);
        assertThat(applier.resyncDrifted()).as("두 번째").isEqualTo(1);
        assertThat(applier.resyncDrifted()).as("상한").isZero();
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.PENDING);
        setStatus(demo, BindingStatus.READY);

        assertThat(applier.resyncDrifted()).as("READY 로 되돌린 뒤 첫 어긋남").isEqualTo(1);

        verify(connector, times(3))
            .bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), nullable(String.class));
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.READY);
    }


    @Test
    @DisplayName("잠금 확인에 실패해 건너뛴 주기는 연속 어긋남에 들지 않아 확인이 통과한 첫 주기에 설치를 다시 보낸다")
    void doesNotCountRunsSkippedByLockCheck() {
        when(connector.readConnector(agent.hermesProfile(), DEMO)).thenReturn(DRIFTED);
        // 에이전트 주인이 연결 사용자와 다르면 잠금 확인이 실패한다.
        jdbc.update("UPDATE agent SET owner_user_id = ? WHERE id = ?", admin.id(), agent.id());

        assertThat(applier.resyncDrifted()).as("첫 번째 건너뜀").isZero();
        assertThat(applier.resyncDrifted()).as("두 번째 건너뜀").isZero();
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.READY);

        jdbc.update("UPDATE agent SET owner_user_id = ? WHERE id = ?", owner.id(), agent.id());

        assertThat(applier.resyncDrifted()).as("확인이 통과한 첫 주기").isEqualTo(1);
        verify(connector, times(1))
            .bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), nullable(String.class));
    }


    @Test
    @DisplayName("잠근 뒤 READY 가 아니게 된 바인딩은 연속 어긋남을 지워 다시 READY 가 되면 처음부터 센다")
    void resetsStreakWhenBindingIsNoLongerReadyAfterLock() {
        // 두 주기는 다시 맞춰 READY 가 된다. 세 번째 주기는 점검이 읽은 뒤 잠그기 전에 다른 경로가 PENDING 으로 바꾼다.
        when(connector.readConnector(agent.hermesProfile(), DEMO))
            .thenReturn(DRIFTED, INSTALLED, DRIFTED, INSTALLED)
            .thenAnswer(invocation -> {
                setStatus(demo, BindingStatus.PENDING);
                return DRIFTED;
            })
            .thenReturn(DRIFTED, INSTALLED);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        assertThat(applier.resyncDrifted()).as("첫 번째").isEqualTo(1);
        assertThat(applier.resyncDrifted()).as("두 번째").isEqualTo(1);
        assertThat(applier.resyncDrifted()).as("READY 가 아니게 된 주기").isZero();
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.PENDING);
        setStatus(demo, BindingStatus.READY);

        assertThat(applier.resyncDrifted()).as("다시 READY 가 된 뒤 첫 어긋남").isEqualTo(1);

        verify(connector, times(3))
            .bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), nullable(String.class));
        assertThat(reload(demo).status()).isEqualTo(BindingStatus.READY);
        assertThat(notificationsOf(admin.id())).isEmpty();
    }


    @Test
    @DisplayName("한 주기에 읽는 수가 1 이면 READY 바인딩을 번호 순으로 하나씩 보고 끝까지 읽은 뒤 처음으로 돌아간다")
    void readsOneBindingPerRunWhenBatchIsOne() {
        ConnectorBindingApplier single = applier(new ConnectorBindingProperties(Duration.ofSeconds(150), 1, Duration.ofMinutes(10), Duration.ofHours(24)));

        // 바인딩 번호는 DEMO 가 앞이다. 준비에서 단언했다.
        for (String expected : List.of(DEMO, PLAIN)) {
            clearInvocations(connector);
            single.resyncDrifted();
            verify(connector, times(1)).readConnector(anyString(), anyString());
            verify(connector).readConnector(agent.hermesProfile(), expected);
        }
        clearInvocations(connector);
        single.resyncDrifted();
        verify(connector, never()).readConnector(anyString(), anyString());
        single.resyncDrifted();
        verify(connector, times(1)).readConnector(anyString(), anyString());
        verify(connector).readConnector(agent.hermesProfile(), DEMO);
    }


    @Test
    @DisplayName("drift-batch 가 1 미만이면 설정을 만들지 못해 기동이 멈춘다")
    void rejectsDriftBatchBelowOne() {
        assertThatThrownBy(() -> new ConnectorBindingProperties(Duration.ofSeconds(150), 0, Duration.ofMinutes(10), Duration.ofHours(24)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("drift-batch");
    }


    private ConnectorBindingApplier applier(ConnectorBindingProperties settings) {
        return new ConnectorBindingApplier(
            service, bindings, agents, connector, transactions, clock, settings, attempts, cycles, restarts, alerts);
    }


    private void setStatus(ConnectorBinding binding, BindingStatus status) {
        jdbc.update("UPDATE agent_connector_binding SET status = ? WHERE id = ?", status.name(), binding.id());
    }


    private ConnectorBinding binding(String connectorId) {
        Long connectionId = connections
            .findByUserIdAndConnectorId(owner.id(), connectorId)
            .orElseThrow()
            .id();
        return bindings.findByAgentIdAndConnectionId(agent.id(), connectionId).orElseThrow();
    }


    private ConnectorBinding reload(ConnectorBinding binding) {
        return bindings.findById(binding.id()).orElseThrow();
    }


    private List<Notification> notificationsOf(Long userId) {
        return notificationRows.findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, 10));
    }


    private Agent agent(CurrentUser user) {
        String code = "drift-" + UUID.randomUUID().toString().substring(0, 13);
        return agents.save(Agent.of(
            code,
            code,
            "profile-" + code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id()));
    }


    private CurrentUser member() {
        AppUser saved = user(UserRole.MEMBER);
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    private AppUser user(UserRole role) {
        String suffix = UUID.randomUUID().toString();
        return users.save(AppUser.of("drift-" + suffix + "@example.com", suffix, GROUP, role));
    }


    /** 설치는 반영됐고 바인딩 guard 가 그 해시로 실린 설치 상태다. 대시보드는 해시가 다르면 지원 확인을 묻지 않고 pending 이다. */
    private ConnectorState guarded(String manifestSha256) {
        JsonNode guard = MAPPER.createObjectNode().put("protocol", "approval-claim-v2").put("state", "pending")
            .put("bindingId", demo.id().toString()).put("connectionId", "1")
            .put("connectionUpdatedAt", "2026-12-03T00:00:00Z").put("manifestSha256", manifestSha256);
        return new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND, guard, false);
    }
}
