package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionExecution;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorFinancialSummaries;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.config.ConnectorPolicyProperties;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import com.bifos.assistant.connector.financial.application.ConnectorFinancialGate;
import com.bifos.assistant.connector.financial.application.FinancialDigest;
import com.bifos.assistant.connector.financial.config.ConnectorFinancialProperties;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.contract.common.PreparedActionDisplay;
import com.bifos.assistant.shared.contract.common.Row;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LogCapture;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import jakarta.persistence.EntityManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 공통 조건 원문을 실제 검증·사용자 암호화·DB 저장 후 읽기에 적용한다. */
@BackendIntegrationTest
@Transactional
class ConnectorConditionalSnapshotTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode VECTOR = vectors();
    private static final JsonNode BASE = VECTOR.get("cases").get(0);
    private static final Instant NOW = Instant.parse("2026-10-11T00:00:00Z");
    private static final Duration CATALOG_TTL = Duration.ofMinutes(1);
    private static final String DECLARATION = "[{\"arg\":\"account_seq\",\"field\":\"account\"}]";
    private static final String KEY_FILE = "core/src/testFixtures/resources/financial/test-digest.key";
    private static final String ROTATED_KEY_FILE = "core/src/testFixtures/resources/financial/test-digest-rotated.key";
    @Autowired
    ConnectorActionExecutionRepository contents;

    @Autowired
    FinancialDigest digest;
    @Autowired
    ConnectorActionRepository actions;
    @Autowired
    ConnectorHandoffRepository handoffs;
    @Autowired
    ConnectorConnectionRepository connections;
    @Autowired
    ConnectorBindingRepository bindings;
    @Autowired
    AgentRepository agents;
    @Autowired
    AgentExecutionRepository runs;
    @Autowired
    AppUserRepository users;
    @Autowired
    DataKeyService cipher;
    @Autowired
    ConnectorActionBodies bodies;
    @Autowired
    EntityManager em;
    @Autowired
    JdbcTemplate jdbc;


    @AfterEach
    void clearCipherCache() {
        cipher.forgetCachedKeys();
    }


    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @Test
    @DisplayName("열린 로그인 카드는 처음 고른 이름을 보관하고 닫으면 지우며 늦은 쓰기는 막는다")
    void remembersFirstLoginSiteDisplayUntilClose() {
        ConnectorAction action = fixture().action();
        action.handOff(ActionHandoff.open(HandoffNeed.LOGIN, "login-tab", NOW));
        actions.saveAndFlush(action);
        String first = "{\"site\":\"example.com\",\"display\":{\"name\":\"공개 이름\"}}";
        String late = "{\"site\":\"example.com\",\"display\":{\"name\":\"늦은 이름\"}}";

        assertThat(actions.rememberLoginSiteDisplay(action.id(), action.userId(), HandoffNeed.LOGIN, NOW, null, first)).isEqualTo(1);
        assertThat(actions.rememberLoginSiteDisplay(action.id(), action.userId(), HandoffNeed.LOGIN, NOW, null, late)).isZero();
        assertThat(actions.findById(action.id()).orElseThrow().loginSiteDisplay()).isEqualTo(first);

        assertThat(actions.closeAndRedeliver(action.id(), NOW.plusSeconds(1), HandoffOutcome.DONE)).isEqualTo(1);
        assertThat(actions.rememberLoginSiteDisplay(action.id(), action.userId(), HandoffNeed.LOGIN, NOW, null, late)).isZero();
        assertThat(actions.findById(action.id()).orElseThrow().loginSiteDisplay()).isNull();
    }


    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @Test
    @DisplayName("시간이 지나 닫힌 로그인 카드도 보관한 공개 이름을 지운다")
    void expiryClearsLoginSiteDisplay() {
        ConnectorAction action = fixture().action();
        action.handOff(ActionHandoff.open(HandoffNeed.LOGIN, "login-tab", NOW));
        actions.saveAndFlush(action);
        jdbc.update("UPDATE connector_action SET status = NULL WHERE id = ?", action.id());
        assertThat(actions.rememberLoginSiteDisplay(action.id(), action.userId(), HandoffNeed.LOGIN, NOW, null, "{\"site\":\"example.com\"}")).isEqualTo(1);

        assertThat(handoffs.expireLogin(action.id(), action.userId(), NOW, NOW.plusSeconds(600), "REOPENABLE")).isEqualTo(1);

        assertThat(actions.findById(action.id()).orElseThrow().loginSiteDisplay()).isNull();
    }


    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @ParameterizedTest(name = "{0}")
    @MethodSource("sharedCases")
    @DisplayName("공통 원문을 검증하고 정상 vector는 실제 암호화 DB에서 다시 읽는다")
    void consumesSharedRawVector(String name, JsonNode sample) {
        Fixture fixture = fixture();
        ConnectorAction action = action(fixture.binding(), value(sample, "modelArgsJson"));
        if (!sample.get("valid").booleanValue()) {
            assertThatThrownBy(() -> validate(sample)).as(name).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> capture(action, fixture.binding(), sample)).as(name).isInstanceOf(IllegalArgumentException.class);
            return;
        }
        ConnectorExecutionSnapshot snapshot = validate(sample);
        assertThat(snapshot.requestKey(1L, "demo-financial", value(sample, "tool"))).isEqualTo(value(sample, "requestKey"));
        assertThat(snapshot.executionArgsSha256()).isEqualTo(value(sample, "executionArgsSha256"));
        assertThat(snapshot.scopeSha256()).isEqualTo(value(sample, "scopeSha256"));
        ConnectorActionExecution row = contents.saveAndFlush(capture(action, fixture.binding(), sample));
        assertThat(row.contentKeyId()).isNotNull();
        em.clear();
        ConnectorExecutionSnapshot opened = ConnectorExecutionSnapshot.open(action, contents.findById(row.actionId()).orElseThrow(), cipher, digest);
        assertThat(opened.executionArgsJson()).isEqualTo(value(sample, "executionArgsJson"));
        assertThat(opened.summaryJson()).isEqualTo(value(sample, "summaryJson"));
        assertThat(opened.scopeJson()).isEqualTo(value(sample, "scopeJson"));
    }


    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @Test
    @DisplayName("조건 의도 키는 잘못된 surrogate를 거절하고 한글과 정상 비 BMP 해시를 보존한다")
    void rejectsMalformedToolEncodingAndPreservesUtf8Hash() {
        ConnectorExecutionSnapshot snapshot = validate(BASE);
        // primitive 호출만 검사한다. 두 tool 모두 manifest의 ASCII 등록 경계에서는 허용되지 않는다.
        assertThat(snapshot.requestKey(1L, "demo-financial", "tool?")).hasSize(64);
        for (String tool : new String[] {"tool\uD800", "tool\uDC00", "tool\uD800?"}) {
            assertThatThrownBy(() -> snapshot.requestKey(1L, "demo-financial", tool)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(snapshot.requestKey(1L, "demo-financial", "도구😀"))
            .isEqualTo("f11e2a2da0cf572ee1f8753747d19ba649c290042017881f6122a15fdb100152");
        assertThat(snapshot.requestKey(1L, "demo-financial", value(BASE, "tool"))).isEqualTo(value(BASE, "requestKey"));
    }


    @Test
    @DisplayName("검증 분기는 manifest 가 도구에 선언한 종류가 정하고 summary 종류와 다르면 거절한다")
    void rejectsSummaryKindOtherThanToolKind() throws Exception {
        assertThat(validate(BASE).kind()).isEqualTo(ConnectorExecutionSnapshot.CONDITIONAL);
        assertThat(validate(BASE, ConnectorExecutionSnapshot.CONDITIONAL).summaryJson()).isEqualTo(value(BASE, "summaryJson"));
        assertThatThrownBy(() -> validate(BASE, ConnectorExecutionSnapshot.ORDER)).isInstanceOf(IllegalArgumentException.class);
        JsonNode general = JSON.readTree(Files.readString(Path.of("../test/fixtures/financial-approval-v1.json")))
            .get("cases").get(0);
        assertThat(validate(general, ConnectorExecutionSnapshot.ORDER).kind()).isEqualTo(ConnectorExecutionSnapshot.ORDER);
        assertThatThrownBy(() -> validate(general, ConnectorExecutionSnapshot.CONDITIONAL))
            .isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("만료일을 뺀 만들기는 정규화 끝의 기본값 기록이 실행 원문과 같을 때만 받는다")
    void acceptsDefaultExpireDateOnlyWithTrailingRecord() {
        ObjectNode model = (ObjectNode)JSON.readTree(value(BASE, "modelArgsJson"));
        model.remove("expireDate");
        ObjectNode summary = (ObjectNode)JSON.readTree(value(BASE, "summaryJson"));
        ObjectNode recorded = JSON.createObjectNode().put("field", "expireDate").putNull("before").put("after", "2026-10-12");
        summary.withArray("normalization").add(recorded);
        assertThat(validateWith(model, BASE, summary).kind()).isEqualTo(ConnectorExecutionSnapshot.CONDITIONAL);
        // 기록이 없거나 날짜가 다르면 거절한다. 만료일을 말한 입력에 기본값 기록이 붙어도 거절한다.
        ObjectNode missing = (ObjectNode)JSON.readTree(value(BASE, "summaryJson"));
        assertThatThrownBy(() -> validateWith(model, BASE, missing)).isInstanceOf(IllegalArgumentException.class);
        ObjectNode other = summary.deepCopy();
        ((ObjectNode)other.withArray("normalization").get(0)).put("after", "2026-10-13");
        assertThatThrownBy(() -> validateWith(model, BASE, other)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> validateWith((ObjectNode)JSON.readTree(value(BASE, "modelArgsJson")), BASE, summary))
            .isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("만들기의 고액 동의 참은 실행 원문에도 참이고 카드의 동의 경고가 있어야 한다")
    void acceptsCreateConsentOnlyWithExecutionTrueAndWarning() {
        ObjectNode model = (ObjectNode)JSON.readTree(value(BASE, "modelArgsJson"));
        model.put("confirmHighValueOrder", true);
        ObjectNode args = (ObjectNode)JSON.readTree(value(BASE, "executionArgsJson"));
        args.put("confirmHighValueOrder", true);
        ObjectNode summary = (ObjectNode)JSON.readTree(value(BASE, "summaryJson"));
        ObjectNode warned = summary.deepCopy();
        ((ObjectNode)warned.get("display")).withArray("notices").add(JSON.createObjectNode().put("tone", "warning")
            .put("text", "1억원 이상 주문 동의를 함께 보내요").put("consent", "confirmHighValueOrder"));
        ConnectorExecutionSnapshot snapshot = validateWith(model, args, warned);
        assertThatCode(() -> snapshot.validateConsents(List.of("confirmHighValueOrder"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> validateWith(model, args, summary).validateConsents(List.of("confirmHighValueOrder")))
            .isInstanceOf(IllegalArgumentException.class);
        // 모델의 참이 실행 원문에 없거나, 모델 없이 실행 원문에만 참이 있으면 거절한다.
        assertThatThrownBy(() -> validateWith(model, BASE, warned)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> validateWith((ObjectNode)JSON.readTree(value(BASE, "modelArgsJson")), args, warned))
            .isInstanceOf(IllegalArgumentException.class);
    }


    private static ConnectorExecutionSnapshot validateWith(JsonNode model, JsonNode sampleOrArgs, JsonNode summary) {
        String args = sampleOrArgs.has("executionArgsJson") ? value(sampleOrArgs, "executionArgsJson") : sampleOrArgs.toString();
        return ConnectorExecutionSnapshot.validate(model.toString(), args, summary.toString(), value(BASE, "scopeJson"),
            value(BASE, "operation"), ConnectorExecutionSnapshot.CONDITIONAL);
    }


    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @Test
    @DisplayName("저장한 표시 블록은 실행 범위 값과 manifest 의 칸 이름으로 열린다")
    void opensPreparedDisplayWithScope() {
        Fixture fixture = fixture();
        ConnectorAction action = fixture.action();
        contents.saveAndFlush(capture(action, fixture.binding(), BASE));
        em.clear();

        var connector = mock(HermesConnectorClient.class);
        when(connector.readCatalog()).thenReturn(List.of(manifest(action)));
        var display = displays(connector, action).get(action.publicId());
        assertThat(display.available()).isTrue();
        assertThat(display.title()).isEqualTo("조건주문 만들기");
        assertThat(display.scope()).containsExactly(new Row("승인 계좌", "1234"));
        assertThat(display.rows()).contains(new Row("조건 1 감시가 (USD)", "100"));
    }


    @Test
    @DisplayName("카탈로그를 한 번 읽은 뒤 읽기가 실패해도 표시 블록의 범위 이름과 줄이 보인다")
    void keepsPreparedDisplayWhileCatalogIsDown() {
        Fixture fixture = fixture();
        ConnectorAction action = fixture.action();
        contents.saveAndFlush(capture(action, fixture.binding(), BASE));
        em.clear();
        var connector = mock(HermesConnectorClient.class);
        when(connector.readCatalog()).thenReturn(List.of(manifest(action))).thenThrow(new IllegalStateException("down"));
        var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(NOW);
        var catalog = catalog(connector, clock);
        assertThat(catalog.find(action.connectorId())).isPresent();
        when(clock.instant()).thenReturn(NOW.plus(CATALOG_TTL));

        try (LogCapture logs = LogCapture.of(ConnectorFinancialSummaries.class)) {
            var display = displays(catalog, action).get(action.publicId());

            assertThat(display.available()).isTrue();
            assertThat(display.scope()).containsExactly(new Row("승인 계좌", "1234"));
            assertThat(display.rows()).contains(new Row("조건 1 감시가 (USD)", "100"));
            assertThat(logs.messages(Level.WARN)).isEmpty();
        }
        assertThatThrownBy(() -> catalog.find(action.connectorId())).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("카탈로그를 한 번도 읽지 못했으면 표시 블록을 볼 수 없고 승인 줄마다 경고를 남기지 않는다")
    void hidesPreparedDisplayWithoutRowWarningWhenNamesAreUnknown() {
        Fixture fixture = fixture();
        ConnectorAction first = fixture.action();
        ConnectorAction second = action(fixture.binding(), value(BASE, "modelArgsJson"));
        contents.saveAndFlush(capture(first, fixture.binding(), BASE));
        contents.saveAndFlush(capture(second, fixture.binding(), BASE));
        em.clear();
        var connector = mock(HermesConnectorClient.class);
        when(connector.readCatalog()).thenThrow(new IllegalStateException("down"));

        try (LogCapture logs = LogCapture.of(ConnectorFinancialSummaries.class)) {
            var displays = displays(connector, first, second);

            assertThat(displays).hasSize(2);
            assertThat(displays.values()).noneMatch(PreparedActionDisplay::available);
            assertThat(logs.messages(Level.WARN)).isEmpty();
        }
    }


    @Test
    @DisplayName("저장 내용이 바뀐 줄은 이름을 알든 모르든 표시 블록을 볼 수 없고 경고 하나를 남긴다")
    void warnsOnceForTamperedPreparedDisplay() {
        Fixture fixture = fixture();
        ConnectorAction action = fixture.action();
        ConnectorActionExecution row = contents.saveAndFlush(capture(action, fixture.binding(), BASE));
        jdbc.update("UPDATE connector_action_execution SET summary_json = execution_args_json WHERE action_id = ?", row.actionId());
        em.clear();
        var known = mock(HermesConnectorClient.class);
        when(known.readCatalog()).thenReturn(List.of(manifest(action)));
        var down = mock(HermesConnectorClient.class);
        when(down.readCatalog()).thenThrow(new IllegalStateException("down"));

        for (var connector : List.of(known, down)) {
            try (LogCapture logs = LogCapture.of(ConnectorFinancialSummaries.class)) {
                assertThat(displays(connector, action).get(action.publicId()).available()).isFalse();
                assertThat(logs.messages(Level.WARN)).singleElement().asString()
                    .contains("금융 승인 표시 블록을 열지 못했다", action.publicId().toString());
            }
        }
    }


    private Map<UUID, PreparedActionDisplay> displays(HermesConnectorClient connector, ConnectorAction... rows) {
        return displays(catalog(connector, Clock.systemUTC()), rows);
    }


    private Map<UUID, PreparedActionDisplay> displays(ConnectorCatalogCache catalog, ConnectorAction... rows) {
        var user = new CurrentUser(rows[0].userId(), "owner@example.com", "주인", 1L, UserRole.MEMBER);
        return new ConnectorFinancialSummaries(actions, contents, cipher, digest, catalog)
            .displays(user, Stream.of(rows).map(ConnectorAction::publicId).toList());
    }


    private static ConnectorCatalogCache catalog(HermesConnectorClient connector, Clock clock) {
        return new ConnectorCatalogCache(connector, LiveProperties.fixed(ConnectorPolicyProperties.class,
            new ConnectorPolicyProperties(CATALOG_TTL, Duration.ofSeconds(5), Duration.ofHours(24), "-")), clock);
    }


    private static ConnectorManifest manifest(ConnectorAction action) {
        var field = new ConnectorField("account", "TEST_ACCOUNT", "승인 계좌", "", false, true, null, null);
        return new ConnectorManifest(action.connectorId(), "합성 금융", "", List.of(field), "list_scopes", "demo", 2,
            List.of(new ConnectorTool("list_scopes", "READ", "none", null, null)), List.of(), null, false, false, null,
            JSON.readTree("{\"scope_fields\":" + DECLARATION + "}"));
    }


    @Test
    @DisplayName("표시 블록의 원문 참조와 글자·항목·바이트 경계를 검사한다")
    void validatesPreparedDisplay() {
        String valid = value(BASE, "summaryJson");
        assertThat(validate(BASE).summaryJson()).isEqualTo(valid);
        var row = Map.of("label", "가".repeat(30), "value", "나".repeat(100));
        List<Map<String, Object>> invalid = List.of(
            Map.of("title", "가".repeat(41), "rows", List.of(), "notices", List.of()),
            Map.of("title", "제목\u202e", "rows", List.of(), "notices", List.of()),
            Map.of("title", "제목\n", "rows", List.of(), "notices", List.of()),
            Map.of("title", "제목", "rows", List.of(Map.of("label", "감시가", "value", "99", "ref", "first.triggerPrice")),
                "notices", List.of()),
            Map.of("title", "제목", "rows", Collections.nCopies(17, Map.of("label", "가격", "value", "1")),
                "notices", List.of()),
            Map.of("title", "제목", "rows", Collections.nCopies(16, row), "notices", List.of()),
            Map.of("title", "제목", "rows", List.of(),
                "notices", Collections.nCopies(5, Map.of("tone", "info", "text", "안내"))));
        for (var display : invalid) {
            var summary = (ObjectNode)JSON.readTree(valid);
            summary.set("display", JSON.valueToTree(display));
            assertThatThrownBy(() -> ConnectorExecutionSnapshot.validate(value(BASE, "modelArgsJson"),
                value(BASE, "executionArgsJson"), JSON.writeValueAsString(summary), value(BASE, "scopeJson"), "CREATE"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }


    @Test
    @DisplayName("Spring 원문 경계의 공통 기대는 수용 47개와 거절 132개다")
    void verifiesActualRawConsumerCounts() {
        int accepted = 0;
        int rejected = 0;
        for (JsonNode sample : VECTOR.get("cases")) {
            if (sample.get("valid").booleanValue()) {
                validate(sample);
                accepted++;
            } else {
                assertThatThrownBy(() -> validate(sample)).as(value(sample, "name")).isInstanceOf(IllegalArgumentException.class);
                rejected++;
            }
        }
        assertThat(accepted).isEqualTo(47);
        assertThat(rejected).isEqualTo(132);
    }


    @Test
    @DisplayName("기동 닫기 검사는 keyed hash 이전 protocol 의 열린 줄만 보고 지금 protocol 줄과 끝난 줄은 보지 않는다")
    void legacyProtocolCheckSeesOnlyOpenV1Rows() {
        var open = Set.of(ActionStatus.PENDING, ActionStatus.EXECUTING, ActionStatus.UNKNOWN);
        String prefix = digest.currentPrefix();
        Fixture fixture = fixture();
        ConnectorActionExecution row = contents.saveAndFlush(capture(fixture.action(), fixture.binding(), BASE));
        assertThat(row.protocol()).isEqualTo("approval-claim-v2");
        assertThat(row.requestKey()).startsWith(prefix);
        // 첫 실제 호출이 남긴 지금 protocol 의 줄은 열려 있어도 관문을 닫지 않는다.
        assertThat(contents.existsOpenOutside("approval-claim-v2", prefix, open)).isFalse();
        jdbc.update("UPDATE connector_action_execution SET protocol = 'approval-claim-v1' WHERE action_id = ?", row.actionId());
        assertThat(contents.existsOpenOutside("approval-claim-v2", prefix, open)).isTrue();
        jdbc.update("UPDATE connector_action SET status = 'SUCCEEDED' WHERE id = ?", row.actionId());
        assertThat(contents.existsOpenOutside("approval-claim-v2", prefix, open)).isFalse();
    }


    @Test
    @DisplayName("key 를 바꿔 재기동하면 이전 key 로 저장한 열린 줄이 관문을 닫고, 그 줄이 끝나면 다시 열린다")
    void rotatedDigestKeyClosesGateWhileOldRowsAreOpen() {
        Fixture fixture = fixture();
        ConnectorActionExecution row = contents.saveAndFlush(capture(fixture.action(), fixture.binding(), BASE));
        jdbc.update("UPDATE connector_action SET status = 'UNKNOWN' WHERE id = ?", row.actionId());
        assertThatCode(gate(KEY_FILE)::requireOpen).doesNotThrowAnyException();
        // 새 key 의 request_key 는 이전 UNKNOWN 과 달라 같은 의도 차단이 놓친다. 그래서 관문을 닫는다.
        assertThatThrownBy(gate(ROTATED_KEY_FILE)::requireOpen).isInstanceOf(ApiException.class);
        jdbc.update("UPDATE connector_action SET status = 'FAILED' WHERE id = ?", row.actionId());
        assertThatCode(gate(ROTATED_KEY_FILE)::requireOpen).doesNotThrowAnyException();
    }


    private ConnectorFinancialGate gate(String keyFile) {
        var live = LiveProperties.fixed(ConnectorFinancialProperties.class, new ConnectorFinancialProperties(
            List.of("7:owner@example.test"), keyFile));
        var digest = new FinancialDigest(live);
        return new ConnectorFinancialGate(live, contents, digest, users);
    }


    @Test
    @DisplayName("AAD의 열·사용자·action과 key 식별자를 바꾸면 DB 읽기가 실패한다")
    void rejectsStoredCipherContextTampering() {
        Fixture fixture = fixture();
        ConnectorActionExecution row = contents.saveAndFlush(capture(fixture.action(), fixture.binding(), BASE));
        String sealed = row.executionArgsJson().text();
        for (String aad : new String[] {
            "connector_action_execution:" + fixture.action().id() + ":column:summary_json:user:" + fixture.action().userId(),
            "connector_action_execution:" + UUID.randomUUID() + ":column:execution_args_json:user:" + fixture.action().userId(),
            "connector_action_execution:" + fixture.action().id() + ":column:execution_args_json:user:" + (fixture.action().userId() + 1)}) {
            assertThat(cipher.open(row.contentKeyId(), fixture.action().userId(), aad, sealed)).isEmpty();
        }
        assertThat(cipher.open(row.contentKeyId() + 99999, fixture.action().userId(), "wrong", sealed)).isEmpty();
        jdbc.update("UPDATE connector_action_execution SET summary_json = execution_args_json WHERE action_id = ?", row.actionId());
        em.clear();
        assertThatThrownBy(() -> ConnectorExecutionSnapshot.open(fixture.action(), contents.findById(row.actionId()).orElseThrow(), cipher, digest))
            .isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("정상 암호문이어도 표시 내용이 달라지면 저장 후 읽기에서 거절한다")
    void rejectsStoredSemanticTampering() {
        Fixture fixture = fixture();
        ConnectorActionExecution row = contents.saveAndFlush(capture(fixture.action(), fixture.binding(), BASE));
        String changed = value(BASE, "summaryJson").replace("\"quantity\":\"1\"", "\"quantity\":\"200\"");
        String aad = "connector_action_execution:" + fixture.action().id() + ":column:summary_json:user:" + fixture.action().userId();
        String sealed = cipher.seal(fixture.action().userId(), aad, changed).orElseThrow().content();
        jdbc.update("UPDATE connector_action_execution SET summary_json = ? WHERE action_id = ?", sealed, row.actionId());
        em.clear();
        assertThatThrownBy(() -> ConnectorExecutionSnapshot.open(fixture.action(), contents.findById(row.actionId()).orElseThrow(), cipher, digest))
            .isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("일반 주문에서 허용하는 account scope를 조건 DB 읽기에서는 거절한다")
    void rejectsStoredConditionalAccountScope() {
        Fixture fixture = fixture();
        ConnectorActionExecution row = contents.saveAndFlush(capture(fixture.action(), fixture.binding(), BASE));
        String args = value(BASE, "executionArgsJson").replace("account_seq", "account");
        String scope = value(BASE, "scopeJson").replace("account_seq", "account");
        String prefix = "connector_action_execution:" + fixture.action().id() + ":column:";
        String suffix = ":user:" + fixture.action().userId();
        String sealedArgs = cipher.seal(fixture.action().userId(), prefix + "execution_args_json" + suffix, args).orElseThrow().content();
        String sealedScope = cipher.seal(fixture.action().userId(), prefix + "scope_json" + suffix, scope).orElseThrow().content();
        jdbc.update("UPDATE connector_action_execution SET execution_args_json = ?, scope_json = ?, execution_args_sha256 = ?, scope_sha256 = ? WHERE action_id = ?",
            sealedArgs, sealedScope, digest.of("execution_args_json", args), digest.of("scope_json", scope), row.actionId());
        em.clear();
        assertThatThrownBy(() -> ConnectorExecutionSnapshot.open(fixture.action(), contents.findById(row.actionId()).orElseThrow(), cipher, digest))
            .isInstanceOf(IllegalArgumentException.class);
    }


    private ConnectorActionExecution capture(ConnectorAction action, ConnectorBinding binding, JsonNode sample) {
        return ConnectorExecutionSnapshot.capture(action, binding, value(sample, "operation"), DECLARATION,
            value(sample, "executionArgsJson"), value(sample, "summaryJson"), value(sample, "scopeJson"), cipher, NOW, digest);
    }


    private Fixture fixture() {
        AppUser user = users.saveAndFlush(AppUser.of(UUID.randomUUID() + "@example.com", "주인", 1L, UserRole.MEMBER));
        Agent agent = agents.saveAndFlush(Agent.of(
            "execution-" + UUID.randomUUID(),
            "검사용 에이전트",
            "execution-test-" + UUID.randomUUID(),
            "http://localhost",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id()));
        ConnectorConnection connection = ConnectorConnection.pending(user.id(), "demo-financial", NOW);
        connection.connected(new ConnectionFields(Map.of("account", "1234"), Map.of("secret", "fake")), NOW);
        connection.ready(NOW);
        connection = connections.saveAndFlush(connection);
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "demo", NOW.plusSeconds(1));
        binding.ready(NOW.plusSeconds(1));
        binding = bindings.saveAndFlush(binding);
        return new Fixture(action(binding, value(BASE, "modelArgsJson")), binding);
    }


    private ConnectorAction action(ConnectorBinding binding, String raw) {
        AgentExecution run = runs.saveAndFlush(AgentExecution.builder()
            .userId(binding.connection().userId())
            .agentId(binding.agent().id())
            .profileName(binding.agent().hermesProfile())
            .hermesSessionId("fos-" + UUID.randomUUID())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(NOW)
            .build());
        ConnectorAction action = ConnectorAction.decided(
            binding.connection(),
            binding.agent().id(),
            run,
            "mcp__demo__place_order",
            "place_order",
            new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.FINANCIAL, ToolApproval.ALWAYS),
            false,
            Sha256.hex(UUID.randomUUID().toString()),
            digest.of("args_json", raw),
            NOW);
        action.awaitApproval(NOW.plusSeconds(300));
        actions.saveAndFlush(action);
        bodies.sealArgs(action, raw);
        return actions.saveAndFlush(action);
    }


    private static ConnectorExecutionSnapshot validate(JsonNode sample) {
        return ConnectorExecutionSnapshot.validate(
            value(sample, "modelArgsJson"),
            value(sample, "executionArgsJson"),
            value(sample, "summaryJson"),
            value(sample, "scopeJson"),
            value(sample, "operation"));
    }


    private static ConnectorExecutionSnapshot validate(JsonNode sample, String kind) {
        return ConnectorExecutionSnapshot.validate(
            value(sample, "modelArgsJson"),
            value(sample, "executionArgsJson"),
            value(sample, "summaryJson"),
            value(sample, "scopeJson"),
            value(sample, "operation"),
            kind);
    }


    private static Stream<Arguments> sharedCases() {
        return VECTOR.get("cases").valueStream().map(sample -> Arguments.of(value(sample, "name"), sample));
    }


    private static JsonNode vectors() {
        try {
            return JSON.readTree(Files.readString(Path.of("../test/resources/conditional-snapshot-v1.json")));
        } catch (Exception e) {
            throw new IllegalStateException("공통 조건 vector를 읽지 못했다", e);
        }
    }


    private static String value(JsonNode node, String name) {
        return node.get(name).stringValue();
    }


    private record Fixture(ConnectorAction action, ConnectorBinding binding) {
    }
}

/** 원문·암호화 DB 소비 가운데 저장 컬럼에 기대는 검사만 MySQL 스키마에서 확인한다. */
@MysqlIntegrationTest
class ConnectorConditionalSnapshotMysqlTest extends ConnectorConditionalSnapshotTest {
}
