package com.bifos.assistant.workspace.presentation;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.artifact.config.ArtifactVaultProperties;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.type.VaultOrigin;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultBodies;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.workspace.config.WorkspaceProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 작업 폴더의 파일을 「내 파일」 로 가져오는 API 를 실제 HTTP 로 확인한다(스펙 workspace REQ21, DECISION24, DECISION25, DECISION27).
 *
 * <p>가져온 행은 나온 대화가 없다. 그 행이 「내 파일」 목록, 찾기, 하나 열기, 내려받기, 지우기에서 깨지지 않는지 함께 본다.
 */
@BackendIntegrationTest
@OverrideProperties("assistant.sandbox-workspace.root=build/${fos.test.project:local}/test-workspace-import-${org.gradle.test.worker:0}")
class WorkspaceImportTest {

    private static final String JWT_SECRET = "test-secret-test-secret-test-secret-test-secret";

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatArtifactRepository rows;

    @Autowired
    LiveProperties<WorkspaceProperties> workspace;

    @Autowired
    ArtifactVaultProperties vaultProperties;

    @Autowired
    DataKeyService dataKeys;

    @Autowired
    PlatformTransactionManager transactions;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Long> made = new ArrayList<>();
    private AppUser mom;
    private AppUser dad;
    private Path momSpace;
    private Path dadSpace;


    @BeforeEach
    void setUp() throws Exception {
        Path root = Path.of(workspace.current().root()).toAbsolutePath();
        deleteTree(root);
        mom = member("import-mom-" + UUID.randomUUID());
        dad = member("import-dad-" + UUID.randomUUID());
        momSpace = Files.createDirectories(root.resolve("u" + mom.id()));
        dadSpace = Files.createDirectories(root.resolve("u" + dad.id()));
    }


    @AfterEach
    void tearDown() throws Exception {
        rows.deleteAll(rows.findAll().stream().filter(row -> made.contains(row.vaultUserId())).toList());
        deleteTree(Path.of(workspace.current().root()).toAbsolutePath());
        dataKeys.forgetCachedKeys();
    }


    @Test
    @DisplayName("작업 폴더의 CSV 를 가져오면 제목이 파일 이름이고 작업 폴더에서 가져옴으로 보이며 같은 바이트로 읽히고 원본은 남는다")
    void importsCsvIntoMyFiles() throws Exception {
        Path csv = Files.createDirectories(momSpace.resolve("가계부")).resolve("지출.csv");
        Files.writeString(csv, "날짜,금액\n12-01,3000\n");

        HttpResponse<byte[]> response = importFile(mom, "가계부/지출.csv");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        assertThat(body.get("title").asString()).isEqualTo("지출.csv");
        assertThat(body.get("kind").asString()).isEqualTo("TABLE");
        assertThat(body.get("already").asBoolean()).isFalse();
        long id = body.get("id").asLong();
        assertThat(Files.readString(csv)).isEqualTo("날짜,금액\n12-01,3000\n");
        JsonNode item = only(list(mom, ""), id);
        assertThat(item.get("fromWorkspace").asBoolean()).isTrue();
        assertThat(item.get("conversationId").isNull()).isTrue();
        assertThat(item.get("title").asString()).isEqualTo("지출.csv");
        HttpResponse<byte[]> one = get("/api/v1/artifact-vault/" + id, mom);
        assertThat(one.statusCode()).isEqualTo(200);
        assertThat(json.readTree(one.body()).get("fromWorkspace").asBoolean()).isTrue();
        HttpResponse<byte[]> download = get("/api/v1/artifact-vault/" + id + "/content?download=1", mom);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(Files.readAllBytes(csv));
        ChatArtifact row = rows.findById(id).orElseThrow();
        assertThat(row.conversationId()).isNull();
        assertThat(row.vaultOrigin()).isEqualTo(VaultOrigin.IMPORT_WORKSPACE);
    }


    @Test
    @DisplayName("같은 파일을 다시 가져오면 already 이고, 지운 뒤 다시 가져오면 새 줄이 생긴다")
    void reimportIsOneUntilDeleted() throws Exception {
        Files.writeString(momSpace.resolve("메모.md"), "# 장보기\n");
        long first = json.readTree(importFile(mom, "메모.md").body()).get("id").asLong();

        JsonNode again = json.readTree(importFile(mom, "메모.md").body());
        assertThat(again.get("already").asBoolean()).isTrue();
        assertThat(again.get("id").asLong()).isEqualTo(first);

        assertThat(delete("/api/v1/artifact-vault/" + first, mom).statusCode()).isEqualTo(204);
        JsonNode revived = json.readTree(importFile(mom, "메모.md").body());
        assertThat(revived.get("already").asBoolean()).isFalse();
        assertThat(revived.get("id").asLong()).isNotEqualTo(first);
        assertThat(ids(list(mom, ""))).containsExactly(revived.get("id").asLong());
    }


    @Test
    @DisplayName("다른 폴더의 같은 이름 파일은 제목 뒤에 번호가 붙고, 같은 파일을 고쳐 다시 가져오면 번호가 늘지 않는다")
    void numbersSameNamedImports() throws Exception {
        Files.writeString(Files.createDirectories(momSpace.resolve("a")).resolve("report.csv"), "a,1\n");
        Files.writeString(Files.createDirectories(momSpace.resolve("b")).resolve("report.csv"), "b,1\n");

        assertThat(title(importFile(mom, "a/report.csv"))).isEqualTo("report.csv");
        assertThat(title(importFile(mom, "b/report.csv"))).isEqualTo("report.csv 2");
        Files.writeString(momSpace.resolve("a/report.csv"), "a,2\n");
        assertThat(title(importFile(mom, "a/report.csv"))).isEqualTo("report.csv");
    }


    @Test
    @DisplayName("받지 않는 형식, 폴더, 링크, 읽을 수 없는 파일, 빈 파일, 25MiB 를 넘는 파일은 거절되고 아무것도 들어가지 않는다")
    void refusesWhatMyFilesDoesNotTake() throws Exception {
        Files.writeString(momSpace.resolve("run.sh"), "echo hi\n");
        Files.createDirectories(momSpace.resolve("folder.csv"));
        Files.writeString(momSpace.resolve("real.csv"), "a,b\n");
        Files.createSymbolicLink(momSpace.resolve("link.csv"), momSpace.resolve("real.csv"));
        Files.writeString(momSpace.resolve("shared.csv"), "a,b\n");
        Files.createLink(momSpace.resolve("hard.csv"), momSpace.resolve("shared.csv"));
        Files.createFile(momSpace.resolve("empty.csv"));
        Path big = momSpace.resolve("big.csv");
        try (var out = Files.newOutputStream(big)) {
            out.write(new byte[Math.toIntExact(vaultProperties.maxFileBytes() + 1)]);
        }

        assertError(importFile(mom, "run.sh"), 422, "ARTIFACT_VAULT_UNSUPPORTED");
        assertError(importFile(mom, "folder.csv"), 404, "WORKSPACE_ENTRY_NOT_FOUND");
        assertError(importFile(mom, "link.csv"), 404, "WORKSPACE_ENTRY_NOT_FOUND");
        assertError(importFile(mom, "hard.csv"), 404, "WORKSPACE_ENTRY_NOT_FOUND");
        assertError(importFile(mom, "missing.csv"), 404, "WORKSPACE_ENTRY_NOT_FOUND");
        assertError(importFile(mom, "empty.csv"), 422, "ARTIFACT_VAULT_UNSUPPORTED");
        assertError(importFile(mom, "big.csv"), 413, "WORKSPACE_IMPORT_TOO_LARGE");
        assertError(importFile(mom, ""), 400, "VALIDATION_FAILED");
        assertThat(ids(list(mom, ""))).isEmpty();
        assertThat(Files.exists(big)).isTrue();
    }


    @Test
    @DisplayName("경로가 500자를 넘는 파일은 보관 행의 경로 칸에 들어가지 않아 422 로 거절되고 목록에서도 가져올 수 없다")
    void refusesPathsLongerThanTheVaultColumn() throws Exception {
        // 한 폴더 이름은 255바이트까지라 영문으로 나눠 500자를 넘긴다.
        String folder = "a".repeat(200) + "/" + "b".repeat(200) + "/" + "c".repeat(100);
        Path deep = Files.createDirectories(momSpace.resolve(folder));
        Files.writeString(deep.resolve("long.csv"), "a,1\n");
        Files.writeString(deep.getParent().resolve("ok.csv"), "a,1\n");

        assertError(importFile(mom, folder + "/long.csv"), 422, "ARTIFACT_VAULT_UNSUPPORTED");
        assertThat(ids(list(mom, ""))).isEmpty();
        JsonNode listing = json.readTree(get("/api/v1/workspace/entries?path=" + encode(folder), mom).body());
        assertThat(listing.get("entries").get(0).get("importable").asBoolean()).isFalse();
        String shorter = folder.substring(0, folder.lastIndexOf('/'));
        JsonNode parent = json.readTree(get("/api/v1/workspace/entries?path=" + encode(shorter), mom).body());
        Map<String, Boolean> importable = new TreeMap<>();
        parent.get("entries")
            .forEach(entry -> importable.put(entry.get("name").asString(), entry.get("importable").asBoolean()));
        assertThat(importable).containsEntry("ok.csv", true);
        assertThat(importFile(mom, shorter + "/ok.csv").statusCode()).isEqualTo(200);
    }


    @Test
    @DisplayName("작업 폴더 목록은 비어 있지 않고 읽을 수 있는 받는 형식의 파일에만 importable 이 참이다")
    void marksImportableEntries() throws Exception {
        Files.writeString(momSpace.resolve("table.csv"), "a,b\n");
        Files.writeString(momSpace.resolve("run.sh"), "echo hi\n");
        Files.createFile(momSpace.resolve("empty.csv"));
        Files.createDirectories(momSpace.resolve("dir.csv"));
        Files.writeString(momSpace.resolve("shared.csv"), "a,b\n");
        Files.createLink(momSpace.resolve("hard.csv"), momSpace.resolve("shared.csv"));

        HttpResponse<byte[]> response = get("/api/v1/workspace/entries", mom);

        assertThat(response.statusCode()).isEqualTo(200);
        Map<String, Boolean> importable = new TreeMap<>();
        json.readTree(response.body()).get("entries")
            .forEach(entry -> importable.put(entry.get("name").asString(), entry.get("importable").asBoolean()));
        assertThat(importable).containsExactlyInAnyOrderEntriesOf(Map.of(
            "table.csv", true, "run.sh", false, "empty.csv", false, "dir.csv", false, "shared.csv", false,
            "hard.csv", false));
    }


    @Test
    @DisplayName("다른 사용자의 작업 폴더 파일은 경로를 어떻게 줘도 가져오지 못하고 남의 내 파일에도 생기지 않는다")
    void neverReadsAnotherUsersSpace() throws Exception {
        Files.writeString(dadSpace.resolve("비밀.csv"), "아빠,1\n");

        assertError(importFile(mom, "../u" + dad.id() + "/비밀.csv"), 400, "VALIDATION_FAILED");
        assertError(importFile(mom, "/u" + dad.id() + "/비밀.csv"), 400, "VALIDATION_FAILED");
        assertError(importFile(mom, "비밀.csv"), 404, "WORKSPACE_ENTRY_NOT_FOUND");

        assertThat(ids(list(mom, ""))).isEmpty();
        assertThat(ids(list(dad, ""))).isEmpty();
        Files.writeString(momSpace.resolve("비밀.csv"), "엄마,1\n");
        long id = json.readTree(importFile(mom, "비밀.csv").body()).get("id").asLong();
        assertThat(get("/api/v1/artifact-vault/" + id, dad).statusCode()).isEqualTo(404);
        assertThat(get("/api/v1/artifact-vault/" + id + "/content", dad).statusCode()).isEqualTo(404);
        assertThat(delete("/api/v1/artifact-vault/" + id, dad).statusCode()).isEqualTo(404);
        assertThat(ids(list(mom, ""))).containsExactly(id);
    }


    @Test
    @DisplayName("가져온 파일은 낱말과 종류로 찾히고, 대화로 거르면 빠지며, 대화를 지워도 남는다")
    void importedRowsWorkWithListFilters() throws Exception {
        Conversation trip = conversations.save(Conversation.startedBy(mom.id(), "여행 계획", null, Instant.now()));
        Files.writeString(momSpace.resolve("숙소.tsv"), "이름\t값\n");
        long id = json.readTree(importFile(mom, "숙소.tsv").body()).get("id").asLong();

        assertThat(ids(list(mom, "q=" + encode("숙소")))).containsExactly(id);
        assertThat(ids(list(mom, "kind=TABLE"))).containsExactly(id);
        assertThat(ids(list(mom, "kind=IMAGE"))).isEmpty();
        assertThat(ids(list(mom, "conversation=" + trip.publicId()))).isEmpty();
        new TransactionTemplate(transactions).executeWithoutResult(status -> rows.deleteAllOf(trip.id()));
        assertThat(rows.findById(id)).isPresent();
    }


    @Test
    @DisplayName("용량이 차면 새 파일은 409 로 거절되고 이미 가져온 같은 파일은 already 로 열린다")
    void respectsQuota() throws Exception {
        Files.writeString(momSpace.resolve("old.csv"), "a,1\n");
        Files.writeString(momSpace.resolve("new.csv"), "b,1\n");
        long id = json.readTree(importFile(mom, "old.csv").body()).get("id").asLong();
        rows.save(ChatArtifact.vaulted(
            null, "filler.csv", vaultProperties.userQuotaBytes(), mom.id(), null, null,
            ArtifactVaultBodies.sha256Hex(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8))));

        assertError(importFile(mom, "new.csv"), 409, "ARTIFACT_VAULT_FULL");
        JsonNode again = json.readTree(importFile(mom, "old.csv").body());
        assertThat(again.get("already").asBoolean()).isTrue();
        assertThat(again.get("id").asLong()).isEqualTo(id);
    }


    private void assertError(HttpResponse<byte[]> response, int status, String code) throws Exception {
        assertThat(response.statusCode()).as(new String(response.body(), StandardCharsets.UTF_8)).isEqualTo(status);
        assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }


    private String title(HttpResponse<byte[]> response) throws Exception {
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body()).get("title").asString();
    }


    private JsonNode list(AppUser user, String query) throws Exception {
        HttpResponse<byte[]> response = get("/api/v1/artifact-vault?" + query, user);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }


    private static JsonNode only(JsonNode page, long id) {
        for (JsonNode item : page.get("items")) {
            if (item.get("id").asLong() == id) {
                return item;
            }
        }
        throw new AssertionError("목록에 " + id + " 가 없다");
    }


    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(item.get("id").asLong()));
        return ids;
    }


    private HttpResponse<byte[]> importFile(AppUser user, String path) throws Exception {
        String body = json.writeValueAsString(Map.of("path", path));
        return client.send(
            request("/api/v1/workspace/import", user)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofByteArray());
    }


    private HttpResponse<byte[]> get(String target, AppUser user) throws Exception {
        return ChatResponseContract.checkBytes(client.send(request(target, user).GET().build(), HttpResponse.BodyHandlers.ofByteArray()));
    }


    private HttpResponse<byte[]> delete(String target, AppUser user) throws Exception {
        return ChatResponseContract.checkBytes(client.send(request(target, user).DELETE().build(), HttpResponse.BodyHandlers.ofByteArray()));
    }


    private HttpRequest.Builder request(String target, AppUser user) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + target))
            .header("Authorization", "Bearer " + jwt(user));
    }


    private AppUser member(String name) {
        String email = name + "@example.test";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        made.add(user.id());
        return user;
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


    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }


    private static void deleteTree(Path target) throws Exception {
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(target)) {
            for (Path each : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(each);
            }
        }
    }
}
