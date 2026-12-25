package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.ConnectionUsed;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorCallSucceeded;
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
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 비서가 연결을 성공해 쓴 시각을 그 연결에만 적고 주인에게만 보이는지 실제 DB 로 본다(이슈 903 의 「마지막 사용」). */
@BackendIntegrationTest
class ConnectionLastUsedTest {
    private static final String DEMO = "demo-notes";
    private static final String TOOL = "mcp__demo__list_notes";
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
    TestClock clock;

    private Connected mine;
    private Connected others;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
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
        events.publishEvent(new ConnectorCallSucceeded(mine.agent().hermesProfile(), DEMO));
        assertThat(lastUsed(mine)).isEqualTo(NOW);
        assertThat(lastUsed(others)).isNull();

        clock.advance(Duration.ofHours(1));
        events.publishEvent(new ConnectionUsed(others.connectionId()));
        assertThat(lastUsed(others)).isEqualTo(NOW.plus(Duration.ofHours(1)));
        assertThat(lastUsed(mine)).isEqualTo(NOW);
    }


    @Test
    @DisplayName("사용 시각을 적어도 연결의 개정은 바뀌지 않는다")
    void useKeepsConnectionRevision() {
        Instant before = connections.findById(mine.connectionId()).orElseThrow().updatedAt();

        events.publishEvent(new ConnectionUsed(mine.connectionId()));

        assertThat(lastUsed(mine)).isEqualTo(NOW);
        assertThat(connections.findById(mine.connectionId()).orElseThrow().updatedAt()).isEqualTo(before);
    }


    @Test
    @DisplayName("해제하면 마지막 사용 시각을 비우고, 해제한 뒤 늦게 온 기록은 다시 적지 않는다")
    void disconnectClearsLastUse() {
        events.publishEvent(new ConnectionUsed(mine.connectionId()));
        assertThat(lastUsed(mine)).isEqualTo(NOW);

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            ConnectorConnection connection = connections.findById(mine.connectionId()).orElseThrow();
            connection.disconnected(clock.instant());
            connections.save(connection);
            connections.clearSecrets(connection.id());
        });
        assertThat(lastUsed(mine)).isNull();

        clock.advance(Duration.ofHours(1));
        events.publishEvent(new ConnectionUsed(mine.connectionId()));
        assertThat(lastUsed(mine)).isNull();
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


    private static ToolTraceRecord handedOff(String callId) {
        return new ToolTraceRecord("root", "root", callId, TOOL, 5L, false, null, null, NOW, null, null, true);
    }


    private record Connected(CurrentUser user, Agent agent, Long connectionId) {
    }
}
