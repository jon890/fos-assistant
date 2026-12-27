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
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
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
 * 실제 HTTP 경계에서 {@code file_space_read} 가 요청자의 「내 파일」 하나의 글을 바깥 글로 감싸 주는 것을 확인한다(file-space-read 스펙
 * REQ1, REQ2, REQ3, REQ4, REQ5, REQ6).
 *
 * <p>도구 호출은 이 검사의 profile 로 도는 아빠의 실행 루트로 서명한다(ADR-032). 에이전트는 아빠가 혼자 쓰는 비공개 에이전트이고, 그룹 공개와
 * 주인이 다른 경우는 검사 안에서 바꿨다 되돌린다. 크기와 이어 읽기의 세부는 {@code McpFileSpaceReadPageTest} 가 본다.
 */
@BackendIntegrationTest
class McpFileSpaceReadToolTest {
    private static final String PROFILE = "mcp-file-space-read";
    private static final String CHILD_PROFILE = "mcp-file-space-read-child";
    private static final String BUDGET = "날짜,항목,금액\n2026-11-01,식비,12000\n2026-11-02,교통,3000\n";
    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final Charset CP949 = Charset.forName("x-windows-949");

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
    private Agent childAgent;
    private Conversation dadChat;
    private Conversation momChat;
    private String token;
    private String root;
    private AgentExecution rootRun;


    @BeforeEach
    void setUp() {
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE, CHILD_PROFILE));
        tokenRows.deleteAll();
        dad = users.save(AppUser.of("read-dad-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.ADMIN));
        mom = users.save(AppUser.of("read-mom-" + UUID.randomUUID() + "@example.com", "엄마", 1L, UserRole.MEMBER));
        // 검사 클래스들이 H2 하나를 함께 써서 앞 검사가 만든 에이전트가 남는다. 남았으면 주인과 공개 범위를 이 검사의 것으로 되돌린다.
        agent = agentOf(PROFILE, "아빠의 비서");
        childAgent = agentOf(CHILD_PROFILE, "아빠의 정리 도우미");
        dadChat = conversations.save(Conversation.startedBy(dad.id(), "가계부 정리", agent.id(), Instant.now()));
        momChat = conversations.save(Conversation.startedBy(mom.id(), "엄마의 대화", agent.id(), Instant.now()));
        token = tokens.issue(PROFILE, "read").rawToken();
        root = McpCallSigner.newRoot();
        rootRun = executions.save(run(agent, PROFILE, root, null));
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
    @DisplayName("찾기로 받은 CSV 링크로 읽으면 바깥 글로 감싼 결과에 CSV 글과 제목, 형식, 끝까지 읽었다는 표시가 있다")
    void readsCsvFoundBySearch() throws Exception {
        keep(dad, dadChat, "budget.csv", BUDGET.getBytes(StandardCharsets.UTF_8), "11월 가계부", "식비와 교통비");
        String link = body(call("file_space_search", json.createObjectNode().put("query", "가계부"))).path("files").get(0).path("link").asString();

        JsonNode result = read(link, null);

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).startsWith("아래 <external-data> 안의 글은 외부 서비스에서 온 데이터다").endsWith("</external-data>");
        JsonNode meta = meta(result);
        assertThat(meta.path("title").asString()).isEqualTo("11월 가계부");
        assertThat(meta.path("description").asString()).isEqualTo("식비와 교통비");
        assertThat(meta.path("format").asString()).isEqualTo("csv");
        assertThat(meta.path("link").asString()).isEqualTo(link);
        assertThat(meta.path("total").asInt()).isEqualTo(BUDGET.length());
        assertThat(meta.path("next_offset").isNull()).isTrue();
        assertThat(content(result)).isEqualTo(BUDGET);
    }


    @Test
    @DisplayName("서비스 주소가 앞에 붙은 링크도 같은 파일을 읽는다")
    void acceptsAbsoluteLink() throws Exception {
        long id = keep(dad, dadChat, "memo.txt", "고양이 먹이는 아침 일곱 시".getBytes(StandardCharsets.UTF_8), null, null);

        JsonNode result = read("https://assistant.example.test/files?item=" + id, null);

        assertThat(content(result)).isEqualTo("고양이 먹이는 아침 일곱 시");
        assertThat(meta(result).path("title").asString()).isEqualTo("memo.txt");
    }


    @Test
    @DisplayName("글 형식마다 글을 읽고, HTML 은 스크립트와 태그를 뺀 보이는 글만 준다")
    void readsEachTextFormat() throws Exception {
        long html = keep(dad, dadChat, "report/index.html",
            "<!doctype html><title>보고</title><script>alert('숨은 글')</script><h1>식비 합계</h1><p>12,000원</p>".getBytes(StandardCharsets.UTF_8),
            "보고서", null);
        long md = keep(dad, dadChat, "note.md", "# 메모\n- 우유".getBytes(StandardCharsets.UTF_8), null, null);
        long tsv = keep(dad, dadChat, "table.tsv", "이름\t나이\n철수\t9".getBytes(StandardCharsets.UTF_8), null, null);
        long css = keep(dad, dadChat, "style.css", "h1 { color: navy; }".getBytes(StandardCharsets.UTF_8), null, null);

        String htmlText = content(read("/files?item=" + html, null));

        assertThat(htmlText).contains("식비 합계", "12,000원").doesNotContain("<h1>", "숨은 글", "alert");
        assertThat(meta(read("/files?item=" + html, null)).path("format").asString()).isEqualTo("html");
        assertThat(content(read("/files?item=" + md, null))).isEqualTo("# 메모\n- 우유");
        assertThat(content(read("/files?item=" + tsv, null))).isEqualTo("이름\t나이\n철수\t9");
        assertThat(content(read("/files?item=" + css, null))).isEqualTo("h1 { color: navy; }");
    }


    @Test
    @DisplayName("한글 윈도우의 CP949 CSV 와 BOM 이 붙은 UTF-8 CSV 를 깨지지 않은 한글로 읽는다")
    void decodesCp949AndBom() throws Exception {
        long cp949 = keep(dad, dadChat, "bank.csv", "날짜,금액\r\n2026-11-03,45000\r\n".getBytes(CP949), "은행 내역", null);
        byte[] utf8 = "항목,금액\n식비,1000\n".getBytes(StandardCharsets.UTF_8);
        byte[] bom = new byte[utf8.length + 3];
        bom[0] = (byte)0xEF;
        bom[1] = (byte)0xBB;
        bom[2] = (byte)0xBF;
        System.arraycopy(utf8, 0, bom, 3, utf8.length);
        long withBom = keep(dad, dadChat, "bom.csv", bom, null, null);

        assertThat(content(read("/files?item=" + cp949, null))).isEqualTo("날짜,금액\n2026-11-03,45000\n");
        assertThat(content(read("/files?item=" + withBom, null))).isEqualTo("항목,금액\n식비,1000\n");
    }


    @Test
    @DisplayName("엑셀과 그림은 글 없이 읽지 못하는 형식이라는 까닭과 제목, 설명이 오고, 형식 표에 없는 옛 보관본도 같다")
    void refusesNonTextFormatsWithTitle() throws Exception {
        long xlsx = keep(dad, dadChat, "budget.xlsx", zip(), "엑셀 가계부", "월별 합계");
        long png = keep(dad, dadChat, "cat.png", png(), "고양이 그림", null);
        long old = keep(dad, dadChat, "old.txt", "옛 글".getBytes(StandardCharsets.UTF_8), null, null);
        jdbc.update("UPDATE chat_artifact SET path = 'old.svg' WHERE id = ?", old);

        JsonNode excel = read("/files?item=" + xlsx, null);
        JsonNode image = read("/files?item=" + png, null);
        JsonNode legacy = read("/files?item=" + old, null);

        assertThat(isError(excel)).isTrue();
        assertThat(text(excel)).contains("<external-data>", "UNSUPPORTED_FORMAT", "엑셀 가계부", "월별 합계", "\"format\":\"xlsx\"", "읽었다고 말하지 않는다");
        assertThat(text(image)).contains("UNSUPPORTED_FORMAT", "고양이 그림");
        assertThat(text(legacy)).contains("UNSUPPORTED_FORMAT", "old.svg").doesNotContain("옛 글", "NOT_FOUND");
    }


    @Test
    @DisplayName("지운 파일과 다른 사용자의 파일, 없는 번호는 모두 같은 찾지 못함이고 글이 없다")
    void hidesDeletedForeignAndMissing() throws Exception {
        long removed = keep(dad, dadChat, "gone.txt", "지운 글".getBytes(StandardCharsets.UTF_8), "지운 메모", null);
        vault.delete(dad.id(), removed);
        long moms = keep(mom, momChat, "mom.txt", "엄마의 비밀".getBytes(StandardCharsets.UTF_8), "엄마의 메모", null);

        JsonNode deleted = read("/files?item=" + removed, null);
        JsonNode foreign = read("/files?item=" + moms, null);
        JsonNode missing = read("/files?item=999999999", null);

        assertThat(List.of(deleted, foreign, missing)).allSatisfy(result -> {
            assertThat(isError(result)).isTrue();
            assertThat(text(result)).contains("<external-data>", "NOT_FOUND", "읽었다고 말하지 않는다")
                .doesNotContain("지운 글", "엄마의 비밀", "엄마의 메모", "지운 메모");
        });
        assertThat(status(deleted)).isEqualTo(status(foreign)).isEqualTo("NOT_FOUND");
    }


    @Test
    @DisplayName("긴 파일은 잘렸다는 표시와 전체 길이가 오고, next_offset 으로 다시 읽으면 빈틈없이 이어지며 그 사이에 지우면 찾지 못한다")
    void continuesFromNextOffsetUntilDeleted() throws Exception {
        StringBuilder csv = new StringBuilder();
        for (int i = 0; csv.length() < 90_000; i++) {
            csv.append("\"2026-11-").append(i % 28 + 1).append("\",\"식비\",\"").append(i * 137).append("원\"\n");
        }
        long id = keep(dad, dadChat, "long.csv", csv.toString().getBytes(StandardCharsets.UTF_8), "긴 가계부", null);

        JsonNode first = read("/files?item=" + id, null);
        JsonNode firstMeta = meta(first);
        int next = firstMeta.path("next_offset").asInt();
        JsonNode second = read("/files?item=" + id, next);

        assertThat(firstMeta.path("total").asInt()).isEqualTo(csv.length());
        assertThat(firstMeta.path("message").asString()).contains("잘렸다");
        assertThat(next).isEqualTo(firstMeta.path("returned").asInt()).isLessThanOrEqualTo(40_000);
        assertThat(csv.toString()).startsWith(content(first) + content(second));
        assertThat(meta(second).path("offset").asInt()).isEqualTo(next);

        vault.delete(dad.id(), id);
        assertThat(status(read("/files?item=" + id, meta(second).path("next_offset").asInt()))).isEqualTo("NOT_FOUND");
    }


    @Test
    @DisplayName("작업 폴더에서 가져와 대화가 없는 파일과 대화를 지운 파일도 읽는다")
    void readsImportedAndOrphanedFiles() throws Exception {
        long imported = imports.importFromWorkspace(dad.id(), "가계부/사료.csv", "날짜,금액\n12-01,9000\n".getBytes(StandardCharsets.UTF_8))
            .item().id();
        Conversation gone = conversations.save(Conversation.startedBy(dad.id(), "지울 대화", agent.id(), Instant.now()));
        long orphan = keep(dad, gone, "kept.txt", "대화가 지워져도 남은 글".getBytes(StandardCharsets.UTF_8), null, null);
        jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(Instant.now()), gone.id());

        assertThat(content(read("/files?item=" + imported, null))).isEqualTo("날짜,금액\n12-01,9000\n");
        assertThat(content(read("/files?item=" + orphan, null))).isEqualTo("대화가 지워져도 남은 글");
    }


    @Test
    @DisplayName("그룹 공개 에이전트, 주인이 다른 에이전트, 에이전트 없는 실행에서는 글 없이 쓸 수 없다는 까닭이 온다")
    void refusesAgentsNotOwnedAlone() throws Exception {
        long id = keep(dad, dadChat, "budget.csv", BUDGET.getBytes(StandardCharsets.UTF_8), "11월 가계부", null);
        String link = "/files?item=" + id;
        try {
            jdbc.update("UPDATE agent SET visibility = 'GROUP' WHERE id = ?", agent.id());
            assertRefused(read(link, null));
            jdbc.update("UPDATE agent SET visibility = 'PRIVATE', owner_user_id = ? WHERE id = ?", mom.id(), agent.id());
            assertRefused(read(link, null));
            jdbc.update("UPDATE agent SET owner_user_id = ? WHERE id = ?", dad.id(), agent.id());
            jdbc.update("UPDATE agent_execution SET agent_id = NULL WHERE hermes_session_id = ?", root);
            assertRefused(read(link, null));
        } finally {
            jdbc.update("UPDATE agent SET visibility = 'PRIVATE', owner_user_id = ? WHERE id = ?", dad.id(), agent.id());
        }
    }


    @Test
    @DisplayName("요청자 혼자 쓰는 에이전트에게 맡긴 실행은 읽고, 그룹 공개 에이전트에게 맡긴 실행은 글 없이 거절된다")
    void delegatedRunFollowsItsOwnAgent() throws Exception {
        long id = keep(dad, dadChat, "budget.csv", BUDGET.getBytes(StandardCharsets.UTF_8), "11월 가계부", null);
        String childRoot = McpCallSigner.newRoot();
        executions.save(run(childAgent, CHILD_PROFILE, childRoot, rootRun));
        String childToken = tokens.issue(CHILD_PROFILE, "read-child").rawToken();
        ObjectNode arguments = json.createObjectNode().put("link", "/files?item=" + id);

        JsonNode owned = call("file_space_read", arguments, childToken, childRoot);
        jdbc.update("UPDATE agent SET visibility = 'GROUP' WHERE id = ?", childAgent.id());
        JsonNode shared;
        try {
            shared = call("file_space_read", arguments, childToken, childRoot);
        } finally {
            jdbc.update("UPDATE agent SET visibility = 'PRIVATE' WHERE id = ?", childAgent.id());
        }

        assertThat(content(owned)).isEqualTo(BUDGET);
        assertRefused(shared);
    }


    @Test
    @DisplayName("링크 꼴이 아니면 찾기로 받으라는 결과이고, link 가 없거나 음수 offset, 모르는 칸은 인자 오류다")
    void rejectsInvalidLinksAndArguments() throws Exception {
        JsonNode notLink = read("/memory?item=3", null);

        assertThat(isError(notLink)).isTrue();
        assertThat(text(notLink)).contains("INVALID_LINK", "file_space_search");
        assertThat(status(read("/files?item=abc", null))).isEqualTo("INVALID_LINK");
        assertThat(McpInvalidParams.is(call("file_space_read", json.createObjectNode()))).isTrue();
        assertThat(McpInvalidParams.is(call("file_space_read", json.createObjectNode().put("link", "/files?item=1").put("offset", -1)))).isTrue();
        assertThat(McpInvalidParams.is(call("file_space_read", json.createObjectNode().put("link", "/files?item=1").put("path", "/workspace/a")))).isTrue();
        assertThat(isError(call("file_space_read", json.createObjectNode().put("link", "/files?item=1").putNull("offset")))).isTrue();
    }


    @Test
    @DisplayName("24MiB CP949 CSV 한 건을 읽어 첫 결과를 주고, 그때의 힙 최고 사용량을 남긴다")
    void readsLargeCp949Csv() throws Exception {
        byte[] line = "2026-11-01,식비,점심 김밥과 라면,12000\r\n".getBytes(CP949);
        byte[] big = new byte[24 * 1024 * 1024 / line.length * line.length];
        for (int at = 0; at < big.length; at += line.length) {
            System.arraycopy(line, 0, big, at, line.length);
        }
        long id = keep(dad, dadChat, "big.csv", big, "큰 가계부", null);
        System.gc();
        List<MemoryPoolMXBean> heap = ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> pool.getType() == MemoryType.HEAP).toList();
        long before = heap.stream().mapToLong(pool -> pool.getUsage().getUsed()).sum();
        heap.forEach(MemoryPoolMXBean::resetPeakUsage);

        JsonNode result = read("/files?item=" + id, null);

        long peak = heap.stream().mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
        // 측정값은 PR 본문에 남긴다(설계의 「읽기의 흐름」). 힙 최고 사용량은 GC 시점에 따라 흔들려 단언하지 않는다
        System.out.printf("file_space_read 24MiB CP949: heap before=%dMB peak=%dMB%n", before >> 20, peak >> 20);
        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(meta(result).path("total").asInt()).isEqualTo(big.length / line.length * "2026-11-01,식비,점심 김밥과 라면,12000\n".length());
        assertThat(content(result)).startsWith("2026-11-01,식비,점심 김밥과 라면,12000\n");
        // 가운데 자리에서 이어 읽어도 줄 끝에서 끊긴 다음 줄부터 온다
        JsonNode middle = read("/files?item=" + id, meta(result).path("total").asInt() / 2 / "2026-11-01,식비,점심 김밥과 라면,12000\n".length()
            * "2026-11-01,식비,점심 김밥과 라면,12000\n".length());
        assertThat(content(middle)).startsWith("2026-11-01,식비,점심 김밥과 라면,12000\n").endsWith("\n");
    }


    @Test
    @DisplayName("24MiB HTML 한 건도 보이는 글을 흐름으로 뽑아 첫 결과를 주고, 그때의 힙 최고 사용량을 남긴다")
    void readsLargeHtml() throws Exception {
        String block = "<div class=\"row\"><script>var hidden = 1;</script><p>식비 &amp; 교통 12,000원</p></div>\n";
        StringBuilder html = new StringBuilder("<!doctype html><title>큰 보고서</title>");
        while (html.length() * 2 < 24 * 1024 * 1024) {
            html.append(block);
        }
        long id = keep(dad, dadChat, "big/index.html", html.toString().getBytes(StandardCharsets.UTF_8), "큰 보고서", null);
        html.setLength(0);
        System.gc();
        List<MemoryPoolMXBean> heap = ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> pool.getType() == MemoryType.HEAP).toList();
        long before = heap.stream().mapToLong(pool -> pool.getUsage().getUsed()).sum();
        heap.forEach(MemoryPoolMXBean::resetPeakUsage);

        JsonNode result = read("/files?item=" + id, null);

        long peak = heap.stream().mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
        System.out.printf("file_space_read 24MiB HTML: heap before=%dMB peak=%dMB%n", before >> 20, peak >> 20);
        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(meta(result).path("format").asString()).isEqualTo("html");
        assertThat(content(result)).startsWith("큰 보고서 식비 & 교통 12,000원\n식비 & 교통 12,000원\n").doesNotContain("hidden", "<p>");
    }


    @Test
    @DisplayName("줄 길이가 다른 CSV 를 가운데 아무 자리에서 이어 읽어도 앞 결과와 빈틈없이 붙고 결과마다 줄 끝에서 끊긴다")
    void continuesVariedLinesFromAnyOffset() throws Exception {
        StringBuilder csv = new StringBuilder();
        for (int i = 0; csv.length() < 100_000; i++) {
            csv.append(i).append(",").append("메모".repeat(i % 7)).append(",\"").append(i * 13).append("\"\n");
        }
        long id = keep(dad, dadChat, "varied.csv", csv.toString().getBytes(StandardCharsets.UTF_8), null, null);

        int offset = 33_333;
        JsonNode middle = read("/files?item=" + id, offset);
        JsonNode next = read("/files?item=" + id, meta(middle).path("next_offset").asInt());

        assertThat(csv.substring(offset)).startsWith(content(middle) + content(next));
        assertThat(content(middle)).endsWith("\n");
        assertThat(meta(next).path("offset").asInt()).isEqualTo(offset + meta(middle).path("returned").asInt());
    }


    private void assertRefused(JsonNode result) {
        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("<external-data>", "NOT_ALLOWED", "읽을 수 없다").doesNotContain("식비", "11월 가계부");
    }


    private Agent agentOf(String profile, String name) {
        Agent found = agents.findAll().stream()
            .filter(existing -> profile.equals(existing.hermesProfile()))
            .findFirst()
            .orElseGet(() -> agents.save(Agent.of(
                profile, name, profile, "http://runtime.test/p/" + profile, CostMode.SUBSCRIPTION,
                CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id())));
        jdbc.update("UPDATE agent SET visibility = 'PRIVATE', owner_user_id = ?, deleted_at = NULL WHERE id = ?", dad.id(), found.id());
        return found;
    }


    private AgentExecution run(Agent runAgent, String profile, String session, AgentExecution parent) {
        return AgentExecution.builder()
            .userId(dad.id())
            .agentId(runAgent.id())
            .conversationId(dadChat.id())
            .parentExecutionId(parent == null ? null : parent.id())
            .rootExecutionId(parent == null ? null : parent.id())
            .profileName(profile)
            .hermesSessionId(session)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.parse("2026-12-09T00:00:00Z"))
            .build();
    }


    private long keep(AppUser owner, Conversation chat, String path, byte[] bytes, String title, String description) {
        return vault.keep(owner.id(), chat.id(), null, VaultOrigin.PUT, path, bytes, title, description, WAIT).item().id();
    }


    private JsonNode read(String link, Integer offset) throws Exception {
        ObjectNode arguments = json.createObjectNode().put("link", link);
        if (offset != null) {
            arguments.put("offset", offset);
        }
        return call("file_space_read", arguments);
    }


    private JsonNode call(String tool, ObjectNode arguments) throws Exception {
        return call(tool, arguments, token, root);
    }


    private JsonNode call(String tool, ObjectNode arguments, String rawToken, String session) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        String signed = McpCallSigner.withContext(request.toString(), rawToken, session);
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + rawToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(signed))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        if (body.has("result")) {
            McpToolResultShape.assertCallToolResult(tool, body.path("result"));
        }
        return body;
    }


    /** 바깥 글 감싸기 안의 JSON 본문이다. 찾기와 실패 결과에 쓴다. */
    private JsonNode body(JsonNode result) {
        String text = text(result);
        return json.readTree(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1));
    }


    private String status(JsonNode result) {
        return body(result).path("status").asString();
    }


    /** 읽기 성공 결과의 첫 줄 메타 JSON 이다. */
    private JsonNode meta(JsonNode result) {
        String inside = inside(result);
        return json.readTree(inside.substring(0, inside.indexOf("\n---\n")));
    }


    /** 읽기 성공 결과의 {@code ---} 줄 다음 파일 글이다. */
    private static String content(JsonNode result) {
        String inside = inside(result);
        return inside.substring(inside.indexOf("\n---\n") + "\n---\n".length());
    }


    private static String inside(JsonNode result) {
        String text = text(result);
        String open = "<external-data>\n";
        return text.substring(text.indexOf(open) + open.length(), text.lastIndexOf("\n</external-data>"));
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


    private static byte[] zip() {
        byte[] bytes = new byte[64];
        bytes[0] = 'P';
        bytes[1] = 'K';
        bytes[2] = 3;
        bytes[3] = 4;
        return bytes;
    }
}
