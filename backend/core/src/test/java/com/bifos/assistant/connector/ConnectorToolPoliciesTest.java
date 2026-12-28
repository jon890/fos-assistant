package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.connection.domain.type.ConnectionActionSummary;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorFieldOptions;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.domain.ConnectorTransport;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ConnectorToolPoliciesTest {
    private static final ConnectorTool VERIFY = new ConnectorTool("check", "READ", "none", null, null);
    private static final ConnectorTool OPTIONS = new ConnectorTool("list_scopes", "READ", "none", null, null);
    private static final ConnectorScheduledWrite SCHEDULED_WRITE = new ConnectorScheduledWrite("subjects", "note_ids", "restore_notes");


    @Test
    @DisplayName("계정 안에서 되돌릴 수 있는 WRITE 도구는 명시적인 none 을 받을 수 있다")
    void acceptsWriteToolDeclaredWithoutApproval() {
        assertThat(ConnectorToolPolicies.valid(
            manifest(2, VERIFY, OPTIONS, new ConnectorTool("write_note", "WRITE", "none", null, null))))
                .isTrue();
    }


    @Test
    @DisplayName("원격 플러그인은 확인 도구를 선언하지 않아도 받고 로컬 플러그인은 받지 않는다")
    void onlyRemotePluginsMayOmitTheVerifyTool() {
        assertThat(ConnectorToolPolicies.valid(withoutVerify(ConnectorTransport.REMOTE))).isTrue();
        assertThat(ConnectorToolPolicies.valid(withoutVerify(ConnectorTransport.LOCAL))).isFalse();
        assertThat(ConnectorToolPolicies.valid(withoutVerify(null))).isFalse();
    }


    private static ConnectorManifest withoutVerify(ConnectorTransport transport) {
        return new ConnectorManifest("demo", "검사용", "", List.of(), null, "demo", 2, List.of(OPTIONS), List.of(), null, false, false,
            null, null, null, null, null, null, null, null, List.of(), List.of(), null, null, false, transport);
    }


    @Test
    @DisplayName("계정 밖으로 보내는 WRITE 도구는 승인 none 을 선언할 수 없다")
    void rejectsOutboundWriteWithoutApproval() {
        ConnectorTool outbound = new ConnectorTool("send_note", "WRITE", "none", null, null,
            List.of(), null, Map.of(), true, null);
        assertThat(ConnectorToolPolicies.valid(manifest(2, VERIFY, OPTIONS, outbound))).isFalse();
    }


    @Test
    @DisplayName("위험도마다 하한의 승인 방식은 받고 그보다 느슨한 것은 받지 않는다")
    void acceptsFloorApprovalAndRejectsLooserForEachRisk() {
        for (ToolRisk risk : ToolRisk.values()) {
            for (ToolApproval approval : ToolApproval.values()) {
                String word = approval.name().toLowerCase();
                boolean valid = ConnectorToolPolicies.valid(
                    manifest(2, VERIFY, OPTIONS, new ConnectorTool("tool", risk.name(), word, null, null)));

                assertThat(valid).as("%s 에 %s", risk, word).isEqualTo(!approval.looserThan(risk.floor()));
            }
        }
        assertThat(ToolRisk.READ.floor()).isEqualTo(ToolApproval.NONE);
        assertThat(ToolRisk.SENSITIVE.floor()).isEqualTo(ToolApproval.REQUIRED);
        assertThat(ToolRisk.WRITE.floor()).isEqualTo(ToolApproval.NONE);
        assertThat(ToolRisk.DESTRUCTIVE.floor()).isEqualTo(ToolApproval.ALWAYS);
        assertThat(ToolRisk.FINANCIAL.floor()).isEqualTo(ToolApproval.ALWAYS);
    }


    @Test
    @DisplayName("DESTRUCTIVE 에 always 를 선언한 manifest 는 받는다")
    void acceptsDestructiveToolDeclaredWithAlways() {
        assertThat(ConnectorToolPolicies.valid(manifest(
            2, VERIFY, OPTIONS, new ConnectorTool("purge_notes", "DESTRUCTIVE", "always", null, null))))
                .isTrue();
    }


    @Test
    @DisplayName("도구를 선언하는 판에서 확인 도구나 선택지 도구가 tools 에 없으면 받지 않는다")
    void rejectsDeclaringManifestMissingVerifyOrOptionsTool() {
        assertThat(ConnectorToolPolicies.valid(manifest(2, OPTIONS))).isFalse();
        assertThat(ConnectorToolPolicies.valid(manifest(2, VERIFY))).isFalse();
        assertThat(ConnectorToolPolicies.valid(manifest(2))).isFalse();
    }


    @Test
    @DisplayName("확인 도구와 선택지 도구는 READ 와 none 으로 선언해야 받는다")
    void rejectsVerifyOrOptionsToolNotDeclaredAsReadWithoutApproval() {
        assertThat(ConnectorToolPolicies.valid(
            manifest(2, new ConnectorTool("check", "READ", "required", null, null), OPTIONS)))
                .isFalse();
        assertThat(ConnectorToolPolicies.valid(
            manifest(2, VERIFY, new ConnectorTool("list_scopes", "SENSITIVE", "required", null, null))))
                .isFalse();
    }


    @Test
    @DisplayName("모르는 위험도나 승인 방식, 비어 있는 선언은 받지 않는다")
    void rejectsUnknownRiskOrApproval() {
        assertThat(ConnectorToolPolicies.valid(
            manifest(2, VERIFY, OPTIONS, new ConnectorTool("tool", "HARMLESS", "none", null, null))))
                .isFalse();
        assertThat(ConnectorToolPolicies.valid(
            manifest(2, VERIFY, OPTIONS, new ConnectorTool("tool", "read", "none", null, null))))
                .isFalse();
        assertThat(ConnectorToolPolicies.valid(
            manifest(2, VERIFY, OPTIONS, new ConnectorTool("tool", "WRITE", "sometimes", null, null))))
                .isFalse();
        assertThat(ConnectorToolPolicies.valid(
            manifest(2, VERIFY, OPTIONS, new ConnectorTool("tool", null, null, null, null))))
                .isFalse();
    }


    @Test
    @DisplayName("도구를 선언하지 않는 판은 tools 가 비어도 받고, 1 과 2 가 아닌 판은 받지 않는다")
    void acceptsLegacySchemaWithoutToolsAndRejectsUnknownSchema() {
        assertThat(ConnectorToolPolicies.valid(manifest(1))).isTrue();
        assertThat(ConnectorToolPolicies.valid(manifest(1, VERIFY, OPTIONS))).isTrue();
        assertThat(ConnectorToolPolicies.valid(manifest(0))).isFalse();
        assertThat(ConnectorToolPolicies.valid(manifest(3, VERIFY, OPTIONS))).isFalse();
    }


    @Test
    @DisplayName("find 는 이름이 같은 선언을 주고 null 이름과 선언하지 않은 이름에는 빈 값을 준다")
    void findsDeclaredPolicyByNameAndReturnsEmptyForNullOrUnknown() {
        ConnectorManifest manifest = manifest(2, VERIFY, OPTIONS, new ConnectorTool("write_note", "WRITE", "always", "메모 쓰기", null));

        assertThat(ConnectorToolPolicies.find(manifest, "write_note"))
            .contains(new ToolPolicy(ToolRisk.WRITE, ToolApproval.ALWAYS, "메모 쓰기", false));
        assertThat(ConnectorToolPolicies.find(manifest, null)).isEmpty();
        assertThat(ConnectorToolPolicies.find(manifest, "hidden_tool")).isEmpty();
    }


    @Test
    @DisplayName("required 도구는 grant 가 없거나 참이면 상시 허락을 줄 수 있고 거짓이면 줄 수 없다")
    void readsGrantOfRequiredTool() {
        ConnectorManifest manifest = manifest(
            2,
            VERIFY,
            OPTIONS,
            new ConnectorTool("absent", "WRITE", "required", null, null),
            new ConnectorTool("open", "WRITE", "required", null, Boolean.TRUE),
            new ConnectorTool("closed", "WRITE", "required", null, Boolean.FALSE));

        assertThat(ConnectorToolPolicies.valid(manifest)).isTrue();
        assertThat(ConnectorToolPolicies.find(manifest, "absent"))
            .contains(new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, true));
        assertThat(ConnectorToolPolicies.find(manifest, "open"))
            .contains(new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, true));
        assertThat(ConnectorToolPolicies.find(manifest, "closed"))
            .contains(new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, false));
    }


    @Test
    @DisplayName("대화 허락은 conversation_grant 를 참으로 선언한 required 도구에만 열고, 선언이 없거나 밖으로 나가면 닫는다")
    void readsConversationGrantOnlyFromTheDeclaration() {
        ConnectorManifest manifest = manifest(
            2,
            VERIFY,
            OPTIONS,
            tool("declared", Boolean.FALSE, Boolean.FALSE, Boolean.TRUE),
            tool("inside_undeclared", Boolean.FALSE, Boolean.FALSE, null),
            tool("inside_open_undeclared", null, Boolean.FALSE, null),
            tool("declared_false", Boolean.FALSE, Boolean.FALSE, Boolean.FALSE),
            tool("outbound", Boolean.FALSE, Boolean.TRUE, Boolean.TRUE),
            tool("old_catalog", null, null, null),
            new ConnectorTool(
                "always", "WRITE", "always", null, null, List.of(), null, Map.of(), Boolean.FALSE, Boolean.TRUE));

        assertThat(ConnectorToolPolicies.find(manifest, "declared").orElseThrow().conversationGrantable()).isTrue();
        assertThat(ConnectorToolPolicies.find(manifest, "inside_undeclared").orElseThrow().conversationGrantable())
            .as("grant:false, outbound:false 이지만 선언하지 않은 도구")
            .isFalse();
        assertThat(ConnectorToolPolicies.find(manifest, "inside_open_undeclared").orElseThrow().conversationGrantable())
            .as("상시 허락은 열렸지만 선언하지 않은 도구")
            .isFalse();
        assertThat(ConnectorToolPolicies.find(manifest, "declared_false").orElseThrow().conversationGrantable()).isFalse();
        assertThat(ConnectorToolPolicies.find(manifest, "outbound").orElseThrow().conversationGrantable()).isFalse();
        assertThat(ConnectorToolPolicies.find(manifest, "old_catalog").orElseThrow().conversationGrantable()).isFalse();
        assertThat(ConnectorToolPolicies.find(manifest, "always").orElseThrow().conversationGrantable()).isFalse();
        assertThat(ConnectorToolPolicies.find(manifest, VERIFY.name()).orElseThrow().conversationGrantable()).isFalse();
    }


    @Test
    @DisplayName("none 이나 always 인 도구는 grant 가 참이어도 상시 허락을 줄 수 없다")
    void toolWithoutRequiredApprovalIsNeverGrantable() {
        ConnectorManifest manifest = manifest(
            2,
            VERIFY,
            OPTIONS,
            new ConnectorTool("read_note", "READ", "none", null, Boolean.TRUE),
            new ConnectorTool("send_note", "WRITE", "always", null, Boolean.TRUE));

        assertThat(ConnectorToolPolicies.find(manifest, "read_note"))
            .contains(new ToolPolicy(ToolRisk.READ, ToolApproval.NONE, null, false));
        assertThat(ConnectorToolPolicies.find(manifest, "send_note"))
            .contains(new ToolPolicy(ToolRisk.WRITE, ToolApproval.ALWAYS, null, false));
    }


    @Test
    @DisplayName("앞 카드 닫기는 pending 을 선언한 required 도구에만 열고, 선언이 없거나 always 도구면 닫는다")
    void replacesPendingOnlyForDeclaredRequiredTools() {
        ConnectorManifest manifest = manifest(
            2,
            VERIFY,
            OPTIONS,
            replacing("save_goal", "required", true),
            replacing("write_note", "required", false),
            replacing("send_note", "always", true));

        assertThat(ConnectorToolPolicies.find(manifest, "save_goal")).hasValueSatisfying(
            policy -> assertThat(policy.replacesPending()).isTrue());
        assertThat(ConnectorToolPolicies.find(manifest, "write_note")).hasValueSatisfying(
            policy -> assertThat(policy.replacesPending()).isFalse());
        assertThat(ConnectorToolPolicies.find(manifest, "send_note")).hasValueSatisfying(
            policy -> assertThat(policy.replacesPending()).isFalse());
    }


    @Test
    @DisplayName("비밀 인자는 승인 방식과 상관없이 정책에 담고, 읽을 수 없는 선언이 있는 manifest 는 받지 않는다")
    void keepsSecretArgumentsAndRejectsUnreadableOnes() {
        assertThat(ConnectorToolPolicies.policy(secret(List.of("approvalNumber")))).hasValueSatisfying(
            policy -> assertThat(policy.secretArguments()).containsExactly("approvalNumber"));
        assertThat(ConnectorToolPolicies.policy(secret(null))).isEmpty();
        assertThat(ConnectorToolPolicies.valid(manifest(2, VERIFY, OPTIONS, secret(null)))).isFalse();
    }


    @Test
    @DisplayName("수식을 받지 않는 인자는 정책에 담고, 읽을 수 없는 선언이 있는 manifest 는 받지 않는다")
    void keepsFormulaFreeAndRejectsUnreadableOnes() {
        assertThat(ConnectorToolPolicies.policy(formulaFree("values"))).hasValueSatisfying(
            policy -> assertThat(policy.formulaFree()).isEqualTo("values"));
        assertThat(ConnectorToolPolicies.policy(formulaFree(null))).hasValueSatisfying(policy -> assertThat(policy.formulaFree()).isNull());
        assertThat(ConnectorToolPolicies.policy(formulaFree(""))).isEmpty();
        assertThat(ConnectorToolPolicies.valid(manifest(2, VERIFY, OPTIONS, formulaFree("")))).isFalse();
    }


    @Test
    @DisplayName("표시 없는 도구를 읽기로 여는 선언은 READ 도구에만 남는다")
    void keepsUnmarkedReadOnlyForReadTools() {
        for (String risk : List.of("READ", "WRITE")) {
            ConnectorTool tool = new ConnectorTool("lookup", risk, "none", null, null, List.of(), null, Map.of(), null, false, null, false,
                false, false, false, List.of(), null, null, null, true);
            assertThat(ConnectorToolPolicies.policy(tool)).hasValueSatisfying(
                policy -> assertThat(policy.unmarkedRead()).as(risk).isEqualTo("READ".equals(risk)));
        }
    }


    private static ConnectorTool formulaFree(String argument) {
        return new ConnectorTool("append_rows", "WRITE", "none", null, null, List.of(), null, Map.of(), null, false, null, false, false,
            false, false, List.of(), null, argument);
    }


    private static ConnectorTool secret(List<String> names) {
        return new ConnectorTool("submit_rows", "WRITE", "none", null, null, List.of(), null, Map.of(), null, false, null, false, false,
            false, false, names);
    }


    @Test
    @DisplayName("예약 작업에 여는 선언은 밖으로 나가지 않는다고 적은 WRITE 도구에만 남고, 승인 방식은 보지 않는다")
    void keepsScheduledWriteOnlyForReversibleWrites() {
        for (String approval : List.of("none", "required", "always")) {
            assertThat(ConnectorToolPolicies.policy(scheduled("WRITE", approval, false, false))).hasValueSatisfying(
                policy -> assertThat(policy.scheduledWrite()).as(approval).isEqualTo(SCHEDULED_WRITE));
        }
        assertThat(ConnectorToolPolicies.policy(new ConnectorTool("write_note", "WRITE", "required", null, null))).hasValueSatisfying(
            policy -> assertThat(policy.scheduledWrite()).as("선언 없음").isNull());
    }


    @Test
    @DisplayName("결제와 주문, 영구 삭제, 다른 사람에게 보내기, 읽기, 사람이 연 대화 전용 도구는 선언해도 예약 작업에 열리지 않는다")
    void dropsScheduledWriteOfClosedTools() {
        List<ConnectorTool> closed = List.of(
            scheduled("FINANCIAL", "always", false, false),
            scheduled("PURCHASE", "always", false, false),
            scheduled("DESTRUCTIVE", "always", false, false),
            scheduled("SENSITIVE", "required", false, false),
            scheduled("READ", "none", false, false),
            scheduled("WRITE", "required", true, false),
            scheduled("WRITE", "required", null, false),
            scheduled("WRITE", "required", false, true));

        for (ConnectorTool tool : closed) {
            assertThat(ConnectorToolPolicies.policy(tool)).as("%s", tool).hasValueSatisfying(
                policy -> assertThat(policy.scheduledWrite()).as("%s", tool).isNull());
        }
    }


    private static ConnectorTool scheduled(String risk, String approval, Boolean outbound, boolean attendedOnly) {
        return new ConnectorTool("trash_notes", risk, approval, null, null, List.of(), null, Map.of(), null, outbound, null, attendedOnly,
            false, false, false, List.of(), SCHEDULED_WRITE);
    }


    @Test
    @DisplayName("식별자 인자는 required 도구에서만 정책에 담고 none 이나 always 도구의 선언은 버린다")
    void keepsIdentifiersOnlyForRequiredTools() {
        List<String> ids = List.of("filter_id");
        ConnectorManifest manifest = manifest(
            2,
            VERIFY,
            OPTIONS,
            new ConnectorTool("delete_filter", "WRITE", "required", null, Boolean.FALSE, ids),
            new ConnectorTool("read_filter", "READ", "none", null, null, ids),
            new ConnectorTool("purge_filters", "WRITE", "always", null, null, ids));

        assertThat(ConnectorToolPolicies.find(manifest, "delete_filter"))
            .contains(new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, false, Set.of("filter_id")));
        assertThat(ConnectorToolPolicies.find(manifest, "read_filter"))
            .contains(new ToolPolicy(ToolRisk.READ, ToolApproval.NONE, null, false));
        assertThat(ConnectorToolPolicies.find(manifest, "purge_filters"))
            .contains(new ToolPolicy(ToolRisk.WRITE, ToolApproval.ALWAYS, null, false));
    }


    @Test
    @DisplayName("승인 방식은 none, required, always 순서로 엄격해지고 모르는 글은 null 로 읽는다")
    void ordersApprovalsAndReadsWords() {
        assertThat(ToolApproval.NONE.looserThan(ToolApproval.REQUIRED)).isTrue();
        assertThat(ToolApproval.REQUIRED.looserThan(ToolApproval.ALWAYS)).isTrue();
        assertThat(ToolApproval.REQUIRED.looserThan(ToolApproval.REQUIRED)).isFalse();
        assertThat(ToolApproval.ALWAYS.looserThan(ToolApproval.NONE)).isFalse();
        assertThat(ToolApproval.fromWord("none")).isEqualTo(ToolApproval.NONE);
        assertThat(ToolApproval.fromWord("required")).isEqualTo(ToolApproval.REQUIRED);
        assertThat(ToolApproval.fromWord("always")).isEqualTo(ToolApproval.ALWAYS);
        assertThat(ToolApproval.fromWord("NONE")).isNull();
        assertThat(ToolApproval.fromWord(null)).isNull();
        assertThat(ToolRisk.READ.defaultApproval()).isEqualTo(ToolApproval.NONE);
        assertThat(ToolRisk.SENSITIVE.defaultApproval()).isEqualTo(ToolApproval.REQUIRED);
        assertThat(ToolRisk.WRITE.defaultApproval()).isEqualTo(ToolApproval.REQUIRED);
        assertThat(ToolRisk.DESTRUCTIVE.defaultApproval()).isEqualTo(ToolApproval.ALWAYS);
        assertThat(ToolRisk.FINANCIAL.defaultApproval()).isEqualTo(ToolApproval.ALWAYS);
    }


    @Test
    @DisplayName("실행 방식은 도구 위험도의 조합으로 정하고, 보호 선언이 열지 않은 돈 도구는 세지 않는다")
    void summarizesActionsByRiskMix() {
        ConnectorTool write = new ConnectorTool("write_note", "WRITE", "none", null, null);
        ConnectorTool purge = new ConnectorTool("purge_notes", "DESTRUCTIVE", "always", null, null);
        ConnectorTool secret = new ConnectorTool("read_secret", "SENSITIVE", "required", null, null);
        ConnectorTool order = new ConnectorTool("place_order", "FINANCIAL", "always", null, null);

        assertThat(summary(2, null, null, VERIFY, secret)).isEqualTo(ConnectionActionSummary.READ_ONLY);
        assertThat(summary(2, null, null, VERIFY, write)).isEqualTo(ConnectionActionSummary.DIRECT);
        assertThat(summary(2, null, null, VERIFY, purge)).isEqualTo(ConnectionActionSummary.DIRECT);
        assertThat(summary(2, null, "place_order", VERIFY, order)).isEqualTo(ConnectionActionSummary.APPROVED_ONLY);
        assertThat(summary(2, null, "place_order", VERIFY, order, write)).isEqualTo(ConnectionActionSummary.MIXED);
        assertThat(summary(2, null, null, VERIFY, order)).as("열지 않은 돈 도구").isEqualTo(ConnectionActionSummary.READ_ONLY);
        assertThat(summary(2, null, null, VERIFY, order, write)).isEqualTo(ConnectionActionSummary.DIRECT);
    }


    @Test
    @DisplayName("도구를 모두 선언하지 않은 플러그인은 보기만 한다고 하지 않는다")
    void neverCallsPartlyDeclaredConnectorReadOnly() {
        assertThat(summary(2, ConnectorManifest.DEFAULT_TOOL_POLICY_ASK, null, VERIFY)).isEqualTo(ConnectionActionSummary.DIRECT);
        assertThat(summary(3, null, null)).isEqualTo(ConnectionActionSummary.UNDECLARED);
        assertThat(summary(2, null, null, VERIFY, new ConnectorTool("mystery", "UNKNOWN", "none", null, null)))
            .as("정책을 읽지 못한 도구").isEqualTo(ConnectionActionSummary.DIRECT);
    }


    /** {@code guarded} 는 보호 선언이 승인 카드로 여는 도구다. 없으면 선언이 없다. */
    private static ConnectionActionSummary summary(int schema, String defaultPolicy, String guarded, ConnectorTool... tools) {
        JsonNode guard = guarded == null ? null
            : JsonMapper.builder().build().readTree("{\"prepare_tool\":\"prepare\",\"operations\":{\"" + guarded + "\":\"order\"}}");
        return ConnectorToolPolicies.actionSummary(new ConnectorManifest(
            "demo-notes", "검사용 메모", "", List.of(), "check", "demo", schema, List.of(tools), List.of(), ConnectorAppearance.NONE,
            false, false, null, guard, null, null, null, defaultPolicy, null, null, List.of(), List.of(), null, null, false));
    }


    /** 확인 도구가 {@code check} 이고 선택지 도구가 {@code list_scopes} 인 커넥터다. */
    private static ConnectorTool tool(String name, Boolean grant, Boolean outbound, Boolean conversationGrant) {
        return new ConnectorTool(
            name, "WRITE", "required", null, grant, List.of(), null, Map.of(), outbound, conversationGrant);
    }


    private static ConnectorTool replacing(String name, String approval, boolean replacesPending) {
        return new ConnectorTool(name, "WRITE", approval, null, Boolean.FALSE, List.of(), null, Map.of(), null, Boolean.FALSE, null,
            false, false, replacesPending);
    }


    private static ConnectorManifest manifest(int schema, ConnectorTool... tools) {
        return new ConnectorManifest(
            "demo-notes",
            "검사용 메모",
            "",
            List.of(
                new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null),
                new ConnectorField(
                    "scope",
                    "DEMO_SCOPE",
                    "범위",
                    "",
                    false,
                    false,
                    null,
                    new ConnectorFieldOptions("list_scopes", "scopes", "id", "name", true))),
            "check",
            "demo",
            schema,
            List.of(tools));
    }
}
