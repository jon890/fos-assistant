package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorCallConstraints;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 원격 서버의 {@code tools/list} 결과에서 비서에게 여는 도구를 고른다(docs/features/connectors/google-drive/design.md 의 「도구 목록 거르기」).
 *
 * <p>목록을 줄 때와 도구를 부를 때 {@link #opens} 하나로 정한다. 선언하지 않은 도구를 거절하는 플러그인({@code default_tool_policy: deny})에만
 * 걸고, 그 밖의 플러그인은 받은 목록을 그대로 둔다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RelayTools {
    /** 도구가 바꾸거나 지우는지를 알리는 MCP 표시의 이름이다. {@code title} 과 {@code openWorldHint} 는 그것을 말하지 않아 들지 않는다. */
    private static final List<String> BEHAVIOR_MARKS = List.of("readOnlyHint", "destructiveHint", "idempotentHint");
    /** 선언의 설명과 서버의 설명 사이에 넣는 글이다. */
    private static final String SERVER_DESCRIPTION = "\n\n아래는 서버가 쓴 설명입니다. 위와 다르면 위를 따릅니다.\n\n";
    /** 쓸 때마다 바뀌는 표식의 이름이다. 도구 목록의 내용이 아니다. */
    private static final String MARK = "mark";
    /** {@link #marked} 가 더하는 {@code ,"mark":"<UUID>"} 의 바이트 수다. */
    private static final int MARK_BYTES = 46;
    /** 목록 글의 바이트 수 상한이다. 표식을 더해도 {@code relay_tools} 칸({@code TEXT}, 65,535바이트)에 들어간다. */
    static final int STORED_MAX_BYTES = 65_535 - MARK_BYTES;
    private static final JsonMapper JSON = JsonMapper.builder().build();


    /** 선언하지 않은 도구를 거절하는 플러그인인가. */
    public static boolean filtered(ConnectorManifest manifest) {
        return ConnectorToolPolicies.declaresTools(manifest) && !ConnectorToolPolicies.undeclaredAsk(manifest);
    }


    /**
     * 비서에게 여는 도구인가. 선언한 도구만 열고, {@code READ} 로 선언했으면 서버도 {@code readOnlyHint} 를 참으로 표시해야 연다.
     * 표시를 하나도 주지 않는 서버의 도구는 선언이 {@code unmarked_read} 를 적었을 때만 연다.
     *
     * @param tool {@code tools/list} 결과의 도구 하나
     */
    private static boolean opens(ConnectorManifest manifest, JsonNode tool) {
        return declared(manifest, name(tool)) && !lostReadMark(manifest, tool);
    }


    /** 비서에게 줄 목록으로 고친다. 열지 않은 도구와 {@code outputSchema} 를 빼고, 선언만으로 여는 도구에는 선언의 설명을 앞에 붙인다. */
    public static void show(ConnectorManifest manifest, ObjectNode result) {
        if (filtered(manifest)) {
            keep(result, tool -> opens(manifest, tool));
            dropOutputSchemas(result);
            for (JsonNode tool : result.path("tools")) {
                manifest.tools().stream()
                    .filter(declared -> declared.unmarkedRead() && declared.description() != null && declared.name().equals(name(tool)))
                    .findFirst()
                    .ifPresent(declared -> ((ObjectNode)tool).put("description",
                        described(declared.description(), tool.path("description").asString(""))));
            }
        }
    }


    /**
     * 선언만으로 여는 도구에 줄 설명이다. 서버의 설명은 우리 규칙과 반대일 수 있고(사용자의 문장을 그대로 넣으라는 말), 스킬은 모델이 읽을 때만
     * 들어가므로 선언의 설명을 앞에 둔다.
     */
    private static String described(String declared, String remote) {
        return remote.isBlank() ? declared : declared + SERVER_DESCRIPTION + remote;
    }


    /** 저장한 목록으로 볼 때 부를 수 있는 도구인가. 저장한 목록이 없으면 서버의 읽기 표시를 알 수 없어 거짓이다. */
    public static boolean callable(ConnectorManifest manifest, JsonNode result, String name) {
        if (!filtered(manifest)) {
            return true;
        }
        for (JsonNode tool : result.path("tools")) {
            if (name.equals(name(tool)) && opens(manifest, tool)) {
                return true;
            }
        }
        return false;
    }


    /** 확인한 계정 이름과 견줘야 부를 수 있는 도구인가. 계정 이름이 없으면 인자를 고쳐도 부를 수 없다. */
    public static boolean needsAccount(ConnectorManifest manifest, String toolName) {
        return manifest.tools().stream().filter(candidate -> toolName.equals(candidate.name())).findFirst()
            .map(ConnectorTool::callConstraints).map(ConnectorCallConstraints::profileFile).isPresent();
    }


    /** 선언한 인자 제한을 만족하는가. 파일 쓰기는 연결 확인에서 저장한 계정 이름이 없으면 거절한다. */
    public static boolean argumentsAllowed(ConnectorManifest manifest, String toolName, RelayCallArguments arguments, String accountLogin) {
        ConnectorTool tool = manifest.tools().stream().filter(candidate -> toolName.equals(candidate.name())).findFirst().orElse(null);
        ConnectorCallConstraints constraints = tool == null ? null : tool.callConstraints();
        if (constraints == null) {
            return true;
        }
        if (!constraints.valid() || arguments == null || !arguments.object()) {
            return false;
        }
        if (!constraints.argumentNames().isEmpty()
            && arguments.present().stream().anyMatch(name -> !constraints.argumentNames().contains(name))) {
            return false;
        }
        for (var entry : constraints.allowedValues().entrySet()) {
            String given = arguments.strings().get(entry.getKey());
            if (given == null || !entry.getValue().contains(given)) {
                return false;
            }
        }
        for (var entry : constraints.optionalValues().entrySet()) {
            String given = arguments.strings().get(entry.getKey());
            if (arguments.present().contains(entry.getKey()) && (given == null || !entry.getValue().contains(given))) {
                return false;
            }
        }
        for (ConnectorCallConstraints.ConditionalValue required : constraints.requiredValuesByMethod()) {
            if (required.method().equals(arguments.strings().get("method"))) {
                String given = arguments.strings().get(required.argument());
                if (given == null || !required.values().contains(given)) {
                    return false;
                }
            }
        }
        ConnectorCallConstraints.ProfileFile profile = constraints.profileFile();
        if (profile == null) {
            return true;
        }
        String owner = arguments.strings().get(profile.ownerArgument());
        String repo = arguments.strings().get(profile.repoArgument());
        String path = arguments.strings().get(profile.pathArgument());
        return accountLogin != null && !accountLogin.isBlank() && accountLogin.equals(owner) && accountLogin.equals(repo)
            && profile.paths().contains(path) && arguments.strings().containsKey("branch") && !arguments.strings().get("branch").isBlank()
            && !arguments.trueBooleans().contains("allow_symlink_write");
    }


    /** {@code READ} 로 선언했는데 서버가 읽기 전용으로 표시하지 않았고 선언도 그것을 받아들이지 않아 닫는 도구의 이름이다. */
    public static List<String> lostReadMarks(ConnectorManifest manifest, JsonNode result) {
        List<String> names = new ArrayList<>();
        if (filtered(manifest)) {
            for (JsonNode tool : result.path("tools")) {
                if (lostReadMark(manifest, tool)) {
                    names.add(name(tool));
                }
            }
        }
        return names;
    }


    /** 선언했지만 서버의 목록에 없는 도구의 이름이다. */
    public static List<String> missing(ConnectorManifest manifest, JsonNode result) {
        if (!filtered(manifest)) {
            return List.of();
        }
        List<String> names = new ArrayList<>(manifest.tools().stream().map(ConnectorTool::name).toList());
        for (JsonNode tool : result.path("tools")) {
            names.remove(name(tool));
        }
        return names;
    }


    /** 도구를 선언한 플러그인인데 서버의 목록에 선언한 도구가 하나도 없는가. 선언하지 않은 도구를 묻고 여는 플러그인도 같다. */
    public static boolean lacksEveryDeclared(ConnectorManifest manifest, JsonNode result) {
        if (!ConnectorToolPolicies.declaresTools(manifest) || manifest.tools().isEmpty()) {
            return false;
        }
        for (JsonNode tool : result.path("tools")) {
            if (declared(manifest, name(tool))) {
                return false;
            }
        }
        return true;
    }


    /**
     * {@code relay_tools} 칸에 쓸 JSON 이다. {@code outputSchema} 를 빼고, 그래도 상한을 넘을 때만 선언한 도구로 줄인다. 상한 안이면 선언하지
     * 않은 도구도 남긴다. 목록 요청에 인증을 요구하는 서버에서, 뒤에 더한 선언이 다시 확인하지 않아도 보이게 하려는 것이다.
     *
     * @return 줄여도 상한을 넘으면 빈 값
     */
    public static Optional<String> stored(ConnectorManifest manifest, JsonNode initialize, JsonNode result) {
        ObjectNode tools = (ObjectNode)result.deepCopy();
        JsonNode accountLogin = tools.remove("account_login");
        ObjectNode snapshot = JSON.createObjectNode().put("v", 1);
        snapshot.set("initialize", initialize);
        snapshot.set("tools", tools);
        if (accountLogin != null && accountLogin.isString() && !accountLogin.asString().isBlank()) {
            snapshot.set("account_login", accountLogin);
        }
        if (filtered(manifest)) {
            dropOutputSchemas(tools);
            if (bytes(snapshot) > STORED_MAX_BYTES) {
                keep(tools, tool -> declared(manifest, name(tool)));
            }
        }
        return bytes(snapshot) > STORED_MAX_BYTES ? Optional.empty() : Optional.of(JSON.writeValueAsString(snapshot));
    }


    /**
     * 겹쳐 받은 두 목록에서 모두 열린 도구만 남긴다. {@code initialize} 는 저장된 것을 둔다. 도구를 거르지 않는 플러그인이나 저장된 목록이
     * 없으면 받은 것 그대로다.
     *
     * @param current 저장된 {@code relay_tools} 의 글. 없으면 null
     * @param received 받은 목록으로 만든 글
     */
    public static String agreed(ConnectorManifest manifest, String current, String received) {
        if (!filtered(manifest) || current == null) {
            return received;
        }
        JsonNode stored = JSON.readTree(current);
        ObjectNode kept = (ObjectNode)JSON.readTree(received);
        kept.set("initialize", stored.path("initialize"));
        keep((ObjectNode)kept.path("tools"), tool -> opens(manifest, tool) && callable(manifest, stored.path("tools"), name(tool)));
        if (stored.path("account_login").isString()) {
            kept.set("account_login", stored.path("account_login"));
        }
        return bytes(kept) > STORED_MAX_BYTES ? closed(received) : JSON.writeValueAsString(kept);
    }


    /**
     * 칸에 쓸 글에 새 표식을 넣는다. 도구가 열렸다 닫혀 내용이 처음으로 돌아와도 글이 달라, 그 사이 다른 요청이 쓴 것을 알 수 있다. 순번은
     * 해제하고 다시 연결하면 겹칠 수 있어 무작위 값을 쓴다.
     */
    public static String marked(String text) {
        return JSON.writeValueAsString(((ObjectNode)JSON.readTree(text)).put(MARK, UUID.randomUUID().toString()));
    }


    /** 표식을 뺀 내용이 같은가. 한쪽만 없으면 다르다. */
    public static boolean sameContent(String one, String other) {
        if (one == null || other == null) {
            return one == null && other == null;
        }
        ObjectNode left = (ObjectNode)JSON.readTree(one);
        ObjectNode right = (ObjectNode)JSON.readTree(other);
        left.remove(MARK);
        right.remove(MARK);
        return left.equals(right);
    }


    /** 도구를 모두 닫은 글이다. */
    private static String closed(String received) {
        ObjectNode closed = (ObjectNode)JSON.readTree(received);
        keep((ObjectNode)closed.path("tools"), tool -> false);
        return JSON.writeValueAsString(closed);
    }


    private static boolean declared(ConnectorManifest manifest, String name) {
        return ConnectorToolPolicies.find(manifest, name).isPresent();
    }


    /**
     * 읽기로 선언했는데 열 수 없는가. 서버의 읽기 표시가 참이면 연다. 읽기인지 쓰기인지 알리는 표시가 하나도 없으면 {@code unmarked_read} 를 적은
     * 도구만 연다. 표시가 하나라도 있거나 {@code annotations} 의 모양이 틀리면 선언으로 열지 않아, 쓰기로 표시된 도구가 읽기로 열리지 않는다.
     */
    private static boolean lostReadMark(ConnectorManifest manifest, JsonNode tool) {
        JsonNode annotations = tool.path("annotations");
        JsonNode mark = annotations.path("readOnlyHint");
        boolean marked = mark.isBoolean() && mark.asBoolean();
        boolean unmarked = annotations.isMissingNode() || annotations.isNull()
            || annotations.isObject() && BEHAVIOR_MARKS.stream().noneMatch(annotations::has);
        return ConnectorToolPolicies.find(manifest, name(tool)).filter(policy -> policy.risk() == ToolRisk.READ)
            .filter(policy -> !marked && !(policy.unmarkedRead() && unmarked)).isPresent();
    }


    private static String name(JsonNode tool) {
        return tool.path("name").isString() ? tool.get("name").asString() : null;
    }


    private static void keep(ObjectNode result, Predicate<JsonNode> kept) {
        ArrayNode tools = JSON.createArrayNode();
        for (JsonNode tool : result.path("tools")) {
            if (kept.test(tool)) {
                tools.add(tool);
            }
        }
        result.set("tools", tools);
    }


    private static void dropOutputSchemas(ObjectNode result) {
        for (JsonNode tool : result.path("tools")) {
            if (tool instanceof ObjectNode open) {
                open.remove("outputSchema");
            }
        }
    }


    private static int bytes(JsonNode node) {
        return JSON.writeValueAsString(node).getBytes(StandardCharsets.UTF_8).length;
    }
}
