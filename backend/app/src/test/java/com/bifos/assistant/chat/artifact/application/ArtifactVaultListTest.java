package com.bifos.assistant.chat.artifact.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactKept;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultQuery;
import com.bifos.assistant.chat.artifact.config.ArtifactVaultProperties;
import com.bifos.assistant.chat.artifact.domain.type.VaultOrigin;
import com.bifos.assistant.chat.artifact.infra.ArtifactStore;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultMeta;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 「내 파일」 목록 API 를 확인한다(스펙 workspace REQ10~REQ14, REQ17).
 *
 * <p>쪽 나누기, 종류 거르기, 제목·설명·대화 제목 찾기, 대화로 거르기, 지운 대화, 용량 칸, 글 형식의 미리보기와 내려받기 이름을 본다.
 */
@BackendIntegrationTest
class ArtifactVaultListTest {

    private static final String JWT_SECRET = "test-secret-test-secret-test-secret-test-secret";
    private static final Instant NOW = Instant.parse("2026-11-20T06:00:00Z");

    @LocalServerPort
    int port;

    @Autowired
    ArtifactVaultService vault;

    @Autowired
    ArtifactStore store;

    @Autowired
    ChatArtifactRepository rows;

    @Autowired
    AppUserRepository users;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentService agentService;

    @Autowired
    DataKeyService dataKeys;

    @Autowired
    ArtifactVaultMeta metas;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Long> made = new ArrayList<>();
    private AppUser mom;
    private AppUser dad;
    private Conversation budget;
    private Conversation trip;


    @BeforeEach
    void setUp() {
        mom = member("list-mom-" + UUID.randomUUID());
        dad = member("list-dad-" + UUID.randomUUID());
        budget = conversation(dad, "가계부 정리");
        trip = conversation(dad, "제주 여행 계획");
    }


    @AfterEach
    void tearDown() {
        rows.deleteAll(rows.findAll().stream().filter(row -> made.contains(row.conversationId())).toList());
        made.forEach(store::deleteFolder);
        dataKeys.forgetCachedKeys();
    }


    @Test
    @DisplayName("이어서 읽으면 최신순으로 빠지거나 겹치는 줄 없이 모두 읽히고 마지막 쪽에는 다음 쪽이 없다")
    void pagesWithoutGapsOrOverlaps() throws Exception {
        List<Long> kept = new ArrayList<>();
        for (int index = 0; index < 5; index++) {
            kept.add(keep(budget, "note-" + index + ".txt", text("메모 " + index), null, null).item().id());
        }

        JsonNode first = list(dad, "limit=2");
        JsonNode second = list(dad, "limit=2&before=" + first.get("nextCursor").asLong());
        JsonNode third = list(dad, "limit=2&before=" + second.get("nextCursor").asLong());

        List<Long> read = new ArrayList<>();
        read.addAll(ids(first));
        read.addAll(ids(second));
        read.addAll(ids(third));
        assertThat(read).containsExactlyElementsOf(kept.reversed());
        assertThat(third.get("nextCursor").isNull()).isTrue();
    }


    @Test
    @DisplayName("표를 고르면 표만 남고 설명이나 대화 제목에만 든 낱말로도 찾으며 종류와 함께 적용한다")
    void filtersByKindAndText() throws Exception {
        Long described = keep(budget, "a.csv", text("가,나"), "지출 표", "제주 여행 경비를 모았다").item().id();
        Long inTrip = keep(trip, "b.xlsx", zip(64), "숙소 목록", null).item().id();
        Long image = keep(trip, "c.png", png(), "바다 사진", null).item().id();
        keep(budget, "d.txt", text("글"), "장보기", null);

        assertThat(ids(list(dad, "kind=TABLE"))).containsExactlyInAnyOrder(described, inTrip);
        assertThat(ids(list(dad, "q=" + encode("여행")))).containsExactlyInAnyOrder(described, inTrip, image);
        assertThat(ids(list(dad, "q=" + encode("여행") + "&kind=TABLE"))).containsExactlyInAnyOrder(described, inTrip);
        assertThat(ids(list(dad, "q=" + encode("B.XLSX")))).as("파일 이름은 대소문자를 가리지 않는다").containsExactly(inTrip);
        assertThat(ids(list(mom, "q=" + encode("여행")))).as("남의 파일은 찾지 않는다").isEmpty();
    }


    @Test
    @DisplayName("파일 탭은 옛 형식을 포함하고 사진을 빼며 검색어와 대화를 함께 적용한다")
    void filtersFilesIncludingLegacy() throws Exception {
        Long legacy = keep(budget, "report.txt", text("이전 파일"), null, null).item().id();
        jdbc.update("update chat_artifact set path = ? where id = ?", "report.bin", legacy);
        Long document = keep(budget, "report.md", text("보고서"), null, null).item().id();
        Long table = keep(budget, "table.csv", text("종류,개수"), null, null).item().id();
        Long photo = keep(budget, "report.png", png(), null, null).item().id();
        Long otherConversation = keep(trip, "report.txt", text("다른 대화"), null, null).item().id();

        assertThat(ids(list(dad, "kind=FILE"))).containsExactlyInAnyOrder(legacy, document, table, otherConversation);
        assertThat(ids(list(dad, "kind=IMAGE"))).containsExactly(photo);
        assertThat(ids(list(dad, "kind=FILE&q=report&conversation=" + budget.publicId())))
            .containsExactly(document, legacy);
    }


    @Test
    @DisplayName("대화로 거르면 그 대화의 파일만 남고 지운 대화의 파일은 대화 칸이 비며 그 제목으로 찾지 못한다")
    void filtersByConversationAndShowsDeleted() throws Exception {
        Long inBudget = keep(budget, "a.txt", text("가"), null, null).item().id();
        Long inTrip = keep(trip, "b.txt", text("나"), null, null).item().id();

        JsonNode filtered = list(dad, "conversation=" + budget.publicId());
        assertThat(ids(filtered)).containsExactly(inBudget);
        assertThat(filtered.get("items").get(0).get("conversationId").asString()).isEqualTo(budget.publicId().toString());
        assertThat(filtered.get("items").get(0).get("conversationTitle").asString()).isEqualTo("가계부 정리");
        assertThat(get("/api/v1/artifact-vault?conversation=" + budget.publicId(), mom).statusCode())
            .as("남의 대화로는 거르지 못한다")
            .isEqualTo(404);

        jdbc.update("update conversation set deleted_at = ? where id = ?", Timestamp.from(NOW), trip.id());

        JsonNode item = list(dad, "").get("items").get(0);
        assertThat(item.get("id").asLong()).isEqualTo(inTrip);
        assertThat(item.get("conversationId").isNull()).isTrue();
        assertThat(item.get("conversationTitle").isNull()).isTrue();
        assertThat(ids(list(dad, "q=" + encode("제주")))).isEmpty();
    }


    @Test
    @DisplayName("파일이 있는 에이전트만 고를 수 있고 고르면 그 에이전트가 만든 파일만 종류와 낱말, 대화와 함께 걸러진다")
    void filtersByAgentTogetherWithOtherConditions() throws Exception {
        Agent career = agent("나 커리어", dad, AgentVisibility.PRIVATE);
        Agent finance = agent("가 가계부", dad, AgentVisibility.PRIVATE);
        agent("파일 없는 비서", dad, AgentVisibility.PRIVATE);
        Long resume = madeBy(career, keep(budget, "resume.md", text("이력서"), "이력서", null));
        Long table = madeBy(career, keep(trip, "career.csv", text("회사,날짜"), "지원 표", null));
        Long photo = madeBy(career, keep(budget, "face.png", png(), "증명 사진", null));
        Long ledger = madeBy(finance, keep(budget, "ledger.csv", text("가,나"), "지출 표", null));
        Long unknown = keep(budget, "old.txt", text("옛 파일"), null, null).item().id();

        JsonNode all = list(dad, "");
        assertThat(ids(all)).containsExactly(unknown, ledger, photo, table, resume);
        assertThat(agentNames(all)).as("이름 순이고 파일이 없는 에이전트는 없다").containsExactly("가 가계부", "나 커리어");
        String key = "agent=" + encode(all.get("agents").get(1).get("key").asString());

        assertThat(ids(list(dad, key))).containsExactly(photo, table, resume);
        assertThat(ids(list(dad, key + "&kind=TABLE"))).containsExactly(table);
        assertThat(ids(list(dad, key + "&q=" + encode("이력")))).containsExactly(resume);
        assertThat(ids(list(dad, key + "&conversation=" + trip.publicId()))).containsExactly(table);
        JsonNode narrowed = list(dad, key + "&limit=2");
        assertThat(agentNames(narrowed)).as("다른 조건이 고를 에이전트를 줄이지 않는다").containsExactly("가 가계부", "나 커리어");
        assertThat(ids(list(dad, key + "&limit=2&before=" + narrowed.get("nextCursor").asLong()))).containsExactly(resume);
        assertThat(ids(list(mom, key))).as("남의 파일은 보이지 않는다").isEmpty();
        assertThat(list(mom, "").get("agents")).isEmpty();
    }


    @Test
    @DisplayName("에이전트를 지우면 파일은 남고 행까지 정리된 에이전트와 함께 이름 없는 지운 에이전트 하나로 고른다")
    void groupsDeletedAgentsWithoutName() throws Exception {
        Agent deleted = agent("지울 비서", dad, AgentVisibility.PRIVATE);
        Agent purged = agent("정리할 비서", dad, AgentVisibility.PRIVATE);
        Long first = madeBy(deleted, keep(budget, "a.txt", text("가"), null, null));
        Long second = madeBy(purged, keep(budget, "b.txt", text("나"), null, null));
        jdbc.update("update agent set deleted_at = ?, enabled = false where id = ?", Timestamp.from(NOW), deleted.id());
        agents.deleteById(purged.id());

        JsonNode all = list(dad, "");

        assertThat(ids(all)).containsExactly(second, first);
        assertThat(all.get("agents")).hasSize(1);
        assertThat(all.get("agents").get(0).get("name").isNull()).isTrue();
        assertThat(ids(list(dad, "agent=" + encode(all.get("agents").get(0).get("key").asString())))).containsExactly(second, first);
    }


    @Test
    @DisplayName("볼 수 없게 된 에이전트는 고를 것에도 응답에도 이름이 없고 그 파일은 전체에서만 보인다")
    void hidesUnreadableAgent() throws Exception {
        Agent shared = agent("엄마의 비밀 비서", mom, AgentVisibility.GROUP);
        Long file = madeBy(shared, keep(budget, "a.txt", text("가"), null, null));
        String key = "agent=" + encode(list(dad, "").get("agents").get(0).get("key").asString());
        assertThat(ids(list(dad, key))).containsExactly(file);

        jdbc.update("update agent set visibility = 'PRIVATE' where id = ?", shared.id());

        JsonNode all = list(dad, "");
        assertThat(ids(all)).containsExactly(file);
        assertThat(all.get("agents")).isEmpty();
        assertThat(all.toString()).doesNotContain("엄마의 비밀 비서");
        assertThat(ids(list(dad, key))).as("전에 받은 값으로도 고르지 못한다").isEmpty();
    }


    private Agent agent(String name, AppUser owner, AgentVisibility visibility) {
        String code = "vault-list-" + UUID.randomUUID();
        return agents.save(Agent.of(
            code, name, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            visibility, owner.id()));
    }


    private Long madeBy(Agent agent, ArtifactKept kept) {
        jdbc.update("update chat_artifact set agent_id = ? where id = ?", agent.id(), kept.item().id());
        return kept.item().id();
    }


    private static List<String> agentNames(JsonNode page) {
        List<String> names = new ArrayList<>();
        page.get("agents").forEach(agent -> names.add(agent.get("name").asString()));
        return names;
    }


    @Test
    @DisplayName("목록에 쓴 용량과 전체 용량이 있고 넣고 지우면 쓴 용량이 따라 바뀐다")
    void reportsUsage() throws Exception {
        long before = list(dad, "").get("usedBytes").asLong();
        ArtifactKept kept = keep(budget, "a.txt", text("12345"), null, null);

        JsonNode after = list(dad, "");
        assertThat(after.get("usedBytes").asLong()).isEqualTo(before + kept.item().byteSize());
        assertThat(after.get("quotaBytes").asLong()).isEqualTo(5L * 1024 * 1024 * 1024);
        assertThat(after.get("full").asBoolean()).isFalse();

        vault.delete(dad.id(), kept.item().id());
        assertThat(list(dad, "").get("usedBytes").asLong()).isEqualTo(before);
    }


    @Test
    @DisplayName("한꺼번에 지우면 내 파일만 사라지고 남의 번호와 없는 번호는 지운 것으로 응답한다")
    void deletesOnlyOwnedFilesAndReportsUsage() throws Exception {
        ArtifactKept first = keep(budget, "first.txt", text("처음"), null, null);
        ArtifactKept second = keep(budget, "second.txt", text("둘째"), null, null);
        ArtifactKept remaining = keep(trip, "remaining.txt", text("남겨 둔다"), null, null);
        Conversation other = conversation(mom, "다른 사용자의 대화");
        ArtifactKept foreign = keep(other, "foreign.txt", text("다른 사용자의 파일"), null, null);
        List<Long> requested = List.of(first.item().id(), foreign.item().id(), Long.MAX_VALUE, second.item().id());

        JsonNode result = bulkDelete(dad, requested);
        JsonNode retried = bulkDelete(dad, requested);

        assertThat(result).isEqualTo(retried);
        assertThat(numbers(result.get("deleted"))).containsExactlyElementsOf(requested);
        assertThat(numbers(result.get("failed"))).isEmpty();
        assertThat(result.get("usedBytes").asLong()).isEqualTo(remaining.item().byteSize());
        assertThat(result.get("quotaBytes")).isEqualTo(list(dad, "").get("quotaBytes"));
        assertThat(result.get("full").asBoolean()).isFalse();
        assertThat(ids(list(dad, ""))).containsExactly(remaining.item().id());
        assertThat(get("/api/v1/artifact-vault/" + foreign.item().id() + "/content", mom).statusCode()).isEqualTo(200);
    }


    @Test
    @DisplayName("번호 개수나 형식이 잘못되면 아무것도 지우지 않는다")
    void rejectsInvalidBulkDeleteBeforeDeleting() throws Exception {
        Long id = keep(budget, "own.txt", text("보호할 파일"), null, null).item().id();
        List<Long> tooMany = new ArrayList<>();
        tooMany.add(id);
        LongStream.range(Long.MAX_VALUE - 100, Long.MAX_VALUE).boxed().forEach(tooMany::add);

        assertInvalidBulkDelete(dad, json.writeValueAsString(Map.of("ids", List.of())));
        assertInvalidBulkDelete(dad, json.writeValueAsString(Map.of("ids", tooMany)));
        assertInvalidBulkDelete(dad, "{\"ids\":[" + id + ",null]}");
        assertInvalidBulkDelete(dad, "{\"ids\":[" + id + ".1]}");
        assertInvalidBulkDelete(dad, "{\"ids\":[\"" + id + "\"]}");
        assertThat(ids(list(dad, ""))).containsExactly(id);
    }


    @Test
    @DisplayName("번호를 1000개 보내도 서로 다른 번호가 100개면 한 번씩 처리한다")
    void countsDistinctBulkDeleteIds() throws Exception {
        Long id = keep(budget, "own.txt", text("지울 파일"), null, null).item().id();
        List<Long> distinct = new ArrayList<>();
        distinct.add(id);
        LongStream.range(Long.MAX_VALUE - 99, Long.MAX_VALUE).boxed().forEach(distinct::add);
        List<Long> requested = new ArrayList<>(distinct);
        requested.addAll(Collections.nCopies(900, id));

        JsonNode result = bulkDelete(dad, requested);

        assertThat(numbers(result.get("deleted"))).containsExactlyElementsOf(distinct);
        assertThat(numbers(result.get("failed"))).isEmpty();
        assertThat(ids(list(dad, ""))).isEmpty();
    }


    @Test
    @DisplayName("같은 번호만 담아도 배열이 1000개를 넘으면 파일을 지우지 않는다")
    void rejectsOversizedBulkDeleteArray() throws Exception {
        Long id = keep(budget, "own.txt", text("남길 파일"), null, null).item().id();
        List<Long> requested = Collections.nCopies(1001, id);

        assertInvalidBulkDelete(dad, json.writeValueAsString(Map.of("ids", requested)));
        assertThat(ids(list(dad, ""))).containsExactly(id);
    }


    @Test
    @DisplayName("중간 파일을 지울 때 DB 오류가 나도 앞뒤 파일은 지워지고 실패한 파일의 용량만 남는다")
    void continuesAfterOneDeleteFails() throws Exception {
        Long first = keep(budget, "first.txt", text("처음"), null, null).item().id();
        ArtifactKept blocked = keep(budget, "blocked.txt", text("실패할 파일"), null, null);
        Long last = keep(budget, "last.txt", text("마지막"), null, null).item().id();
        Long blockedId = blocked.item().id();
        jdbc.execute("alter table chat_artifact add constraint bulk_delete_failure check (id <> "
            + blockedId + " or deleted_at is null)");
        try {
            JsonNode result = bulkDelete(dad, List.of(first, blockedId, last));

            assertThat(numbers(result.get("deleted"))).containsExactly(first, last);
            assertThat(numbers(result.get("failed"))).containsExactly(blockedId);
            assertThat(result.get("usedBytes").asLong()).isEqualTo(blocked.item().byteSize());
            assertThat(ids(list(dad, ""))).containsExactly(blockedId);
        } finally {
            jdbc.execute("alter table chat_artifact drop constraint bulk_delete_failure");
        }
    }


    @Test
    @DisplayName("남은 용량이 파일 하나 상한보다 작아지면 가득 찼다고 알린다")
    void reportsFullWhenLessThanOneFileLeft() {
        keep(budget, "a.txt", text("1234567890"), null, null);
        long used = rows.sumVaultBytes(dad.id());
        ArtifactVaultQuery all = new ArtifactVaultQuery(null, null, null, null, null, 30);

        // 남은 용량이 상한과 같으면 아직 한 파일이 들어간다.
        assertThat(finder(used + 10, 10).page(dad.id(), all).full()).isFalse();
        assertThat(finder(used + 9, 10).page(dad.id(), all).full()).isTrue();
    }


    private ArtifactVaultFinder finder(long quotaBytes, long maxFileBytes) {
        return new ArtifactVaultFinder(
            rows, metas, conversations, new ArtifactVaultProperties(quotaBytes, maxFileBytes, 104_857_600L, 1_000, Duration.ofSeconds(60)), null, agentService);
    }


    @Test
    @DisplayName("보관본 하나를 번호로 읽고 남의 번호는 없는 번호와 같다")
    void readsOne() throws Exception {
        Long id = keep(budget, "a.md", text("# 제목"), "회의록", "11월 회의").item().id();

        HttpResponse<byte[]> response = get("/api/v1/artifact-vault/" + id, dad);
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode item = json.readTree(response.body());
        assertThat(item.get("title").asString()).isEqualTo("회의록");
        assertThat(item.get("conversationTitle").asString()).isEqualTo("가계부 정리");
        assertThat(get("/api/v1/artifact-vault/" + id, mom).statusCode()).isEqualTo(404);
    }


    @Test
    @DisplayName("CSV 는 화면에서 글로 열리고 내려받는 이름은 제목에 원래 확장자를 붙인 것이며 바이트가 같다")
    void servesTextInlineAndNamesDownloadByTitle() throws Exception {
        byte[] body = text("이름,값\n쌀,1");
        Long id = keep(budget, "out/data.csv", body, "11월/가계부", null).item().id();

        HttpResponse<byte[]> inline = get("/api/v1/artifact-vault/" + id + "/content", dad);
        assertThat(inline.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/plain");
        assertThat(inline.headers().firstValue("Content-Disposition").orElseThrow()).startsWith("inline");
        assertThat(inline.headers().firstValue("X-Content-Type-Options").orElseThrow()).isEqualTo("nosniff");

        HttpResponse<byte[]> download = get("/api/v1/artifact-vault/" + id + "/content?download=1", dad);
        assertThat(download.body()).isEqualTo(body);
        assertThat(download.headers().firstValue("Content-Disposition").orElseThrow())
            .startsWith("attachment")
            .contains(encode("11월_가계부.csv").replace("+", "%20"));
    }


    @Test
    @DisplayName("모르는 종류와 범위를 넘는 줄 수는 입력 오류다")
    void rejectsBadArguments() throws Exception {
        assertThat(get("/api/v1/artifact-vault?kind=VIDEO", dad).statusCode()).isEqualTo(400);
        assertThat(get("/api/v1/artifact-vault?limit=0", dad).statusCode()).isEqualTo(400);
        assertThat(get("/api/v1/artifact-vault?limit=101", dad).statusCode()).isEqualTo(400);
    }


    private ArtifactKept keep(Conversation conversation, String path, byte[] bytes, String title, String description) {
        return vault.keep(
            conversation.userId(), conversation.id(), null, VaultOrigin.PUT_WORKSPACE, path, bytes, title, description, null);
    }


    private JsonNode list(AppUser sender, String query) throws Exception {
        HttpResponse<byte[]> response = get("/api/v1/artifact-vault?" + query, sender);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }


    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(item.get("id").asLong()));
        return ids;
    }


    private static List<Long> numbers(JsonNode array) {
        List<Long> result = new ArrayList<>();
        array.forEach(number -> result.add(number.asLong()));
        return result;
    }


    private JsonNode bulkDelete(AppUser sender, List<Long> ids) throws Exception {
        HttpResponse<byte[]> response = postBulkDelete(sender, json.writeValueAsString(Map.of("ids", ids)));
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }


    private void assertInvalidBulkDelete(AppUser sender, String body) throws Exception {
        HttpResponse<byte[]> response = postBulkDelete(sender, body);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo("VALIDATION_FAILED");
    }


    private Conversation conversation(AppUser owner, String title) {
        Conversation saved = conversations.save(Conversation.startedBy(owner.id(), title, null, NOW));
        made.add(saved.id());
        return saved;
    }


    private static byte[] text(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }


    private static byte[] zip(int size) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte)'x');
        bytes[0] = 'P';
        bytes[1] = 'K';
        bytes[2] = 3;
        bytes[3] = 4;
        return bytes;
    }


    private static byte[] png() {
        return new byte[] {(byte)0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
    }


    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }


    private HttpResponse<byte[]> get(String path, AppUser sender) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + jwt(sender))
            .GET()
            .build();
        return ChatResponseContract.checkBytes(client.send(request, HttpResponse.BodyHandlers.ofByteArray()));
    }


    private HttpResponse<byte[]> postBulkDelete(AppUser sender, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/artifact-vault/bulk-delete"))
            .header("Authorization", "Bearer " + jwt(sender))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return ChatResponseContract.checkBytes(client.send(request, HttpResponse.BodyHandlers.ofByteArray()));
    }


    private AppUser member(String name) {
        String email = name + "@example.test";
        return users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
    }


    private String jwt(AppUser user) {
        Instant now = Instant.now();
        return Jwts.builder()
            .subject(user.email())
            .claim("name", user.displayName())
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plus(Duration.ofMinutes(10))))
            .signWith(Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8)))
            .compact();
    }
}
