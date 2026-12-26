package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.ConnectionUsed;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOperationFailure;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets.OAuthGrant;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.hermes.application.dto.ConnectorCallSucceeded;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.orchestration.trace.application.RunTraceIntake;
import com.bifos.assistant.orchestration.trace.application.dto.ToolTraceRecord;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

/** 비서가 연결을 성공해 쓴 시각을 그 연결에만 적고 주인에게만 보이는지 실제 DB 로 본다(이슈 903 의 「마지막 사용」). */
@BackendIntegrationTest
class ConnectionLastUsedTest {
    private static final String DEMO = "demo-notes";
    private static final String TOOL = "mcp__demo__list_notes";
    private static final Map<String, String> ACCOUNT_A = Map.of("token", "demo_aa_0123456789");
    /** 앞 네 글자가 A 와 같아 비밀 앞부분만으로는 구분되지 않는다. */
    private static final Map<String, String> ACCOUNT_B = Map.of("token", "demo_bb_0123456789");
    private static final ConnectorManifest MANIFEST = new ConnectorManifest(DEMO, "검사용 메모", "",
        List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)), "list_notes", "demo", 1, List.of());
    private static final Instant NOW = Instant.parse("2026-12-24T03:00:00Z");

    @Autowired
    RunTraceIntake traces;
    @Autowired
    ConnectorConnectionService service;
    @Autowired
    ConnectorConnectionRepository connections;
    @Autowired
    ConnectorBindingRepository bindings;
    @Autowired
    AppUserRepository users;
    @Autowired
    AgentRepository agents;
    @Autowired
    ApplicationEventPublisher events;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    ConnectorSecretStore secrets;
    @Autowired
    HermesConnectorClient hermes;
    @Autowired
    TestClock clock;

    private Connected mine;
    private Connected others;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        when(hermes.readCatalog()).thenReturn(List.of(MANIFEST));
        when(hermes.call(anyString(), anyString(), anyMap())).thenReturn(CallResult.success(JsonNodeFactory.instance.objectNode()));
        when(hermes.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(JsonNodeFactory.instance.objectNode()));
        when(hermes.bindConnector(anyString(), anyString(), anyString(), anyString())).thenReturn(new InstallResult(false, false));
        when(hermes.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of("list_notes")));
        when(hermes.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(hermes.unbindConnector(anyString(), anyString(), anyString())).thenReturn(new InstallResult(false, false));
        mine = connected("mine");
        others = connected("others");
    }


    @AfterEach
    void tearDown() {
        for (Connected each : List.of(mine, others)) {
            bindings.deleteAll(bindings.findByConnectionId(each.connectionId()));
            connections.deleteById(each.connectionId());
            agents.delete(each.agent());
            users.deleteById(each.user().id());
        }
    }


    @Test
    @DisplayName("비서의 도구 호출이 성공하면 그 연결에 마지막 사용 시각이 남고, 같은 플러그인을 연결한 다른 사용자에게는 보이지 않는다")
    void successfulCallIsVisibleOnlyToOwner() {
        assertThat(lastUsed(mine)).as("쓴 적이 없는 연결").isNull();

        traces.receive(mine.agent().hermesProfile(), List.of(trace("call_1", TOOL, false)));

        assertThat(lastUsed(mine)).isEqualTo(NOW);
        assertThat(lastUsed(others)).isNull();
    }


    @Test
    @DisplayName("실패한 호출과 플러그인이 아닌 도구, 다른 서버의 도구는 사용으로 세지 않는다")
    void failedOrUnrelatedCallsAreNotUse() {
        traces.receive(mine.agent().hermesProfile(), List.of(
            trace("call_1", TOOL, true),
            trace("call_2", "terminal", false),
            trace("call_3", "mcp__other__list_notes", false),
            trace("call_4", "mcp__demo2__list_notes", false)));

        assertThat(lastUsed(mine)).isNull();
    }


    @Test
    @DisplayName("오류는 아니지만 연결이나 로그인에서 멈춘 호출은 사용으로 세지 않고, 그 뒤 정상으로 끝난 호출은 센다")
    void handedOffCallIsNotUse() {
        String profile = mine.agent().hermesProfile();
        traces.receive(profile, List.of(handedOff("call_1"), handedOff("")));
        assertThat(lastUsed(mine)).isNull();

        traces.receive(profile, List.of(trace("call_2", TOOL, false)));
        assertThat(lastUsed(mine)).isEqualTo(NOW);
    }


    @Test
    @DisplayName("호출 번호가 없는 코드 실행 안의 성공한 호출도 사용으로 센다")
    void callInsideCodeExecutionIsUse() {
        traces.receive(mine.agent().hermesProfile(), List.of(trace("", TOOL, false)));

        assertThat(lastUsed(mine)).isEqualTo(NOW);
    }


    @Test
    @DisplayName("1분 안에 이어진 호출은 다시 쓰지 않고, 1분이 지난 호출은 새 시각으로 바꾼다")
    void writesAtMostOncePerMinute() {
        String profile = mine.agent().hermesProfile();
        traces.receive(profile, List.of(trace("call_1", TOOL, false)));

        clock.advance(Duration.ofSeconds(59));
        traces.receive(profile, List.of(trace("call_2", TOOL, false), trace("call_3", TOOL, false)));
        assertThat(lastUsed(mine)).isEqualTo(NOW);

        clock.advance(Duration.ofSeconds(1));
        traces.receive(profile, List.of(trace("call_4", TOOL, false)));
        assertThat(lastUsed(mine)).isEqualTo(NOW.plusSeconds(60));
    }


    @Test
    @DisplayName("승인한 실행과 브리핑처럼 Control Plane 이 부른 도구의 성공도 그 연결에만 남는다")
    void controlPlaneCallsAreUse() {
        events.publishEvent(new ConnectorCallSucceeded(mine.agent().hermesProfile(), DEMO, revision(mine)));
        assertThat(lastUsed(mine)).isEqualTo(NOW);
        assertThat(lastUsed(others)).isNull();

        clock.advance(Duration.ofHours(1));
        events.publishEvent(new ConnectionUsed(others.connectionId(), revision(others)));
        assertThat(lastUsed(others)).isEqualTo(NOW.plus(Duration.ofHours(1)));
        assertThat(lastUsed(mine)).isEqualTo(NOW);
    }


    @Test
    @DisplayName("사용 시각을 적어도 연결의 개정은 바뀌지 않는다")
    void useKeepsConnectionRevision() {
        Instant before = connections.findById(mine.connectionId()).orElseThrow().updatedAt();

        events.publishEvent(new ConnectionUsed(mine.connectionId(), revision(mine)));

        assertThat(lastUsed(mine)).isEqualTo(NOW);
        assertThat(connections.findById(mine.connectionId()).orElseThrow().updatedAt()).isEqualTo(before);
    }


    @Test
    @DisplayName("해제하면 마지막 사용 시각을 비우고, 해제한 뒤 늦게 온 기록은 다시 적지 않는다")
    void disconnectClearsLastUse() {
        events.publishEvent(new ConnectionUsed(mine.connectionId(), revision(mine)));
        assertThat(lastUsed(mine)).isEqualTo(NOW);

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            ConnectorConnection connection = connections.findById(mine.connectionId()).orElseThrow();
            connection.disconnected(clock.instant());
            connections.save(connection);
            connections.clearSecrets(connection.id());
        });
        assertThat(lastUsed(mine)).isNull();

        clock.advance(Duration.ofHours(1));
        events.publishEvent(new ConnectionUsed(mine.connectionId(), revision(mine)));
        assertThat(lastUsed(mine)).isNull();
    }


    @Test
    @DisplayName("쓰던 연결을 다른 계정의 값으로 바로 바꾸면 새 계정이 처음 성공할 때까지 마지막 사용 시각이 보이지 않는다")
    void replacedAccountStartsWithoutLastUse() {
        register(ACCOUNT_A);
        clock.advance(Duration.ofMinutes(5));
        receive(clock.instant());
        assertThat(lastUsed(mine)).isEqualTo(clock.instant());

        clock.advance(Duration.ofSeconds(10));
        register(ACCOUNT_B);
        assertThat(lastUsed(mine)).as("B 가 쓰기 전").isNull();

        // 앞 계정의 사용에서 1분이 지나지 않았어도 새 계정의 첫 사용은 적는다.
        clock.advance(Duration.ofSeconds(10));
        receive(clock.instant());
        assertThat(lastUsed(mine)).as("B 의 첫 성공").isEqualTo(clock.instant());
        assertThat(lastUsed(others)).isNull();
    }


    @ParameterizedTest(name = "해제를 거침: {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("앞 계정으로 시작한 호출의 성공이 계정을 바꾼 뒤에 와도 새 계정의 시각은 바뀌지 않고 새 계정의 성공만 남는다")
    void lateResultOfPreviousAccountIsIgnored(boolean disconnectFirst) {
        register(ACCOUNT_A);
        clock.advance(Duration.ofMinutes(5));
        Instant startedByA = clock.instant();
        Instant revisionOfA = revision(mine);
        if (disconnectFirst) {
            service.disconnect(mine.user(), DEMO);
        }
        clock.advance(Duration.ofMinutes(5));
        register(ACCOUNT_B);
        bindAgain();
        clock.advance(Duration.ofMinutes(5));

        lateSuccesses(startedByA, revisionOfA);
        assertThat(lastUsed(mine)).as("A 의 늦은 성공만 옴").isNull();

        Instant usedByB = clock.instant();
        receive(usedByB);
        assertThat(lastUsed(mine)).isEqualTo(usedByB);

        clock.advance(Duration.ofMinutes(5));
        lateSuccesses(startedByA, revisionOfA);
        assertThat(lastUsed(mine)).as("B 가 쓴 뒤에 A 의 늦은 성공이 옴").isEqualTo(usedByB);

        events.publishEvent(new ConnectorCallSucceeded(mine.agent().hermesProfile(), DEMO, revision(mine)));
        assertThat(lastUsed(mine)).as("B 의 직접 호출").isEqualTo(clock.instant());
        clock.advance(Duration.ofMinutes(5));
        events.publishEvent(new ConnectionUsed(mine.connectionId(), revision(mine)));
        assertThat(lastUsed(mine)).as("B 의 브리핑").isEqualTo(clock.instant());
        assertThat(lastUsed(others)).isNull();
    }


    @Test
    @DisplayName("새 계정의 값을 저장한 뒤 실패해 준비 중으로 남아도 새 계정으로 보고 앞 계정의 시각과 늦은 성공을 남기지 않는다")
    void failureAfterSavingNewValuesStillStartsNewAccount() {
        register(ACCOUNT_A);
        clock.advance(Duration.ofMinutes(5));
        Instant startedByA = clock.instant();
        Instant revisionOfA = revision(mine);
        receive(startedByA);
        assertThat(lastUsed(mine)).isEqualTo(startedByA);

        clock.advance(Duration.ofMinutes(5));
        assertThatThrownBy(() -> service.store(mine.user(), MANIFEST, connection -> {
            secrets.seal(connection, ACCOUNT_B);
            throw new IllegalStateException("after seal");
        }, new ConnectionFields(Map.of(), Map.of("token", "demo")), null, false)).isInstanceOf(ConnectorOperationFailure.class);

        ConnectorConnection saved = connections.findById(mine.connectionId()).orElseThrow();
        assertThat(saved.status()).isEqualTo(ConnectionStatus.PENDING);
        assertThat(secrets.open(saved)).contains(ACCOUNT_B);
        assertThat(saved.accountSince()).isEqualTo(saved.updatedAt());
        assertThat(lastUsed(mine)).isNull();

        clock.advance(Duration.ofMinutes(5));
        lateSuccesses(startedByA, revisionOfA);
        assertThat(lastUsed(mine)).isNull();
    }


    @Test
    @DisplayName("걸린 시간을 모르는 기록은 앞 계정이 시작했을 수 있는 동안 적지 않고, 그 뒤에는 적는다")
    void callOfUnknownDurationWaitsUntilItMustBeNewAccount() {
        register(ACCOUNT_A);
        clock.advance(Duration.ofMinutes(5));
        register(ACCOUNT_B);
        clock.advance(Duration.ofMinutes(59));
        traces.receive(mine.agent().hermesProfile(), List.of(unmeasured(clock.instant())));
        assertThat(lastUsed(mine)).isNull();

        clock.advance(Duration.ofMinutes(1));
        traces.receive(mine.agent().hermesProfile(), List.of(unmeasured(clock.instant())));
        assertThat(lastUsed(mine)).isEqualTo(clock.instant());
    }


    @Test
    @DisplayName("실패나 로그인 대기, 연결 확인은 새 계정에서도 사용으로 세지 않는다")
    void failuresAndChecksOfNewAccountAreNotUse() {
        register(ACCOUNT_A);
        clock.advance(Duration.ofMinutes(5));
        register(ACCOUNT_B);
        clock.advance(Duration.ofMinutes(5));

        traces.receive(mine.agent().hermesProfile(), List.of(
            new ToolTraceRecord("root", "root", "call_1", TOOL, 5L, true, "tool_error", null, clock.instant()),
            new ToolTraceRecord("root", "root", "call_2", TOOL, 5L, false, null, null, clock.instant(), null, null, true)));
        service.check(mine.user(), DEMO);

        assertThat(lastUsed(mine)).isNull();
    }


    @Test
    @DisplayName("같은 계정의 토큰만 새로 받거나 같은 값으로 다시 저장하면 마지막 사용 시각이 남고, 진행 중이던 호출의 성공도 적는다")
    void sameAccountKeepsLastUse() {
        register(ACCOUNT_A);
        clock.advance(Duration.ofMinutes(5));
        Instant used = clock.instant();
        receive(used);
        Instant revisionBefore = revision(mine);

        // 단추 연결의 토큰 갱신은 암호문만 바꿔 쓴다.
        new TransactionTemplate(transactions).executeWithoutResult(status -> secrets.seal(
            connections.findById(mine.connectionId()).orElseThrow(), ACCOUNT_A, new OAuthGrant("demo", "rotated-refresh", List.of())));
        assertThat(lastUsed(mine)).as("토큰 갱신").isEqualTo(used);
        assertThat(revision(mine)).as("토큰 갱신은 개정을 바꾸지 않는다").isEqualTo(revisionBefore);

        new TransactionTemplate(transactions).executeWithoutResult(
            status -> secrets.seal(connections.findById(mine.connectionId()).orElseThrow(), ACCOUNT_A));
        clock.advance(Duration.ofMinutes(5));
        register(ACCOUNT_A);
        assertThat(lastUsed(mine)).as("같은 값으로 다시 저장").isEqualTo(used);

        clock.advance(Duration.ofMinutes(5));
        lateSuccesses(used, revisionBefore);
        assertThat(lastUsed(mine)).isEqualTo(clock.instant());
    }


    @Test
    @DisplayName("단추로 다시 로그인하면 같은 계정인지 알 수 없어 새 계정으로 보고 마지막 사용 시각을 비운다")
    void newOAuthLoginStartsWithoutLastUse() {
        register(ACCOUNT_A);
        clock.advance(Duration.ofMinutes(5));
        receive(clock.instant());

        clock.advance(Duration.ofMinutes(5));
        service.store(mine.user(), MANIFEST,
            connection -> secrets.seal(connection, ACCOUNT_A, new OAuthGrant("demo", "new-login-refresh", List.of())),
            new ConnectionFields(Map.of(), Map.of("token", "demo")), null, false);

        assertThat(lastUsed(mine)).isNull();
    }


    /** 두 경로로 온 늦은 성공이다. Hermes 의 도구 기록, 승인한 실행 같은 직접 호출, 브리핑과 원고 저장이 쓰는 연결 번호의 순서다. */
    private void lateSuccesses(Instant startedAt, Instant revision) {
        receive(startedAt);
        events.publishEvent(new ConnectorCallSucceeded(mine.agent().hermesProfile(), DEMO, revision));
        events.publishEvent(new ConnectionUsed(mine.connectionId(), revision));
    }


    private void receive(Instant startedAt) {
        traces.receive(mine.agent().hermesProfile(),
            List.of(new ToolTraceRecord("root", "root", "", TOOL, 5L, false, null, null, startedAt)));
    }


    private void register(Map<String, String> account) {
        service.register(mine.user(), DEMO, account);
    }


    /** 해제가 뗀 바인딩을 같은 에이전트에 다시 붙인다. */
    private void bindAgain() {
        if (bindings.findByConnectionId(mine.connectionId()).isEmpty()) {
            bindings.save(ConnectorBinding.pending(mine.agent(), connections.findById(mine.connectionId()).orElseThrow(), "demo", clock.instant()));
        }
    }


    private Instant revision(Connected connected) {
        return connections.findById(connected.connectionId()).orElseThrow().updatedAt();
    }


    private Instant lastUsed(Connected connected) {
        return service.read(connected.user(), DEMO).lastUsedAt();
    }


    private Connected connected(String name) {
        String unique = name + "-" + UUID.randomUUID();
        AppUser user = users.save(AppUser.of(unique + "@example.com", name, 1L, UserRole.MEMBER));
        Agent agent = agents.save(Agent.of(unique, "비서", unique, "http://localhost", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, user.id()));
        Instant connectedAt = NOW.minus(Duration.ofDays(1));
        ConnectorConnection connection = ConnectorConnection.pending(user.id(), DEMO, connectedAt);
        connection.ready(connectedAt);
        connection = connections.save(connection);
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "demo", connectedAt);
        binding.ready(connectedAt);
        bindings.save(binding);
        return new Connected(new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()), agent, connection.id());
    }


    private static ToolTraceRecord trace(String callId, String tool, boolean failed) {
        return new ToolTraceRecord("root", "root", callId, tool, 5L, failed, failed ? "tool_error" : null, null, NOW);
    }


    private static ToolTraceRecord unmeasured(Instant endedAt) {
        return new ToolTraceRecord("root", "root", "", TOOL, null, false, null, null, endedAt);
    }


    private static ToolTraceRecord handedOff(String callId) {
        return new ToolTraceRecord("root", "root", callId, TOOL, 5L, false, null, null, NOW, null, null, true);
    }


    private record Connected(CurrentUser user, Agent agent, Long connectionId) {
    }
}
