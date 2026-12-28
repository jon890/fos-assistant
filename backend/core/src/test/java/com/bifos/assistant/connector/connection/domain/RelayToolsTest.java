package com.bifos.assistant.connector.connection.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorCallConstraints;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 원격 도구 목록 거르기를 본다(docs/features/connectors/google-drive/design.md 의 「도구 목록 거르기」). */
class RelayToolsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path WORKBENCH = Path.of("../hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology/assistant.json");
    private static final ConnectorTool SEARCH = new ConnectorTool("search", "READ", "none", null, null);
    private static final ConnectorTool WRITE = new ConnectorTool("write", "WRITE", "none", null, null);


    @Test
    @DisplayName("금융 워크벤치가 선언한 도구는 조회와 쓰기 모두 목록에 남고 불리며, 선언하지 않은 도구만 빠진다")
    void workbenchKeepsEveryDeclaredTool() throws IOException {
        JsonNode declaration = JSON.readTree(Files.readString(WORKBENCH));
        List<ConnectorTool> declared = new ArrayList<>();
        ObjectNode result = result();
        for (var entry : declaration.path("tools").properties()) {
            String risk = entry.getValue().path("risk").asString();
            boolean read = "READ".equals(risk);
            declared.add(new ConnectorTool(entry.getKey(), risk, entry.getValue().path("approval").asString("none"), null, null));
            add(result, entry.getKey(), read);
        }
        add(result, "undeclared", true);
        ConnectorManifest manifest = manifest(declaration.path("default_tool_policy").asString(), declared);
        List<String> names = declared.stream().map(ConnectorTool::name).toList();
        JsonNode stored = JSON.readTree(RelayTools.stored(manifest, JSON.createObjectNode(), result).orElseThrow()).path("tools");

        RelayTools.show(manifest, result);

        assertThat(names).contains("get_connection", "record_trades", "submit_proposals");
        assertThat(result.path("tools").findValuesAsString("name")).containsExactlyElementsOf(names);
        assertThat(names).allMatch(name -> RelayTools.callable(manifest, stored, name));
        assertThat(RelayTools.callable(manifest, stored, "undeclared")).isFalse();
    }


    @Test
    @DisplayName("READ 로 선언한 도구는 읽기 표시가 참일 때만 열고, 표시가 없거나 거짓이거나 글자면 닫는다")
    void readToolsNeedTheReadMark() {
        ConnectorManifest manifest = manifest(null, List.of(SEARCH));
        ObjectNode unmarked = result();
        ((ArrayNode)unmarked.get("tools")).addObject().put("name", "search");
        ObjectNode text = result();
        ((ArrayNode)text.get("tools")).addObject().put("name", "search").putObject("annotations").put("readOnlyHint", "true");

        assertThat(RelayTools.callable(manifest, add(result(), "search", true), "search")).isTrue();
        assertThat(List.of(add(result(), "search", false), unmarked, text, result()))
            .noneMatch(listed -> RelayTools.callable(manifest, listed, "search"));
        assertThat(RelayTools.lostReadMarks(manifest, unmarked)).containsExactly("search");
    }


    @Test
    @DisplayName("저장할 목록은 outputSchema 를 빼고, 상한 안이면 선언하지 않은 도구를 남기며 넘으면 선언한 도구만 남기고 그래도 넘으면 빈 값이다")
    void storedListShrinksOnlyWhenTooLarge() {
        ConnectorManifest manifest = manifest(null, List.of(SEARCH, WRITE));
        ObjectNode result = add(add(result(), "search", false), "added", true);
        ((ObjectNode)result.path("tools").get(0)).putObject("outputSchema").put("description", "x".repeat(RelayTools.STORED_MAX_BYTES));

        assertThat(storedNames(manifest, result)).containsExactly("search", "added");
        // 바이트 수로 재는지 보려고 세 바이트 글자로 채운다.
        ((ObjectNode)result.path("tools").get(1)).put("description", "가".repeat(RelayTools.STORED_MAX_BYTES / 3));
        assertThat(storedNames(manifest, result)).containsExactly("search");
        assertThat(result.path("tools").get(0).has("outputSchema")).as("받은 목록은 고치지 않는다").isTrue();
        ((ObjectNode)result.path("tools").get(0)).put("description", "x".repeat(RelayTools.STORED_MAX_BYTES));
        assertThat(RelayTools.stored(manifest, JSON.createObjectNode(), result)).isEmpty();
    }


    @Test
    @DisplayName("겹친 두 목록은 모두 열린 도구와 저장된 initialize 만 남기고, 거르지 않는 플러그인이면 받은 것 그대로다")
    void overlappingListsKeepWhatBothOpen() {
        ConnectorManifest manifest = manifest(null, List.of(SEARCH, WRITE));
        String current = "{\"v\":1,\"initialize\":{\"protocolVersion\":\"current\"},\"tools\":"
            + add(add(result(), "search", false), "write", false) + "}";
        String received = RelayTools.stored(manifest, JSON.createObjectNode(), add(add(result(), "search", true), "write", false)).orElseThrow();

        JsonNode agreed = JSON.readTree(RelayTools.agreed(manifest, current, received));

        assertThat(agreed.path("tools").path("tools").findValuesAsString("name")).containsExactly("write");
        assertThat(agreed.path("initialize").path("protocolVersion").asString()).isEqualTo("current");
        assertThat(RelayTools.agreed(manifest, null, received)).isEqualTo(received);
        assertThat(RelayTools.agreed(manifest(ConnectorManifest.DEFAULT_TOOL_POLICY_ASK, List.of(SEARCH)), current, received)).isEqualTo(received);
    }


    @Test
    @DisplayName("표식은 쓸 때마다 달라지고 내용의 비교에는 들지 않으며, 상한을 채운 목록에 더해도 TEXT 칸에 들어간다")
    void markChangesTheTextButNotTheContent() {
        ConnectorManifest manifest = manifest(null, List.of(SEARCH));
        ObjectNode result = add(result(), "search", true);
        String small = RelayTools.stored(manifest, JSON.createObjectNode(), result).orElseThrow();
        int room = RelayTools.STORED_MAX_BYTES - small.getBytes(StandardCharsets.UTF_8).length - ",\"description\":\"\"".length();
        ((ObjectNode)result.path("tools").get(0)).put("description", "x".repeat(room));
        String full = RelayTools.stored(manifest, JSON.createObjectNode(), result).orElseThrow();
        assertThat(full.getBytes(StandardCharsets.UTF_8)).hasSize(RelayTools.STORED_MAX_BYTES);

        String once = RelayTools.marked(full);
        String twice = RelayTools.marked(once);

        assertThat(once).isNotEqualTo(full).isNotEqualTo(twice);
        assertThat(twice.getBytes(StandardCharsets.UTF_8)).hasSize(65_535);
        assertThat(RelayTools.sameContent(once, twice)).isTrue();
        assertThat(RelayTools.sameContent(once, small)).isFalse();
        assertThat(RelayTools.sameContent(null, once)).isFalse();
        assertThat(RelayTools.callable(manifest, JSON.readTree(twice).path("tools"), "search")).isTrue();
    }


    @Test
    @DisplayName("중계는 정한 enum 값만 받고 프로필 저장소의 README와 사용량 차트만 계정 확인 뒤 허용한다")
    void callConstraintsRejectUnlistedAndProfileWrites() {
        ConnectorCallConstraints constraints = new ConnectorCallConstraints(true,
            java.util.Map.of(), java.util.Map.of(), List.of(),
            List.of("owner", "repo", "path", "content", "message", "branch", "sha", "allow_symlink_write"),
            new ConnectorCallConstraints.ProfileFile("get_me", "login", "owner",
                "repo", "path", List.of("README.md", "agent-usage.svg")));
        ConnectorTool constrained = new ConnectorTool("create_or_update_file", "WRITE", "none", null, null, List.of(), null,
            java.util.Map.of(), null, null, null, false, false, false, false, List.of(), null, null, constraints);
        ConnectorManifest manifest = manifest(null, List.of(constrained));

        assertThat(RelayTools.argumentsAllowed(manifest, "create_or_update_file",
            args("sample-user", "sample-user", "README.md", "main"), "sample-user")).isTrue();
        assertThat(RelayTools.argumentsAllowed(manifest, "create_or_update_file",
            args("sample-user", "sample-user", "agent-usage.svg", "main"), "sample-user")).isTrue();
        assertThat(RelayTools.argumentsAllowed(manifest, "create_or_update_file",
            args("someone-else", "sample-user", "README.md", "main"), "sample-user")).isFalse();
        assertThat(RelayTools.argumentsAllowed(manifest, "create_or_update_file",
            args("sample-user", "sample-user", "./README.md", "main"), "sample-user")).isFalse();
        assertThat(RelayTools.argumentsAllowed(manifest, "create_or_update_file",
            args("sample-user", "sample-user", "../README.md", "main"), "sample-user")).isFalse();
        assertThat(RelayTools.argumentsAllowed(manifest, "create_or_update_file",
            new RelayCallArguments(true, java.util.Map.of("owner", "sample-user", "repo", "sample-user",
                "path", "README.md", "branch", "feature"), java.util.Set.of("owner", "repo", "path", "branch"), java.util.Set.of()),
            "sample-user")).isTrue();
        assertThat(RelayTools.argumentsAllowed(manifest, "create_or_update_file",
            args("sample-user", "sample-user", "README.md", "main"), null)).isFalse();
        assertThat(RelayTools.argumentsAllowed(manifest, "create_or_update_file",
            new RelayCallArguments(true, java.util.Map.of("owner", "sample-user", "repo", "sample-user", "path", "README.md", "branch", "main", "Branch", "feature"),
                java.util.Set.of("owner", "repo", "path", "branch", "Branch"), java.util.Set.of()),
            "sample-user")).isFalse();
        ConnectorCallConstraints labelConstraints = new ConnectorCallConstraints(true, java.util.Map.of("method", List.of("create", "update")),
            java.util.Map.of(), List.of(), List.of("method", "owner", "repo", "name", "new_name", "color", "description"), null);
        ConnectorTool label = new ConnectorTool("label_write", "WRITE", "none", null, null, List.of(), null,
            java.util.Map.of(), null, null, null, false, false, false, false, List.of(), null, null, labelConstraints);
        ConnectorManifest labels = manifest(null, List.of(label));
        assertThat(RelayTools.argumentsAllowed(labels, "label_write",
            new RelayCallArguments(true, java.util.Map.of("method", "create", "owner", "sample-user", "repo", "repo", "name", "bug"),
                java.util.Set.of("method", "owner", "repo", "name"), java.util.Set.of()), null)).isTrue();
        assertThat(RelayTools.argumentsAllowed(labels, "label_write",
            new RelayCallArguments(true, java.util.Map.of("method", "create", "name", "bug", "Method", "delete"),
                java.util.Set.of("method", "name", "Method"), java.util.Set.of()),
            null)).isFalse();
    }


    @Test
    @DisplayName("댓글 리뷰 생성은 event 생략을 허용하고 대기 리뷰 제출은 댓글 event 를 요구한다")
    void reviewConstraintsAllowPendingCreateButRequireCommentOnSubmit() {
        ConnectorCallConstraints constraints = new ConnectorCallConstraints(true, java.util.Map.of("method", List.of("create", "submit_pending")),
            java.util.Map.of("event", List.of("COMMENT")), List.of(new ConnectorCallConstraints.ConditionalValue("submit_pending", "event", List.of("COMMENT"))),
            List.of("method", "owner", "repo", "pullNumber", "body", "event", "commitID"), null);
        ConnectorTool constrained = new ConnectorTool("pull_request_review_write", "WRITE", "none", null, null, List.of(), null,
            java.util.Map.of(), null, null, null, false, false, false, false, List.of(), null, null, constraints);
        ConnectorManifest manifest = manifest(null, List.of(constrained));
        assertThat(RelayTools.argumentsAllowed(manifest, "pull_request_review_write",
            reviewArgs("create", null), null)).isTrue();
        assertThat(RelayTools.argumentsAllowed(manifest, "pull_request_review_write",
            reviewArgs("create", "COMMENT"), null)).isTrue();
        assertThat(RelayTools.argumentsAllowed(manifest, "pull_request_review_write",
            reviewArgs("create", "APPROVE"), null)).isFalse();
        assertThat(RelayTools.argumentsAllowed(manifest, "pull_request_review_write",
            reviewArgs("submit_pending", "COMMENT"), null)).isTrue();
        assertThat(RelayTools.argumentsAllowed(manifest, "pull_request_review_write",
            reviewArgs("submit_pending", null), null)).isFalse();
        assertThat(RelayTools.argumentsAllowed(manifest, "pull_request_review_write",
            reviewArgs("create", null, "Event", "COMMENT"), null)).isFalse();
        assertThat(RelayTools.argumentsAllowed(manifest, "pull_request_review_write",
            reviewArgs("create", "COMMENT", "Event", "APPROVE"), null)).isFalse();
        assertThat(RelayTools.argumentsAllowed(manifest, "pull_request_review_write",
            reviewArgs("create", "COMMENT", "Method", "submit_pending"), null)).isFalse();
        assertThat(RelayTools.argumentsAllowed(manifest, "pull_request_review_write",
            reviewArgs("create", "COMMENT", "Event", "COMMENT"), null)).isFalse();
    }


    private static RelayCallArguments args(String owner, String repo, String path, String branch) {
        java.util.Map<String, String> strings = java.util.Map.of("owner", owner, "repo", repo, "path", path, "branch", branch);
        return new RelayCallArguments(true, strings, strings.keySet(), java.util.Set.of());
    }


    private static RelayCallArguments reviewArgs(String method, String event) {
        java.util.Map<String, String> strings = new java.util.HashMap<>();
        strings.put("method", method);
        if (event != null) {
            strings.put("event", event);
        }
        return new RelayCallArguments(true, strings, strings.keySet(), java.util.Set.of());
    }


    private static RelayCallArguments reviewArgs(String method, String event, String alternateName, String alternateValue) {
        java.util.Map<String, String> strings = new java.util.HashMap<>();
        strings.put("method", method);
        if (event != null) {
            strings.put("event", event);
        }
        strings.put(alternateName, alternateValue);
        return new RelayCallArguments(true, strings, strings.keySet(), java.util.Set.of());
    }


    @Test
    @DisplayName("선언하지 않은 도구를 호출마다 묻는 플러그인의 목록은 거르지 않는다")
    void askPluginsAreNotFiltered() {
        ConnectorManifest manifest = manifest(ConnectorManifest.DEFAULT_TOOL_POLICY_ASK, List.of(SEARCH));
        ObjectNode result = add(add(result(), "search", false), "added", false);
        ((ObjectNode)result.path("tools").get(1)).putObject("outputSchema");
        JsonNode before = result.deepCopy();

        RelayTools.show(manifest, result);

        assertThat(result).isEqualTo(before);
        assertThat(RelayTools.callable(manifest, result(), "added")).isTrue();
    }


    private static List<String> storedNames(ConnectorManifest manifest, JsonNode result) {
        String stored = RelayTools.stored(manifest, JSON.createObjectNode(), result).orElseThrow();
        assertThat(stored.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(RelayTools.STORED_MAX_BYTES);
        assertThat(stored).doesNotContain("outputSchema");
        return JSON.readTree(stored).path("tools").path("tools").findValuesAsString("name");
    }


    private static ObjectNode result() {
        ObjectNode result = JSON.createObjectNode();
        result.putArray("tools");
        return result;
    }


    private static ObjectNode add(ObjectNode result, String name, boolean readOnly) {
        ((ArrayNode)result.get("tools")).addObject().put("name", name).putObject("annotations").put("readOnlyHint", readOnly);
        return result;
    }


    private static ConnectorManifest manifest(String defaultToolPolicy, List<ConnectorTool> tools) {
        return new ConnectorManifest("remote", "원격", "", List.of(), null, "remote", 2, tools, List.of(), null, false, false, null, null,
            null, null, null, defaultToolPolicy, null, null, List.of(), List.of(), null, null, false);
    }
}
