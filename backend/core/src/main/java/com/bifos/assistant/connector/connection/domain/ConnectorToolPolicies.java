package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.connector.connection.domain.type.ConnectionActionSummary;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * manifest 의 도구 정책을 읽고 하한을 검사한다(ADR-049).
 *
 * <p>대시보드가 같은 검사를 먼저 한다. 여기서 한 번 더 보는 것은 대시보드 plugin 이 옛 판이거나 고쳐졌어도 느슨한
 * 정책으로 판정하지 않기 위해서다. 규칙은 {@code docs/features/connectors/connector-policy/flow.md} 의 「도구 정책」 이 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectorToolPolicies {
    /** 도구마다 정책을 선언하는 manifest 판이다. 그 앞의 판은 도구를 선언하지 않는다. */
    private static final int DECLARING_SCHEMA = 2;

    private static final int LEGACY_SCHEMA = 1;

    /** {@code assistant.json} 이 없는 표준 플러그인의 schema 값이다. 도구를 선언하지 않고 확인 도구가 없다. */
    public static final int STANDARD_SCHEMA = 3;


    /** 도구마다 정책을 선언하는 manifest 인가. 거짓이면 카탈로그의 도구는 대시보드가 부르는 것만 담고 있다. */
    public static boolean declaresTools(ConnectorManifest manifest) {
        return manifest.schema() == DECLARING_SCHEMA;
    }


    /**
     * 선언하지 않은 도구를 {@code schema: 3} 처럼 다루는가. 표준 플러그인이거나, 도구를 선언하는 {@code schema: 2} 가
     * {@code default_tool_policy: ask} 로 선언했을 때 참이다. 칸이 없는 카탈로그는 거짓이라 선언하지 않은 도구를 거절한다.
     */
    public static boolean undeclaredAsk(ConnectorManifest manifest) {
        return manifest.schema() == STANDARD_SCHEMA || partialAsk(manifest);
    }


    /** 일부 도구만 선언하고({@code schema: 2}) 나머지를 호출마다 묻도록({@code default_tool_policy: ask}) 선언한 manifest 인가. */
    public static boolean partialAsk(ConnectorManifest manifest) {
        return manifest.schema() == DECLARING_SCHEMA
            && ConnectorManifest.DEFAULT_TOOL_POLICY_ASK.equals(manifest.defaultToolPolicy());
    }


    /**
     * 판정({@code ToolPolicyDecision.decide})에 넘기는 schema 다. 선언하지 않은 도구를 호출마다 묻는 manifest 는 표준 플러그인과
     * 같은 {@link #STANDARD_SCHEMA} 로 넘겨 같은 규칙을 쓴다. 선언한 도구는 schema 와 상관없이 선언으로 판정한다.
     */
    public static int decisionSchema(ConnectorManifest manifest) {
        return undeclaredAsk(manifest) ? STANDARD_SCHEMA : manifest.schema();
    }


    /** 이 manifest 의 도구 정책으로 판정해도 되는가. 거짓이면 그 커넥터를 없는 것으로 다룬다. */
    public static boolean valid(ConnectorManifest manifest) {
        if (manifest.schema() == STANDARD_SCHEMA) {
            // 선언이 없는 schema 다. 도구 선언이나 확인 도구, 선택지 도구가 실려 오면 대시보드가 다른 schema 로 읽은 것이다.
            return manifest.tools().isEmpty()
                && manifest.verifyTool() == null
                && manifest.fields().stream().allMatch(field -> field.options() == null);
        }
        if (manifest.schema() != LEGACY_SCHEMA && manifest.schema() != DECLARING_SCHEMA) {
            return false;
        }
        for (ConnectorTool tool : manifest.tools()) {
            if (policy(tool).isEmpty()) {
                return false;
            }
        }
        if (manifest.schema() != DECLARING_SCHEMA) {
            return true;
        }
        // 원격 플러그인은 확인 도구를 선언하지 않을 수 있다. 연결은 받은 도구 목록으로 확인한다.
        boolean listVerified = manifest.verifyTool() == null && manifest.remote();
        if (manifest.tools().isEmpty() || !listVerified && !readWithoutApproval(manifest, manifest.verifyTool())) {
            return false;
        }
        for (ConnectorField field : manifest.fields()) {
            if (field.options() != null
                && !readWithoutApproval(manifest, field.options().tool())) {
                return false;
            }
        }
        return true;
    }


    /** 이름이 같은 도구의 선언이다. 선언이 없거나 읽을 수 없거나 이름이 null 이면 빈 값이다. */
    public static Optional<ToolPolicy> find(ConnectorManifest manifest, String toolName) {
        if (toolName == null) {
            return Optional.empty();
        }
        return manifest.tools().stream()
            .filter(tool -> toolName.equals(tool.name()))
            .findFirst()
            .flatMap(ConnectorToolPolicies::policy);
    }


    /**
     * 금융 보호 선언({@code execution_guard})이 준비 도구와 승인 카드로 여는 도구다(ADR-20261013 / financial-order-opening). 선언의
     * {@code operations} 에 있는 도구가 모두 든다. 화면의 실행 방식 문구에만 쓰고, 호출을 열지는 금융 준비가 선언 전체를 검증해 다시 정한다.
     */
    public static Set<String> guardedTools(ConnectorManifest manifest) {
        JsonNode guard = manifest.executionGuard();
        if (guard == null || !guard.isObject() || !guard.path("prepare_tool").isString() || !guard.path("operations").isObject()) {
            return Set.of();
        }
        Set<String> tools = new HashSet<>();
        for (var entry : guard.get("operations").properties()) {
            if (entry.getValue().isString()) {
                tools.add(entry.getKey());
            }
        }
        return Set.copyOf(tools);
    }


    /**
     * 도구를 실행하는 방식을 한 값으로 줄인다. 판정({@code ToolPolicyDecision})과 같은 구분이다.
     *
     * <p>돈이 나가는 도구는 보호 선언이 준비 도구와 승인 카드로 여는 것만 센다. 열지 않은 도구는 판정이 거절해 실행되지 않는다. 선언하지 않은 도구도
     * 받는 manifest 는 그 도구가 무엇을 바꿀지 알 수 없어 바로 하는 쓰기가 있다고 본다. 정책을 읽지 못한 도구도 같다.
     */
    public static ConnectionActionSummary actionSummary(ConnectorManifest manifest) {
        if (!declaresTools(manifest)) {
            return ConnectionActionSummary.UNDECLARED;
        }
        Set<String> guarded = guardedTools(manifest);
        boolean direct = partialAsk(manifest);
        boolean approved = false;
        for (ConnectorTool tool : manifest.tools()) {
            ToolRisk risk = policy(tool).map(ToolPolicy::risk).orElse(ToolRisk.WRITE);
            switch (risk) {
                case WRITE, DESTRUCTIVE -> direct = true;
                case FINANCIAL, PURCHASE -> approved |= guarded.contains(tool.name());
                case READ, SENSITIVE -> {
                    // 바꾸지 않는 도구다
                }
            }
        }
        if (approved) {
            return direct ? ConnectionActionSummary.MIXED : ConnectionActionSummary.APPROVED_ONLY;
        }
        return direct ? ConnectionActionSummary.DIRECT : ConnectionActionSummary.READ_ONLY;
    }


    /** 대시보드가 승인 없이 부르는 확인 도구와 선택지 도구는 읽기 전용이고 승인이 없어야 한다. */
    private static boolean readWithoutApproval(ConnectorManifest manifest, String toolName) {
        return find(manifest, toolName)
            .filter(policy -> policy.risk() == ToolRisk.READ && policy.approval() == ToolApproval.NONE)
            .isPresent();
    }


    /**
     * 글자로 받은 선언을 읽는다. 모르는 위험도나 승인 방식, 하한보다 느슨한 선언은 빈 값이다.
     *
     * <p>상시 허락은 승인을 받아 실행하는 도구에만 줄 수 있고, 선언이 닫았으면 줄 수 없다. 옛 대시보드
     * plugin 은 그 칸을 내지 않으므로 없는 것은 닫지 않은 것으로 읽는다. 식별자 인자도 승인 카드가 있는 도구에만
     * 둔다.
     *
     * <p>대화 허락은 승인을 받아 실행하고 밖으로 나가지 않으며 {@code conversation_grant} 를 참으로 선언한 도구에만 줄 수
     * 있다. 그 칸을 내지 않는 옛 대시보드 plugin 이나 선언하지 않은 도구는 닫힌 것으로 읽는다.
     * plugin 이 같은 조건을 먼저 검사하고, 여기서 밖으로 나가는 도구를 한 번 더 거른다.
     *
     * <p>비밀 인자 선언을 읽을 수 없으면 무엇을 가릴지 모르므로 빈 값이다(ADR-20261225 / plugin-secret-arguments).
     * 수식을 받지 않는 인자의 선언도 읽을 수 없으면 무엇을 막을지 모르므로 빈 값이다.
     */
    public static Optional<ToolPolicy> policy(ConnectorTool tool) {
        ToolApproval approval = ToolApproval.fromWord(tool.approval());
        boolean formulaUnreadable = tool.formulaFree() != null && tool.formulaFree().isBlank();
        if (approval == null || tool.secretArguments() == null || formulaUnreadable) {
            return Optional.empty();
        }
        for (ToolRisk risk : ToolRisk.values()) {
            if (risk.name().equals(tool.risk())) {
                boolean outboundWithoutApproval = risk == ToolRisk.WRITE && approval == ToolApproval.NONE && Boolean.TRUE.equals(tool.outbound());
                return approval.looserThan(risk.floor()) || outboundWithoutApproval
                    ? Optional.empty()
                    : Optional.of(policy(tool, risk, approval));
            }
        }
        return Optional.empty();
    }


    private static ToolPolicy policy(ConnectorTool tool, ToolRisk risk, ToolApproval approval) {
        boolean required = approval == ToolApproval.REQUIRED;
        boolean grantable = required && !Boolean.FALSE.equals(tool.grant());
        boolean conversationGrantable = required
            && !Boolean.TRUE.equals(tool.outbound())
            && Boolean.TRUE.equals(tool.conversationGrant());
        return new ToolPolicy(
            risk,
            approval,
            tool.title(),
            grantable,
            required ? Set.copyOf(tool.identifiers()) : Set.of(),
            conversationGrantable,
            tool.attendedOnly(),
            tool.paymentContext(),
            required && tool.replacesPending(),
            Set.copyOf(tool.secretArguments()),
            scheduledWrite(tool, risk),
            tool.formulaFree(),
            risk == ToolRisk.READ && tool.unmarkedRead());
    }


    /**
     * 예약 작업에 열어도 되는 쓰기의 선언이다. 닫힌 도구면 null 이다.
     *
     * <p>위험도가 {@code WRITE} 이고 {@code outbound} 를 거짓으로 적은 도구만 연다. 돈이 움직이는 도구, 되돌리기 어려운 도구, 다른
     * 사람에게 보내는 도구, 사람이 연 대화에서만 쓰는 도구의 선언은 버린다. 대시보드 plugin 이 같은 조건을 먼저 검사한다.
     */
    private static ConnectorScheduledWrite scheduledWrite(ConnectorTool tool, ToolRisk risk) {
        return risk == ToolRisk.WRITE && Boolean.FALSE.equals(tool.outbound()) && !tool.attendedOnly() ? tool.scheduledWrite() : null;
    }


    /**
     * 등록 이름이 그 바인딩의 MCP 서버가 낸 도구의 것인가.
     *
     * <p>manifest 를 읽었으면 그 서버 이름으로 본다. 읽지 못했으면 붙일 때 적어 둔 서버 이름으로 고른다. 그 호출은 정책을 확인하지
     * 못한 줄로 남는다.
     */
    public static boolean servesTool(
        ConnectorBinding binding, Optional<ConnectorManifest> manifest, String hermesTool) {
        if (manifest.isPresent()) {
            return ownServerTool(manifest.get(), hermesTool);
        }
        return binding.mcpServer() != null && hermesTool.startsWith(HermesToolName.of(binding.mcpServer(), ""));
    }


    /** 등록 이름이 그 커넥터의 MCP 서버가 낸 도구의 것인가. 서버 이름까지의 앞부분이 같은지로 본다. */
    public static boolean ownServerTool(ConnectorManifest manifest, String hermesTool) {
        return hermesTool.startsWith(HermesToolName.of(manifest.mcpServer(), ""));
    }


    /**
     * hook 이 보낸 원래 이름으로 등록 이름을 다시 계산해 hook 이 받은 등록 이름과 다르면 이름이 없는 호출로 읽는다. 다른
     * 서버의 등록 이름이면 다시 계산한 값과 같을 수 없어 이름이 없는 호출이 된다.
     */
    public static String confirmedTool(ConnectorManifest manifest, String hermesTool, String toolName) {
        if (toolName == null
            || !HermesToolName.of(manifest.mcpServer(), toolName).equals(hermesTool)) {
            return null;
        }
        return toolName;
    }
}
