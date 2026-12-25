package com.bifos.assistant.connector.financial.domain;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionExecution;
import com.bifos.assistant.connector.action.domain.StoredActionBody;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.financial.domain.type.FinancialOperation;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.shared.util.Sha256;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 금융 실행 원문과 표시 값을 검증하고 사용자 데이터 key로 보호한다. 서비스와 외부 API는 모른다. */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Accessors(fluent = true)
public final class ConnectorExecutionSnapshot {
    public static final String PROTOCOL = "approval-claim-v2";
    public static final String ORDER = "ORDER";
    public static final String CONDITIONAL = "CONDITIONAL";
    /** 주문서 준비다(ADR-20261113 / purchase-checkout). 위험도 {@code PURCHASE} 도구가 받는다. */
    public static final String PAYMENT = PurchasePaymentSnapshot.KIND;
    public static final String CHECKOUT = ConnectorCheckoutSnapshot.KIND;
    private static final JsonMapper JSON = JsonMapper.builder(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(
            StreamReadConstraints.builder().maxNestingDepth(5).build())
        .build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build();
    private static final Set<String> RESERVED_SCOPE_NAMES;

    static {
        Set<String> names = new HashSet<>(ConnectorOrderSnapshot.ORIGINAL);
        names.addAll(ConnectorOrderSnapshot.EXPECTED);
        names.addAll(
            Set.of("clientOrderId", "expected_order", "confirmHighValueOrder", "userId", "connectionId", "tool"));
        RESERVED_SCOPE_NAMES = Set.copyOf(names);
    }

    @Getter
    private final String executionArgsJson;

    @Getter
    private final String summaryJson;

    @Getter
    private final String scopeJson;

    @Getter
    private final String executionArgsSha256;

    @Getter
    private final String scopeSha256;

    private final JsonNode execution;


    /** 저장과 읽기가 함께 쓰는 실제 소비 함수다. 검증 뒤에도 원문을 다시 직렬화하지 않는다. */
    public static ConnectorExecutionSnapshot validate(
        String modelArgsJson, String executionArgsJson, String summaryJson, String scopeJson, String operationName) {
        FinancialOperation operation = constant(FinancialOperation.class, operationName);
        JsonNode input = object(modelArgsJson, 16 * 1024);
        JsonNode args = object(executionArgsJson, 16 * 1024);
        JsonNode summary = object(summaryJson, 8 * 1024);
        JsonNode scope = object(scopeJson, 2 * 1024);
        if (ConnectorCheckoutSnapshot.is(summary)) {
            ConnectorCheckoutSnapshot.validate(input, args, summary, scope, operation);
            return new ConnectorExecutionSnapshot(
                executionArgsJson, summaryJson, scopeJson, Sha256.hex(executionArgsJson), Sha256.hex(scopeJson), args);
        }
        if (PurchasePaymentSnapshot.is(summary)) {
            PurchasePaymentSnapshot.validate(input, args, summary, scope, operation);
            return new ConnectorExecutionSnapshot(
                executionArgsJson, summaryJson, scopeJson, Sha256.hex(executionArgsJson), Sha256.hex(scopeJson), args);
        }
        require(!scope.isEmpty() && scope.size() <= 8);
        for (var entry : scope.properties()) {
            require(entry.getKey().matches("[A-Za-z][A-Za-z0-9_]{0,63}"));
            require(!RESERVED_SCOPE_NAMES.contains(entry.getKey()));
            text(entry.getValue(), 1, 128);
            require(bytes(entry.getValue().stringValue()) <= 128);
            equal(entry.getValue(), args.get(entry.getKey()));
        }
        if (summary.has("display")) {
            ConnectorPreparedDisplay.validate(summary.get("display"), args);
        }
        if (conditional(summary)) {
            ConnectorConditionalSnapshot.validate(input, args, summary, scope, operation);
        } else {
            ConnectorOrderSnapshot.validate(input, args, summary, scope, operation);
        }
        return new ConnectorExecutionSnapshot(
            executionArgsJson, summaryJson, scopeJson, Sha256.hex(executionArgsJson), Sha256.hex(scopeJson), args);
    }


    /** manifest 가 도구에 선언한 종류와 summary 종류가 같아야 한다. 조건 summary 로 일반 도구를 부르지 못한다. */
    public static ConnectorExecutionSnapshot validate(
        String modelArgsJson,
        String executionArgsJson,
        String summaryJson,
        String scopeJson,
        String operation,
        String kind) {
        ConnectorExecutionSnapshot snapshot = validate(modelArgsJson, executionArgsJson, summaryJson, scopeJson, operation);
        require(snapshot.kind().equals(kind));
        return snapshot;
    }


    /** 참으로 보내는 동의는 승인 카드의 경고에 있어야 한다. */
    public void validateConsents(List<String> declared) {
        JsonNode notices = object(summaryJson, 8 * 1024).path("display").path("notices");
        Set<String> shown = new HashSet<>();
        for (JsonNode notice : notices) {
            if ("warning".equals(notice.path("tone").stringValue()) && notice.has("consent")) {
                shown.add(notice.get("consent").stringValue());
            }
        }
        for (String arg : declared) {
            JsonNode value = execution.path(arg);
            require(!value.isBoolean() || !value.booleanValue() || shown.contains(arg));
        }
    }


    /** summary 가 보이는 종류다. 호출자가 manifest 의 도구 종류와 대조한다. */
    public String kind() {
        JsonNode summary = object(summaryJson, 8 * 1024);
        if (ConnectorCheckoutSnapshot.is(summary)) {
            return CHECKOUT;
        }
        if (PurchasePaymentSnapshot.is(summary)) {
            return PAYMENT;
        }
        return conditional(summary) ? CONDITIONAL : ORDER;
    }


    /** summary 가 보이는 동작이다. 주문서 준비는 summary 에 동작 칸이 없고 만들기 하나다. */
    public String operation() {
        JsonNode summary = object(summaryJson, 8 * 1024);
        return ConnectorCheckoutSnapshot.is(summary) ? FinancialOperation.CREATE.name() : text(summary.get("operation"), 1, 6);
    }


    /** 주문서 준비의 예상 합계다. 주문서 준비가 아니면 빈 값이다. */
    public OptionalLong expectedTotalKrw() {
        return CHECKOUT.equals(kind()) ? OptionalLong.of(ConnectorCheckoutSnapshot.expectedTotal(execution))
            : OptionalLong.empty();
    }


    /** 최종 카드에서 봉인한 결제 조건이다. 준비 ticket과는 다른 종류다. */
    public Optional<PurchasePaymentEvidence> payment() {
        return PAYMENT.equals(kind()) ? Optional.of(PurchasePaymentSnapshot.read(execution)) : Optional.empty();
    }


    /** 실행 내용만 준비한다. 저장과 금융 정책 판정, 승인, 권한 발급은 호출자의 별도 경계다. */
    public static ConnectorActionExecution capture(
        ConnectorAction action,
        ConnectorBinding binding,
        String operation,
        String scopeFieldsJson,
        String executionArgsJson,
        String summaryJson,
        String scopeJson,
        TextCipher cipher,
        Instant now,
        ColumnDigest digest) {
        require(action != null && binding != null && action.id() != null && binding.id() != null);
        require((action.risk() == ToolRisk.FINANCIAL || action.risk() == ToolRisk.PURCHASE)
            && action.approvalMode() == ToolApproval.ALWAYS
            && action.decision() == ActionDecision.NEEDS_APPROVAL
            && action.status() == ActionStatus.PENDING);
        require(Objects.equals(action.userId(), binding.connection().userId())
            && Objects.equals(action.agentId(), binding.agent().id())
            && Objects.equals(action.connectorId(), binding.connection().connectorId()));
        require(action.toolName() != null && !action.toolName().isBlank());
        String modelArgs = action.executableArgs(plain -> digest.of("args_json", plain)).orElseThrow(ConnectorExecutionSnapshot::invalid);
        ConnectorExecutionSnapshot snapshot = validate(modelArgs, executionArgsJson, summaryJson, scopeJson, operation);
        snapshot.validateDeclaredScope(
            scopeFieldsJson, binding.connection().fields().values());
        String key = snapshot.storedRequestKey(digest, action.userId(), action.connectorId(), action.toolName());
        String[] plain = {executionArgsJson, summaryJson, scopeJson};
        String[] columns = {"execution_args_json", "summary_json", "scope_json"};
        String[] stored = plain.clone();
        Long keyId = null;
        if (cipher.enabled()) {
            for (int i = 0; i < columns.length; i++) {
                SealedText sealed;
                try {
                    sealed = cipher.seal(action.userId(), aad(action, columns[i]), plain[i])
                        .orElseThrow();
                } catch (RuntimeException ignored) {
                    throw new IllegalStateException("financial snapshot encryption failed");
                }
                require(sealed.keyId() != null && sealed.content() != null);
                if (keyId != null) {
                    require(keyId.equals(sealed.keyId()));
                }
                keyId = sealed.keyId();
                stored[i] = sealed.content();
            }
        }
        return ConnectorActionExecution.stored(
            action,
            binding.connection().id(),
            binding.id(),
            binding.connection().updatedAt(),
            binding.updatedAt(),
            stored[0],
            stored[1],
            stored[2],
            keyId,
            digest.of("execution_args_json", executionArgsJson),
            digest.of("scope_json", scopeJson),
            key,
            PROTOCOL);
    }


    /** 저장된 key 식별자로 읽는 방식을 정하고 원문 해시와 표시 내용을 다시 검증한다. */
    public static ConnectorExecutionSnapshot open(
        ConnectorAction action, ConnectorActionExecution row, TextCipher cipher, ColumnDigest digest) {
        require(action != null && row != null && Objects.equals(action.id(), row.actionId()));
        require(action.bodyErasedAt() == null);
        require(PROTOCOL.equals(row.protocol()));
        String modelArgs = action.executableArgs(plain -> digest.of("args_json", plain)).orElseThrow(ConnectorExecutionSnapshot::invalid);
        String args = openColumn(action, row.contentKeyId(), "execution_args_json", row.executionArgsJson(), cipher);
        String summary = openColumn(action, row.contentKeyId(), "summary_json", row.summaryJson(), cipher);
        String scope = openColumn(action, row.contentKeyId(), "scope_json", row.scopeJson(), cipher);
        require(digest.of("execution_args_json", args).equals(row.executionArgsSha256())
            && digest.of("scope_json", scope).equals(row.scopeSha256()));
        JsonNode shown = object(summary, 8 * 1024);
        String operation = ConnectorCheckoutSnapshot.is(shown) ? FinancialOperation.CREATE.name() : text(shown.get("operation"), 1, 6);
        ConnectorExecutionSnapshot snapshot = validate(modelArgs, args, summary, scope, operation);
        require(snapshot.storedRequestKey(digest, action.userId(), action.connectorId(), action.toolName())
            .equals(row.requestKey()));
        return snapshot;
    }


    /**
     * 다시 누르기의 새 증거로 실행 인자와 해시를 바꾼 스냅숏이다. 결제 승인에만 쓴다. ticket 발급과 claim 이 같은 기준을 보도록
     * {@code ConnectorExecutionCurrent.validateLocked} 가 돌려준다(docs/features/connectors/payment-handoff/design.md 의 「다시 누르기와 다시 열기(REQ2, REQ3)」).
     */
    public ConnectorExecutionSnapshot withPayment(String raw) {
        require(PAYMENT.equals(kind()));
        JsonNode args = object(raw, 16 * 1024);
        PurchasePaymentSnapshot.read(args);
        return new ConnectorExecutionSnapshot(raw, summaryJson, scopeJson, Sha256.hex(raw), scopeSha256, args);
    }


    /** 다시 누르기의 새 증거를 같은 줄의 key 로 봉인한다. 칸 이름 {@code resubmit_evidence} 를 AAD 에 넣는다. */
    public static String sealResubmit(ConnectorAction action, ConnectorActionExecution row, PurchasePaymentEvidence evidence, TextCipher cipher) {
        require(row.contentKeyId() != null);
        String raw = JSON.writeValueAsString(evidence);
        SealedText sealed;
        try {
            sealed = cipher.seal(action.userId(), aad(action, "resubmit_evidence"), raw).orElseThrow();
        } catch (RuntimeException ignored) {
            throw new IllegalStateException("financial snapshot encryption failed");
        }
        require(row.contentKeyId().equals(sealed.keyId()));
        return sealed.content();
    }


    /** 봉인한 다시 누르기 증거의 원문이다. 없으면 빈 값이다. */
    public static Optional<String> openResubmit(ConnectorAction action, ConnectorActionExecution row, TextCipher cipher) {
        if (row.resubmitEvidence() == null) {
            return Optional.empty();
        }
        return Optional.of(openColumn(action, row.contentKeyId(), "resubmit_evidence", row.resubmitEvidence(), cipher));
    }


    /**
     * 중복 의도 키의 원재료를 한 함수에서 계산한다. decimal은 정확한 문자열로 정규화한다.
     *
     * <p>연결 번호가 아니라 커넥터 이름을 넣는다. 같은 계좌를 다시 등록해 연결이 바뀌어도 같은 의도는 같은 키다(#507 후속).
     * 계좌는 실행 원문의 scope 칸으로 이미 들어간다. 저장과 대조는 {@link #storedRequestKey} 를 쓴다.
     */
    public String requestKey(Long userId, String connectorId, String tool) {
        require(userId != null
            && userId > 0
            && connectorId != null
            && !connectorId.isBlank()
            && tool != null
            && !tool.isBlank());
        JsonNode summary = object(summaryJson, 8 * 1024);
        if (ConnectorCheckoutSnapshot.is(summary)) {
            return ConnectorCheckoutSnapshot.requestKey(execution, userId, connectorId, tool);
        }
        if (PurchasePaymentSnapshot.is(summary)) {
            return JSON.writeValueAsString(List.of(userId, connectorId, PAYMENT, execution.get("checkoutRef").stringValue()));
        }
        if (conditional(summary)) {
            return ConnectorConditionalSnapshot.requestKey(execution, userId, connectorId, tool,
                constant(FinancialOperation.class, summary.get("operation").stringValue()));
        }
        return ConnectorOrderSnapshot.requestKey(execution, userId, connectorId, tool);
    }


    /** DB 의 request_key 칸과 같은 의도 차단이 쓰는 값이다. 원재료를 keyed hash 한다. */
    public String storedRequestKey(ColumnDigest digest, Long userId, String connectorId, String tool) {
        return digest.of("request_key", requestKey(userId, connectorId, tool));
    }


    /** 저장 scope를 현재 공개 칸과 대조하며 원문을 다시 직렬화하지 않는다. */
    public void validateDeclaredScope(String raw, Map<String, String> publicFields) {
        JsonNode scope = object(scopeJson, 2 * 1024);
        JsonNode fields = parse(raw, 2 * 1024);
        JsonNode summary = object(summaryJson, 8 * 1024);
        if (ConnectorCheckoutSnapshot.is(summary) || PurchasePaymentSnapshot.is(summary)) {
            // 구매 실행은 공개 연결 칸을 실행에 싣지 않는다. 선언과 저장 scope 가 모두 비어야 한다.
            require(fields.isArray() && fields.isEmpty() && scope.isEmpty());
            return;
        }
        require(fields.isArray() && !fields.isEmpty() && fields.size() <= 8);
        if (conditional(summary)) {
            require(fields.size() == 1 && "account_seq".equals(text(fields.get(0).get("arg"), 1, 64))
                && "account".equals(text(fields.get(0).get("field"), 1, 64)));
        }
        Set<String> args = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (JsonNode item : fields) {
            keys(item, Set.of("arg", "field"));
            text(item.get("arg"), 1, 64);
            text(item.get("field"), 1, 64);
            String arg = item.get("arg").stringValue();
            String field = item.get("field").stringValue();
            require(arg.matches("[A-Za-z][A-Za-z0-9_]{0,63}") && field.matches("[A-Za-z][A-Za-z0-9_]{0,63}"));
            require(!RESERVED_SCOPE_NAMES.contains(arg));
            require(args.add(arg) && names.add(field) && publicFields.containsKey(field));
            equal(scope.get(arg), JSON.valueToTree(publicFields.get(field)));
        }
        keys(scope, args);
    }


    private static String openColumn(
        ConnectorAction action, Long keyId, String column, StoredActionBody stored, TextCipher cipher) {
        return openColumn(action, keyId, column, stored == null ? null : stored.text(), cipher);
    }


    private static String openColumn(
        ConnectorAction action, Long keyId, String column, String stored, TextCipher cipher) {
        if (keyId == null) {
            return stored;
        }
        try {
            return cipher.open(keyId, action.userId(), aad(action, column), stored)
                .orElseThrow();
        } catch (RuntimeException ignored) {
            throw new IllegalStateException("financial snapshot decryption failed");
        }
    }


    private static String aad(ConnectorAction action, String column) {
        return "connector_action_execution:" + action.id() + ":column:" + column + ":user:" + action.userId();
    }


    private static boolean conditional(JsonNode summary) {
        return summary.has("orderKind") && CONDITIONAL.equals(summary.get("orderKind").stringValue());
    }


    private static JsonNode object(String raw, int maximum) {
        JsonNode node = parse(raw, maximum);
        require(node.isObject());
        return node;
    }


    private static JsonNode parse(String raw, int maximum) {
        require(raw != null && StandardCharsets.UTF_8.newEncoder().canEncode(raw) && bytes(raw) <= maximum);
        try {
            JsonNode node = JSON.readTree(raw);
            require(node != null);
            return node;
        } catch (JacksonException ignored) {
            throw invalid();
        }
    }


    static void keys(JsonNode node, Set<String> names) {
        require(node != null && node.isObject() && node.propertyNames().equals(names));
    }


    static String text(JsonNode node, int minimum, int maximum) {
        require(node != null && node.isString());
        String value = node.stringValue();
        require(value.length() >= minimum
            && value.length() <= maximum
            && StandardCharsets.UTF_8.newEncoder().canEncode(value)
            && value.chars().noneMatch(Character::isISOControl));
        return value;
    }


    /** 원문의 글을 상수로 바꾼다. 모르는 글은 다른 검증 실패와 같은 예외다. */
    static <E extends Enum<E>> E constant(Class<E> type, String name) {
        for (E value : type.getEnumConstants()) {
            if (value.name().equals(name)) {
                return value;
            }
        }
        throw invalid();
    }


    private static int bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }


    static void equal(JsonNode left, JsonNode right) {
        require(left != null && right != null && left.equals(right));
    }


    static void require(boolean condition) {
        if (!condition) {
            throw invalid();
        }
    }


    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("invalid financial execution snapshot");
    }
}
