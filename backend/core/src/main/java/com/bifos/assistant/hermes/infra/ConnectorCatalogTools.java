package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.hermes.domain.ConnectorCallConstraints;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 카탈로그 JSON을 검증하고 항목의 {@code tools} 칸을 도구 정책으로 읽는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ConnectorCatalogTools {
    private static final JsonMapper CATALOG = JsonMapper.builder(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build();


    /** tree 변환 전에 중복과 뒤따르는 JSON을 거절하며 원문과 cause를 오류 처리에 넘기지 않는다. */
    static JsonNode parseCatalog(String raw) {
        try {
            JsonNode catalog = CATALOG.readTree(raw);
            if (!catalog.isArray()) {
                throw DashboardCallFailed.malformed("catalog");
            }
            return catalog;
        } catch (RuntimeException ignored) {
            throw DashboardCallFailed.malformed("catalog");
        }
    }


    static boolean readable(JsonNode declared) {
        return declared == null || declared.isNull() || declared.isObject();
    }


    /**
     * 도구 이름을 키로 하는 객체를 읽는다. 옛 대시보드 plugin 은 이 칸을 내지 않고, 없으면 빈 목록이다.
     *
     * <p>위험도와 승인 방식은 글자 그대로 담고 없으면 null 로 둔다. 뜻을 읽고 거르는 것은 부르는 쪽이 한다. 여기서
     * 거절하면 선언이 틀린 커넥터 하나 때문에 카탈로그 전체를 읽지 못한다. 객체가 아닌 값은 부르는 쪽이 먼저 거른다.
     */
    static List<ConnectorTool> read(JsonNode declared) {
        if (declared == null || declared.isNull()) {
            return List.of();
        }
        List<ConnectorTool> tools = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : declared.properties()) {
            JsonNode policy = entry.getValue();
            JsonNode declaration = policy.get("call_constraints");
            ConnectorCallConstraints callConstraints = null;
            if (declaration != null) {
                Map<String, List<String>> allowed = new LinkedHashMap<>();
                Map<String, List<String>> optional = new LinkedHashMap<>();
                List<ConnectorCallConstraints.ConditionalValue> requiredByMethod = new ArrayList<>();
                List<String> argumentNames = new ArrayList<>();
                ConnectorCallConstraints.ProfileFile profile = null;
                boolean valid = declaration.isObject() && declaration.properties().stream()
                    .allMatch(item -> List.of("allowed_values", "optional_values", "required_values_by_method", "argument_names", "profile_file").contains(item.getKey()));
                if (declaration.has("argument_names")) {
                    JsonNode names = declaration.path("argument_names");
                    valid &= names.isArray() && !names.isEmpty();
                    if (names.isArray()) {
                        for (JsonNode name : names) {
                            if (!name.isString() || name.asString().isBlank() || !name.asString().equals(name.asString().strip())) {
                                valid = false;
                            } else {
                                argumentNames.add(name.asString());
                            }
                        }
                        valid &= argumentNames.stream().distinct().count() == argumentNames.size();
                    }
                }
                JsonNode values = declaration.path("allowed_values");
                if (declaration.has("allowed_values")) {
                    valid &= values.isObject() && !values.isEmpty();
                    if (values.isObject()) {
                        for (Map.Entry<String, JsonNode> item : values.properties()) {
                            List<String> exact = new ArrayList<>();
                            if (!item.getValue().isArray() || item.getValue().isEmpty()) {
                                valid = false;
                            } else {
                                for (JsonNode value : item.getValue()) {
                                    if (!value.isString() || value.asString().isBlank() || !value.asString().equals(value.asString().strip())) {
                                        valid = false;
                                    } else {
                                        exact.add(value.asString());
                                    }
                                }
                            }
                            valid &= exact.stream().distinct().count() == exact.size();
                            allowed.put(item.getKey(), exact);
                        }
                    }
                }
                if (declaration.has("optional_values")) {
                    valid &= declaration.path("optional_values").isObject() && !declaration.path("optional_values").isEmpty();
                    if (declaration.path("optional_values").isObject()) {
                        for (Map.Entry<String, JsonNode> item : declaration.path("optional_values").properties()) {
                            List<String> exact = new ArrayList<>();
                            if (!item.getValue().isArray() || item.getValue().isEmpty()) {
                                valid = false;
                            } else {
                                for (JsonNode value : item.getValue()) {
                                    if (!value.isString() || value.asString().isBlank() || !value.asString().equals(value.asString().strip())) {
                                        valid = false;
                                    } else {
                                        exact.add(value.asString());
                                    }
                                }
                            }
                            valid &= exact.stream().distinct().count() == exact.size();
                            optional.put(item.getKey(), exact);
                        }
                    }
                }
                if (declaration.has("required_values_by_method")) {
                    valid &= declaration.path("required_values_by_method").isObject() && !declaration.path("required_values_by_method").isEmpty();
                    if (declaration.path("required_values_by_method").isObject()) {
                        for (Map.Entry<String, JsonNode> method : declaration.path("required_values_by_method").properties()) {
                            valid &= !method.getKey().isBlank() && method.getValue().isObject() && !method.getValue().isEmpty();
                            if (method.getValue().isObject()) {
                                for (Map.Entry<String, JsonNode> field : method.getValue().properties()) {
                                    List<String> exact = new ArrayList<>();
                                    if (!field.getValue().isArray() || field.getValue().isEmpty()) {
                                        valid = false;
                                    } else {
                                        for (JsonNode value : field.getValue()) {
                                            if (!value.isString() || value.asString().isBlank() || !value.asString().equals(value.asString().strip())) {
                                                valid = false;
                                            } else {
                                                exact.add(value.asString());
                                            }
                                        }
                                    }
                                    valid &= exact.stream().distinct().count() == exact.size();
                                    requiredByMethod.add(new ConnectorCallConstraints.ConditionalValue(method.getKey(), field.getKey(), exact));
                                }
                            }
                        }
                    }
                }
                JsonNode file = declaration.path("profile_file");
                if (declaration.has("profile_file")) {
                    List<String> fields = List.of("identity_tool", "identity_result_path", "owner_arg", "repo_arg", "path_arg", "paths");
                    valid &= file.isObject() && file.properties().size() == fields.size()
                        && file.properties().stream().allMatch(item -> fields.contains(item.getKey()));
                    JsonNode paths = file.path("paths");
                    if (valid && paths.isArray() && !paths.isEmpty()) {
                        List<String> exactPaths = new ArrayList<>();
                        for (JsonNode path : paths) {
                            if (!path.isString() || !List.of("README.md", "agent-usage.svg").contains(path.asString())) {
                                valid = false;
                            } else {
                                exactPaths.add(path.asString());
                            }
                        }
                        String identityTool = text(file, "identity_tool");
                        String identityPath = text(file, "identity_result_path");
                        String owner = text(file, "owner_arg");
                        String repo = text(file, "repo_arg");
                        String path = text(file, "path_arg");
                        valid &= identityTool != null && identityPath != null && owner != null && repo != null && path != null;
                        profile = new ConnectorCallConstraints.ProfileFile(identityTool, identityPath, owner, repo, path, exactPaths);
                    } else {
                        valid = false;
                    }
                }
                valid &= !allowed.isEmpty() || !optional.isEmpty() || !requiredByMethod.isEmpty() || !argumentNames.isEmpty() || profile != null;
                callConstraints = new ConnectorCallConstraints(valid, allowed, optional, requiredByMethod, argumentNames, profile);
            }
            tools.add(new ConnectorTool(
                entry.getKey(),
                text(policy, "risk"),
                text(policy, "approval"),
                text(policy, "title"),
                grant(policy),
                identifiers(policy),
                text(policy, "description"),
                argLabels(policy),
                text(policy, "summary"),
                outbound(policy),
                conversationGrant(policy),
                attendedOnly(policy),
                paymentContext(policy),
                replacesPending(policy),
                policy.has("control_plane_only") && !Boolean.FALSE.equals(policy.path("control_plane_only").booleanValue()),
                secretArguments(policy),
                ConnectorScheduledWrite.read(policy.get("scheduled_write")),
                // 읽을 수 없는 선언은 없는 것이 아니라 빈 글이다. 없는 것으로 읽으면 막으라고 한 수식이 나간다. 받는 쪽은 빈 글인 도구의 정책을 읽지 못한 것으로 다룬다.
                policy.has("formula_free") ? Objects.requireNonNullElse(text(policy, "formula_free"), "").strip() : null,
                callConstraints,
                policy.path("unmarked_read").isBoolean() && policy.get("unmarked_read").asBoolean()));
        }
        return List.copyOf(tools);
    }


    /**
     * 상시 허락을 줄 수 있는지의 선언이다. 칸이 없으면 null 이고 받는 쪽이 승인 방식으로 정한다.
     *
     * <p>boolean 이 아닌 값은 거절하지 않고 거짓으로 읽는다. 형식은 대시보드 plugin 이 검사하고, 여기서는 읽을 수 없는
     * 선언이 상시 허락을 여는 쪽으로 읽히지 않게만 한다.
     */
    private static Boolean grant(JsonNode policy) {
        JsonNode value = policy == null ? null : policy.get("grant");
        if (value == null) {
            return null;
        }
        return value.isBoolean() && value.asBoolean();
    }


    /**
     * 밖으로 나가는 도구인지의 선언이다. 칸이 없으면 null 이다.
     *
     * <p>boolean 이 아닌 값은 거절하지 않고 참으로 읽는다. 읽을 수 없는 선언이 대화 허락을 여는 쪽으로 읽히지 않게 한다.
     */
    private static Boolean outbound(JsonNode policy) {
        JsonNode value = policy == null ? null : policy.get("outbound");
        if (value == null) {
            return null;
        }
        return !value.isBoolean() || value.asBoolean();
    }


    /**
     * 한 대화에서 계속 허용할 수 있다는 선언이다. 칸이 없으면 null 이고 받는 쪽이 닫힌 것으로
     * 읽는다.
     *
     * <p>boolean 이 아닌 값은 거절하지 않고 거짓으로 읽는다. 읽을 수 없는 선언이 대화 허락을 여는 쪽으로 읽히지 않게 한다.
     */
    private static Boolean conversationGrant(JsonNode policy) {
        JsonNode value = policy == null ? null : policy.get("conversation_grant");
        if (value == null) {
            return null;
        }
        return value.isBoolean() && value.asBoolean();
    }


    /**
     * 사람이 연 대화에서만 부를 수 있다는 선언이다. 칸이 없으면 거짓이다.
     *
     * <p>boolean 이 아닌 값은 거절하지 않고 참으로 읽는다. 읽을 수 없는 선언이 사람이 없는 실행에 도구를 여는 쪽으로 읽히지 않게
     * 한다.
     */
    private static boolean attendedOnly(JsonNode policy) {
        JsonNode value = policy == null ? null : policy.get("attended_only");
        if (value == null) {
            return false;
        }
        return !value.isBoolean() || value.asBoolean();
    }


    /**
     * 판정 응답에 결제 넘기기 맥락을 실어 달라는 선언이다. 칸이 없으면 거짓이다.
     *
     * <p>boolean 이 아닌 값은 거짓으로 읽는다. 거짓이면 맥락을 싣지 않을 뿐이라 닫히는 쪽이다.
     */
    private static boolean paymentContext(JsonNode policy) {
        JsonNode value = policy == null ? null : policy.get("payment_context");
        return value != null && value.isBoolean() && value.asBoolean();
    }


    /**
     * 새 승인 줄이 같은 도구의 앞선 승인 대기 줄을 닫는다는 선언이다. 칸이 없으면 거짓이다.
     *
     * <p>{@code "replace"} 가 아닌 값은 거짓으로 읽는다. 거짓이면 앞 줄이 지금처럼 남을 뿐이라 사람이 고르지 않은 줄을 닫는 쪽으로
     * 읽히지 않는다.
     */
    private static boolean replacesPending(JsonNode policy) {
        JsonNode value = policy == null ? null : policy.get("pending");
        return value != null && value.isString() && "replace".equals(value.asString());
    }


    /**
     * 식별자 인자의 선언이다. 칸이 없으면 빈 목록이다.
     *
     * <p>문자열 배열이 아니면 거절하지 않고 빈 목록으로 읽는다. 형식은 대시보드 plugin 이 검사하고, 여기서는 읽을 수
     * 없는 선언이 가림을 푸는 쪽으로 읽히지 않게만 한다.
     */
    private static List<String> identifiers(JsonNode policy) {
        JsonNode value = policy == null ? null : policy.get("identifiers");
        if (value == null || !value.isArray()) {
            return List.of();
        }
        List<String> identifiers = new ArrayList<>();
        for (JsonNode name : value) {
            if (!name.isString()) {
                return List.of();
            }
            identifiers.add(name.asString());
        }
        return List.copyOf(identifiers);
    }


    /**
     * 기록과 로그에서 값을 가릴 인자의 선언이다(ADR-20261225 / plugin-secret-arguments). 칸이 없으면 빈 목록이다.
     *
     * <p>읽을 수 없는 선언은 빈 목록이 아니라 null 이다. 빈 목록으로 읽으면 가리라고 한 값이 기록에 남는다. 받는 쪽은 null 인 도구의
     * 정책을 읽지 못한 것으로 다룬다.
     */
    private static List<String> secretArguments(JsonNode policy) {
        JsonNode value = policy == null ? null : policy.get("secret_arguments");
        if (value == null) {
            return List.of();
        }
        if (!value.isArray()) {
            return null;
        }
        List<String> names = new ArrayList<>();
        for (JsonNode name : value) {
            if (!name.isString() || name.asString().isBlank()) {
                return null;
            }
            names.add(name.asString());
        }
        return List.copyOf(names);
    }


    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }


    private static Map<String, String> argLabels(JsonNode policy) {
        JsonNode value = policy == null ? null : policy.get("arg_labels");
        if (value == null || !value.isObject() || value.size() > 64) {
            return Map.of();
        }
        Map<String, String> labels = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : value.properties()) {
            if (!entry.getValue().isString()) {
                return Map.of();
            }
            labels.put(entry.getKey(), entry.getValue().asString());
        }
        return labels;
    }
}
