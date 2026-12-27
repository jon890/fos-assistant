package com.bifos.assistant.mcp;

import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultImports;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.chat.artifact.domain.type.VaultOrigin;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 {@code file_space_search} 가 요청자의 「내 파일」 만 찾아 링크를 주고, 본문을 주지 않는 것을 확인한다
 * (스펙 workspace REQ19, REQ20).
 *
 * <p>도구 호출은 이 검사의 profile 로 도는 아빠의 실행 루트로 서명한다(ADR-032). 에이전트는 아빠가 혼자 쓰는 비공개 에이전트이고,
 * 그룹 공개와 주인이 다른 경우는 검사 안에서 바꿨다 되돌린다.
 */
@BackendIntegrationTest
class McpFileSpaceSearchToolTest {
    private static final String PROFILE = "mcp-file-space-search";
    private static final String SECRET_BODY = "고양이 먹이는 아침 일곱 시";
    private static final Duration WAIT = Duration.ofSeconds(5);

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AgentTokenRepository tokenRows;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatArtifactRepository rows;

    @Autowired
    ArtifactVaultService vault;

    @Autowired
    ArtifactVaultImports imports;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    DataKeyService dataKeys;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private AppUser mom;
    private Agent agent;
    private Conversation dadChat;
    private Conversation momChat;
    private String token;
    private String root;


    @BeforeEach
    void setUp() {
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        tokenRows.deleteAll();
        dad = users.save(AppUser.of("search-dad-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.ADMIN));
        mom = users.save(AppUser.of("search-mom-" + UUID.randomUUID() + "@example.com", "엄마", 1L, UserRole.MEMBER));
        // 검사 클래스들이 H2 하나를 함께 써서 앞 검사가 만든 에이전트가 남는다. 남았으면 주인과 공개 범위를 이 검사의 것으로 되돌린다.
        agent = agents.findAll().stream()
            .filter(found -> PROFILE.equals(found.hermesProfile()))
            .findFirst()
            .orElseGet(() -> agents.save(Agent.of(
                PROFILE, "아빠의 비서", PROFILE, "http://runtime.test/p/" + PROFILE, CostMode.SUBSCRIPTION,
                CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id())));
        jdbc.update("UPDATE agent SET visibility = 'PRIVATE', owner_user_id = ? WHERE id = ?", dad.id(), agent.id());
        dadChat = conversations.save(Conversation.startedBy(dad.id(), "고양이 돌보기", agent.id(), Instant.now()));
        momChat = conversations.save(Conversation.startedBy(mom.id(), "엄마의 대화", agent.id(), Instant.now()));
        token = tokens.issue(PROFILE, "search").rawToken();
        root = McpCallSigner.newRoot();
        executions.save(AgentExecution.builder()
            .userId(dad.id())
            .agentId(agent.id())
            .conversationId(dadChat.id())
            .profileName(PROFILE)
            .hermesSessionId(root)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.parse("2026-12-08T00:00:00Z"))
            .build());
    }


    @AfterEach
    void tearDown() {
        List<Long> chats = List.of(dadChat.id(), momChat.id());
        List<Long> owners = List.of(dad.id(), mom.id());
        rows.deleteAll(rows.findAll().stream()
            // List.of 의 contains 는 null 을 받지 않는다. 가져온 행은 대화 번호가, 대화 결과물 행은 주인이 비어 있다.
            .filter(row -> row.conversationId() != null && chats.contains(row.conversationId())
                || row.vaultUserId() != null && owners.contains(row.vaultUserId()))
            .toList());
        dataKeys.forgetCachedKeys();
    }


    @Test
    @DisplayName("낱말로 찾으면 제목에 그 낱말이 든 요청자의 그림만 나오고, 링크가 내 파일의 그 파일을 가리키며 본문이 없다")
    void findsRequesterImageByWordWithLinkAndNoBody() throws Exception {
        long cat = keep(dad, dadChat, "cat.png", png(), "고양이 그림", "창가의 고양이");
        keep(dad, dadChat, "budget.csv", SECRET_BODY.getBytes(StandardCharsets.UTF_8), "11월 가계부", null);
        keep(mom, momChat, "mom-cat.png", png(), "엄마의 고양이", null);

        JsonNode result = search(json.createObjectNode().put("query", "고양이").put("kind", "image"));

        assertThat(isError(result)).as(text(result)).isFalse();
        JsonNode body = body(result);
        assertThat(body.path("files")).hasSize(1);
        JsonNode file = body.path("files").get(0);
        assertThat(file.path("title").asString()).isEqualTo("고양이 그림");
        assertThat(file.path("description").asString()).isEqualTo("창가의 고양이");
        assertThat(file.path("kind").asString()).isEqualTo("image");
        assertThat(file.path("conversation").asString()).isEqualTo("고양이 돌보기");
        assertThat(file.path("link").asString()).isEqualTo("/files?item=" + cat);
        assertThat(file.path("savedOn").asString()).matches("\\d{4}-\\d{2}-\\d{2}");
        assertThat(body.path("more").asBoolean()).isFalse();
        assertThat(text(result)).doesNotContain(SECRET_BODY, "엄마의 고양이");
    }


    @Test
    @DisplayName("대화 제목의 낱말로도 찾고 본문의 낱말로는 찾지 못한다. 제목 없는 파일은 파일 이름으로 보인다")
    void searchesConversationTitleNotBodyAndNamesUntitledFiles() throws Exception {
        keep(dad, dadChat, "notes.txt", SECRET_BODY.getBytes(StandardCharsets.UTF_8), null, null);

        JsonNode byChat = body(search(json.createObjectNode().put("query", "돌보기")));
        JsonNode byBody = body(search(json.createObjectNode().put("query", "일곱 시")));

        assertThat(byChat.path("files")).hasSize(1);
        assertThat(byChat.path("files").get(0).path("title").asString()).isEqualTo("notes.txt");
        assertThat(byBody.path("files")).isEmpty();
        assertThat(byBody.path("message").asString()).contains("없다고 답하고");
    }


    @Test
    @DisplayName("작업 폴더에서 가져와 대화가 없는 파일도 이름으로 찾히고 대화 칸은 비어 있다")
    void findsWorkspaceImportWithoutConversation() throws Exception {
        long imported = imports.importFromWorkspace(dad.id(), "가계부/고양이 사료.csv", "날짜,금액\n".getBytes(StandardCharsets.UTF_8))
            .item().id();

        JsonNode result = search(json.createObjectNode().put("query", "사료"));

        assertThat(isError(result)).as(text(result)).isFalse();
        JsonNode file = body(result).path("files").get(0);
        assertThat(body(result).path("files")).hasSize(1);
        assertThat(file.path("title").asString()).isEqualTo("고양이 사료.csv");
        assertThat(file.path("kind").asString()).isEqualTo("table");
        assertThat(file.path("conversation").isNull()).isTrue();
        assertThat(file.path("link").asString()).isEqualTo("/files?item=" + imported);
    }


    @Test
    @DisplayName("기간을 주면 그 날들에 넣은 파일만 나오고, from 이 to 보다 뒤면 인자 오류다")
    void filtersByDateRange() throws Exception {
        long old = keep(dad, dadChat, "old.csv", "a,b".getBytes(StandardCharsets.UTF_8), "지난 표", null);
        keep(dad, dadChat, "new.csv", "c,d".getBytes(StandardCharsets.UTF_8), "새 표", null);
        jdbc.update("UPDATE chat_artifact SET created_at = ? WHERE id = ?", Timestamp.from(Instant.parse("2026-10-05T03:00:00Z")), old);

        // 서비스 시간대(Asia/Seoul)의 10월 31일 23:59 는 들어가고 11월 1일 00:00 은 빠진다.
        long lastMinute = keep(dad, dadChat, "edge-in.csv", "e,f".getBytes(StandardCharsets.UTF_8), "마지막 날 표", null);
        long nextDay = keep(dad, dadChat, "edge-out.csv", "g,h".getBytes(StandardCharsets.UTF_8), "다음 날 표", null);
        jdbc.update("UPDATE chat_artifact SET created_at = ? WHERE id = ?", Timestamp.from(Instant.parse("2026-10-31T14:59:00Z")), lastMinute);
        jdbc.update("UPDATE chat_artifact SET created_at = ? WHERE id = ?", Timestamp.from(Instant.parse("2026-10-31T15:00:00Z")), nextDay);

        JsonNode october = body(search(json.createObjectNode().put("from", "2026-10-01").put("to", "2026-10-31")));
        JsonNode reversed = search(json.createObjectNode().put("from", "2026-10-31").put("to", "2026-10-01"));

        assertThat(october.path("files")).extracting(file -> file.path("title").asString())
            .containsExactlyInAnyOrder("지난 표", "마지막 날 표");
        assertThat(october.path("files")).extracting(file -> file.path("savedOn").asString())
            .containsExactlyInAnyOrder("2026-10-05", "2026-10-31");
        assertThat(McpInvalidParams.is(reversed)).isTrue();
    }


    @Test
    @DisplayName("그룹에 공개한 에이전트에서는 찾지 못하고 결과에 파일 없이 쓸 수 없다는 까닭이 온다")
    void refusesGroupAgent() throws Exception {
        keep(dad, dadChat, "cat.png", png(), "고양이 그림", null);
        jdbc.update("UPDATE agent SET visibility = 'GROUP' WHERE id = ?", agent.id());

        JsonNode result = search(json.createObjectNode().put("query", "고양이"));

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("NOT_ALLOWED", "찾을 수 없다").doesNotContain("고양이 그림", "/files?item=");
    }


    @Test
    @DisplayName("다른 사용자가 주인인 비공개 에이전트에서도 찾지 못한다")
    void refusesAgentOwnedBySomeoneElse() throws Exception {
        keep(mom, momChat, "mom-cat.png", png(), "엄마의 고양이", null);
        jdbc.update("UPDATE agent SET owner_user_id = ? WHERE id = ?", mom.id(), agent.id());

        JsonNode result = search(json.createObjectNode().put("query", "고양이"));

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("NOT_ALLOWED").doesNotContain("엄마의 고양이");
    }


    @Test
    @DisplayName("21개를 넣으면 최신 20개와 more 가 오고, 내 파일에서 지운 파일은 결과에 없다")
    void returnsNewestTwentyWithMoreAndSkipsDeleted() throws Exception {
        long first = keep(dad, dadChat, "note-0.txt", "0".getBytes(StandardCharsets.UTF_8), "메모 0", null);
        for (int i = 1; i <= 20; i++) {
            keep(dad, dadChat, "note-" + i + ".txt", String.valueOf(i).getBytes(StandardCharsets.UTF_8), "메모 " + i, null);
        }
        long removed = keep(dad, dadChat, "gone.txt", "gone".getBytes(StandardCharsets.UTF_8), "지운 메모", null);
        vault.delete(dad.id(), removed);

        JsonNode body = body(search(json.createObjectNode().put("query", "메모")));

        assertThat(body.path("files")).hasSize(20);
        assertThat(body.path("more").asBoolean()).isTrue();
        assertThat(body.path("files").get(0).path("title").asString()).isEqualTo("메모 20");
        assertThat(body.path("files")).extracting(file -> file.path("link").asString())
            .doesNotContain("/files?item=" + first, "/files?item=" + removed);
        assertThat(body.path("files")).extracting(file -> file.path("title").asString()).doesNotContain("지운 메모");
    }


    @Test
    @DisplayName("에이전트가 없는 실행에서는 찾지 못한다")
    void refusesRunWithoutAgent() throws Exception {
        keep(dad, dadChat, "cat.png", png(), "고양이 그림", null);
        jdbc.update("UPDATE agent_execution SET agent_id = NULL WHERE hermes_session_id = ?", root);

        JsonNode result = search(json.createObjectNode().put("query", "고양이"));

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("NOT_ALLOWED").doesNotContain("고양이 그림");
    }


    @Test
    @DisplayName("지운 에이전트의 실행에서는 찾지 못한다")
    void refusesDeletedAgent() throws Exception {
        keep(dad, dadChat, "cat.png", png(), "고양이 그림", null);
        jdbc.update("UPDATE agent SET deleted_at = ? WHERE id = ?", Timestamp.from(Instant.now()), agent.id());
        try {
            JsonNode result = search(json.createObjectNode().put("query", "고양이"));

            assertThat(isError(result)).isTrue();
            assertThat(text(result)).contains("NOT_ALLOWED");
        } finally {
            jdbc.update("UPDATE agent SET deleted_at = NULL WHERE id = ?", agent.id());
        }
    }


    @Test
    @DisplayName("대화가 없는 실행에서도 찾는다. 찾기는 대화에 묶이지 않는다")
    void searchesFromRunWithoutConversation() throws Exception {
        keep(dad, dadChat, "cat.png", png(), "고양이 그림", null);
        jdbc.update("UPDATE agent_execution SET conversation_id = NULL WHERE hermes_session_id = ?", root);

        JsonNode result = search(json.createObjectNode().put("query", "고양이"));

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(body(result).path("files")).hasSize(1);
    }


    @Test
    @DisplayName("모르는 인자와 받지 않는 종류는 인자 오류다")
    void rejectsUnknownArguments() throws Exception {
        assertThat(McpInvalidParams.is(search(json.createObjectNode().put("path", "/workspace/a.csv")))).isTrue();
        assertThat(McpInvalidParams.is(search(json.createObjectNode().put("kind", "file")))).isTrue();
        assertThat(McpInvalidParams.is(search(json.createObjectNode().put("from", "어제")))).isTrue();
        assertThat(McpInvalidParams.is(search(json.createObjectNode().put("query", "가".repeat(101))))).isTrue();
        assertThat(isError(search(json.createObjectNode().putNull("query").putNull("kind")))).isFalse();
    }


    private long keep(AppUser owner, Conversation chat, String path, byte[] bytes, String title, String description) {
        return vault.keep(owner.id(), chat.id(), null, VaultOrigin.PUT, path, bytes, title, description, WAIT).item().id();
    }


    private JsonNode search(ObjectNode arguments) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", "file_space_search").set("arguments", arguments);
        String signed = McpCallSigner.withContext(request.toString(), token, root);
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(signed))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        if (body.has("result")) {
            McpToolResultShape.assertCallToolResult("file_space_search", body.path("result"));
        }
        return body;
    }


    /** 바깥 글 감싸기 안의 JSON 본문이다. */
    private JsonNode body(JsonNode result) {
        String text = text(result);
        return json.readTree(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1));
    }


    private static boolean isError(JsonNode result) {
        return result.path("result").path("isError").asBoolean();
    }


    private static String text(JsonNode result) {
        return result.path("result").path("content").get(0).path("text").asString();
    }


    private static byte[] png() {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte)1);
        byte[] head = {(byte)0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(head, 0, bytes, 0, head.length);
        return bytes;
    }
}
