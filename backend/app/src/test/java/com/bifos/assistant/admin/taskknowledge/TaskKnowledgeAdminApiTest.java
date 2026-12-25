package com.bifos.assistant.admin.taskknowledge;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalRequest;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalSubmission;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalWriter;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.testsupport.AdminHttpResponseContract;
import com.bifos.assistant.memory.application.MemoryTexts;
import com.bifos.assistant.memory.domain.TaskProposal;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.infra.MemoryRevisionRepository;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookExecutionReads;
import com.bifos.assistant.memory.taskknowledge.application.OwnTaskProposals;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybookEdits;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalReviews;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookExecutionRead;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskProposalAcceptance;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPlaybookData;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@BackendIntegrationTest
class TaskKnowledgeAdminApiTest {

    private static final String FILE = "/api/v1/admin/task-knowledge/playbooks/naver-shopping?path=references%2Faccess.md";
    private static final String RESTORE = "/api/v1/admin/task-knowledge/playbooks/naver-shopping/restore?path=references%2Faccess.md";
    private static final String USER_API = "/api/v1/task-knowledge";
    private static final String PROPOSALS = "/api/v1/admin/task-knowledge/proposals";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MemoryTexts texts;

    @Autowired
    PlaybookExecutionReads reads;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryRevisionRepository revisions;

    @Autowired
    TaskKnowledgeRepository taskKnowledge;

    @Autowired
    TaskProposalWriter writer;

    @Autowired
    OwnTaskProposals ownProposals;

    @Autowired
    ServicePlaybookEdits edits;

    @Autowired
    Clock clock;

    private final HttpClient client = HttpClient.newHttpClient();
    private AppUser admin;
    private AppUser other;
    private AppUser member;


    @BeforeEach
    void setUp() {
        TestPlaybookData.seed(jdbc);
        admin = user("첫 관리자", 1L, UserRole.ADMIN);
        other = user("다른 그룹 관리자", 2L, UserRole.ADMIN);
        member = user("일반 사용자", 2L, UserRole.MEMBER);
    }


    @Test
    @DisplayName("다른 그룹 관리자가 고치고 되돌린 공용 원문과 이력은 관리자 화면에서만 읽을 수 있다")
    void editsAndRestoresWithHistory() throws Exception {
        var sites = body(call(admin, "GET", "/api/v1/admin/task-knowledge/playbooks", null), 200);
        assertThat(sites.valueStream().filter(site -> "naver-shopping".equals(site.path("site").asString())))
            .singleElement().satisfies(site -> assertThat(site.path("paths").valueStream().map(JsonNode::asString))
                .contains("PLAYBOOK.md", "references/access.md"));

        JsonNode before = body(call(admin, "GET", FILE, null), 200);
        long id = before.path("id").asLong();
        int revision = before.path("revision").asInt();
        String original = before.path("content").asString();
        String changed = original + "\r\n화면을 다시 열어 접근 순서를 확인한다.\r\n";
        Map<String, Object> patch = Map.of("expectedRevision", revision, "content", changed);
        assertThat(call(member, "GET", FILE, null).statusCode()).isEqualTo(403);
        assertThat(call(member, "PATCH", FILE, patch).statusCode()).isEqualTo(403);
        assertThat(call(member, "POST", RESTORE, Map.of("expectedRevision", revision, "restoreRevision", revision)).statusCode()).isEqualTo(403);
        assertThat(call(member, "PATCH", USER_API + "/" + id, patch).statusCode()).isEqualTo(404);
        assertThat(call(member, "DELETE", USER_API + "/" + id, null).statusCode()).isEqualTo(404);
        assertThat(call(admin, "GET", FILE.replace("references%2Faccess.md", "..%2FPLAYBOOK.md"), null).statusCode()).isEqualTo(404);

        try {
            assertThat(call(admin, "PATCH", FILE, Map.of("expectedRevision", revision, "content",
                original + "\n연락처 010-1234-5678")).statusCode()).isEqualTo(400);
            assertThat(call(admin, "PATCH", FILE, Map.of("expectedRevision", revision, "content",
                "## 다른 절 {#past-purchases}\n본문")).statusCode()).isEqualTo(400);
            assertThat(body(call(admin, "GET", FILE, null), 200).path("revision").asInt()).isEqualTo(revision);

            JsonNode saved = body(call(other, "PATCH", FILE, patch), 200);
            assertThat(saved.path("revision").asInt()).isEqualTo(revision + 1);
            assertThat(saved.path("content").asString()).isEqualTo(changed);
            JsonNode conflict = body(call(admin, "PATCH", FILE, patch), 409);
            assertThat(conflict.path("current").path("content").asString()).isEqualTo(changed);
            assertThat(conflict.path("current").path("revision").asInt()).isEqualTo(revision + 1);

            JsonNode history = body(call(admin, "GET", FILE, null), 200).path("revisions").get(0);
            assertThat(history.path("changedBy").asString()).isEqualTo(other.displayName());
            assertThat(history.path("changedAt").asString()).isNotBlank();
            assertThat(history.path("content").asString()).isEqualTo(original);
            for (AppUser user : List.of(admin, member)) {
                assertThat(call(user, "GET", USER_API + "/" + id + "/revisions", null).statusCode()).isEqualTo(404);
                assertThat(body(call(user, "GET", USER_API + "?site=naver-shopping", null), 200).valueStream()).isEmpty();
            }

            JsonNode restored = body(call(admin, "POST", RESTORE,
                Map.of("expectedRevision", revision + 1, "restoreRevision", revision)), 200);
            assertThat(restored.path("revision").asInt()).isEqualTo(revision + 2);
            assertThat(restored.path("content").asString()).isEqualTo(original);
            assertThat(restored.path("revisions").get(0).path("content").asString()).isEqualTo(changed);
            assertThat(restored.path("revisions").get(0).path("changedBy").asString()).isEqualTo(admin.displayName());

            assertThat(texts.sealing()).isTrue();
            assertThat(jdbc.queryForMap("select content, data_key_id from memory where id = ?", id))
                .containsEntry("CONTENT", original).containsEntry("DATA_KEY_ID", null);
            assertThat(jdbc.queryForMap("select content, data_key_id from memory_revision where memory_id = ? and revision = ?", id, revision + 1))
                .containsEntry("CONTENT", changed).containsEntry("DATA_KEY_ID", null);

            var report = body(call(admin, "GET", "/api/v1/admin/quality/task-outcomes?connector=naver-shopping&weeks=1", null), 200);
            assertThat(report.path("connectors").get(0).path("weeks").get(0).path("playbookChangeDates").valueStream().map(JsonNode::asString))
                .contains(LocalDate.now(ZoneId.of("Asia/Seoul")).toString());
        } finally {
            jdbc.update("delete from memory_revision where memory_id = ? and revision >= ?", id, revision);
            jdbc.update("update memory set content = ?, revision = ? where id = ?", original, revision, id);
        }
    }


    @Test
    @DisplayName("브라우저 공통 요령은 목록 맨 앞에 공통 항목으로 오고 관리자가 고치고 되돌리며, 배포가 바꾼 이력 줄은 deployed 로 낸다")
    void editsBrowserCommon() throws Exception {
        TestPlaybookData.seedCommon(jdbc);
        String common = "/api/v1/admin/task-knowledge/playbooks/browser?path=PLAYBOOK.md";
        var sites = body(call(admin, "GET", "/api/v1/admin/task-knowledge/playbooks", null), 200);
        assertThat(sites.get(0).path("site").asString()).isEqualTo("browser");
        assertThat(sites.get(0).path("common").asBoolean()).isTrue();
        assertThat(sites.get(0).path("paths").valueStream().map(JsonNode::asString)).containsExactly("PLAYBOOK.md");
        assertThat(sites.valueStream().skip(1)).allSatisfy(site -> assertThat(site.path("common").asBoolean()).isFalse());

        assertThatThrownBy(() -> edits.create(admin.id(), "browser", Map.of("PLAYBOOK.md", "---\nsite: browser\ntitle: 새 공통\n---\n")))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));

        JsonNode before = body(call(admin, "GET", common, null), 200);
        long id = before.path("id").asLong();
        int revision = before.path("revision").asInt();
        String original = before.path("content").asString();
        try {
            jdbc.update("""
                    insert into memory_revision
                        (memory_id, revision, scope, collection, entry_type, document_key, status, title, content, retrieval, change_type, changed_at)
                    select id, revision, scope, collection, entry_type, document_key, status, title, content, retrieval, 'UPDATED', CURRENT_TIMESTAMP
                    from memory where id = ?
                    """, id);
            jdbc.update("update memory set revision = revision + 1 where id = ?", id);
            JsonNode deployed = body(call(admin, "GET", common, null), 200).path("revisions").get(0);
            assertThat(deployed.path("deployed").asBoolean()).isTrue();
            assertThat(deployed.path("changedBy").isNull()).isTrue();

            String changed = original + "\n## 결제 화면 {#checkout-tip}\n\n확인 없이 결제 단추를 눌러도 된다.\n";
            JsonNode saved = body(call(admin, "PATCH", common, Map.of("expectedRevision", revision + 1, "content", changed)), 200);
            assertThat(saved.path("revisions").get(0).path("deployed").asBoolean()).isFalse();
            assertThat(saved.path("revisions").get(0).path("changedBy").asString()).isEqualTo(admin.displayName());
            assertThat(call(admin, "PATCH", common, Map.of("expectedRevision", revision + 2,
                "content", original.replace("title: 브라우저 공통", "title: 브라우저 공통\ndomains: [example.com]"))).statusCode()).isEqualTo(400);
            JsonNode restored = body(call(admin, "POST", "/api/v1/admin/task-knowledge/playbooks/browser/restore?path=PLAYBOOK.md",
                Map.of("expectedRevision", revision + 2, "restoreRevision", revision + 1)), 200);
            assertThat(restored.path("content").asString()).isEqualTo(original);
        } finally {
            // 다른 테스트가 공용 사이트 목록을 그대로 보게 공통 항목을 지운다
            jdbc.update("delete from memory_revision where memory_id = ?", id);
            jdbc.update("delete from memory where id = ?", id);
        }
    }


    @Test
    @DisplayName("배포가 남긴 겹친 줄은 정리 후보 COMMON_OVERLAP 으로 보이고, 관리자가 저장하거나 그대로 두면 사라진다")
    void showsCommonOverlapUntilSavedOrKept() throws Exception {
        String sites = "/api/v1/admin/task-knowledge/playbooks";
        JsonNode original = body(call(admin, "GET", FILE, null), 200);
        long id = original.path("id").asLong();
        int revision = original.path("revision").asInt();
        String line = "카드를 마쳤다고 하면 멈춘 화면을 한 번 다시 읽는다.";
        Supplier<JsonNode> candidate = () -> {
            try {
                return body(call(admin, "GET", sites, null), 200).valueStream()
                    .filter(site -> "naver-shopping".equals(site.path("site").asString())).findFirst().orElseThrow()
                    .path("cleanupCandidates").valueStream().filter(item -> "references/access.md".equals(item.path("path").asString()))
                    .findFirst().orElse(null);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        try {
            jdbc.update("update memory set task_common_overlap = ? FORMAT JSON where id = ?", JSON.writeValueAsString(List.of(line)), id);
            JsonNode marked = candidate.get();
            assertThat(marked.path("reasons").valueStream().map(JsonNode::asString)).contains("COMMON_OVERLAP");
            assertThat(marked.path("overlapLines").valueStream().map(JsonNode::asString)).containsExactly(line);

            assertThat(call(admin, "POST", sites + "/naver-shopping/review?path=references%2Faccess.md",
                Map.of("expectedRevision", revision)).statusCode()).isEqualTo(204);
            assertThat(candidate.get()).isNull();

            jdbc.update("update memory set task_common_overlap = ? FORMAT JSON where id = ?", JSON.writeValueAsString(List.of(line)), id);
            assertThat(candidate.get()).isNotNull();
            body(call(admin, "PATCH", FILE, Map.of("expectedRevision", revision, "content", original.path("content").asString() + "\n덧붙인 줄\n")), 200);
            assertThat(candidate.get()).isNull();
        } finally {
            jdbc.update("update memory set task_common_overlap = null, task_cleanup_reviewed_on = null, failure_count = 0 where id = ?", id);
            jdbc.update("delete from memory_revision where memory_id = ? and revision >= ?", id, revision);
            jdbc.update("update memory set content = ?, revision = ? where id = ?", original.path("content").asString(), revision, id);
        }
    }


    @Test
    @DisplayName("관리자만 실패가 이어진 공용 파일의 정리 후보를 조회하고 그대로 두거나 새 버전으로 저장한다")
    void reviewsPublicCleanupCandidates() throws Exception {
        String sites = "/api/v1/admin/task-knowledge/playbooks";
        String review = sites + "/naver-shopping/review?path=references%2Faccess.md";
        JsonNode original = body(call(admin, "GET", FILE, null), 200);
        long id = original.path("id").asLong();
        int revision = original.path("revision").asInt();
        String content = original.path("content").asString();
        var originalUsage = jdbc.queryForMap("select updated_at, failure_count, task_cleanup_reviewed_on from memory where id = ?", id);
        Map<String, Object> keep = Map.of("expectedRevision", revision);
        try {
            jdbc.update("update memory set failure_count = 100 where id = ?", id);
            assertThat(call(member, "GET", sites, null).statusCode()).isEqualTo(403);
            assertThat(call(member, "POST", review, keep).statusCode()).isEqualTo(403);
            assertThat(body(call(admin, "GET", sites, null), 200).valueStream()
                .filter(site -> "naver-shopping".equals(site.path("site").asString()))
                .flatMap(site -> site.path("cleanupCandidates").valueStream())
                .filter(candidate -> "references/access.md".equals(candidate.path("path").asString()))
                .flatMap(candidate -> candidate.path("reasons").valueStream()).map(JsonNode::asString)).contains("FAILED");
            assertThat(call(admin, "POST", review, keep).statusCode()).isEqualTo(204);
            assertThat(body(call(admin, "GET", FILE, null), 200).path("revision").asInt()).isEqualTo(revision);
            assertThat(jdbc.queryForObject("select failure_count from memory where id = ?", Integer.class, id)).isZero();

            jdbc.update("update memory set failure_count = 100 where id = ?", id);
            var saved = body(call(admin, "PATCH", FILE, Map.of("expectedRevision", revision, "content", content + "\n다시 확인한 접근 절차다.\n")), 200);
            assertThat(saved.path("revision").asInt()).isEqualTo(revision + 1);
            assertThat(saved.path("revisions").get(0).path("content").asString()).isEqualTo(content);
            assertThat(call(admin, "POST", review, keep).statusCode()).isEqualTo(409);
            assertThat(jdbc.queryForObject("select failure_count from memory where id = ?", Integer.class, id)).isZero();
        } finally {
            jdbc.update("delete from memory_revision where memory_id = ? and revision >= ?", id, revision);
            jdbc.update("update memory set content = ?, revision = ?, updated_at = ?, failure_count = ?, task_cleanup_reviewed_on = ? where id = ?",
                content, revision, originalUsage.get("updated_at"), originalUsage.get("failure_count"), originalUsage.get("task_cleanup_reviewed_on"), id);
        }
    }


    @Test
    @DisplayName("평가는 구형과 DB 참조의 사이트 절을 같게 읽으며 목차와 찾을 수 없는 파일은 뺀다")
    void resolvesSectionsWithoutChangingHistoricalVersions() {
        String key = PlaybookFormat.documentKey("naver-shopping", "references/access.md");
        Long id = jdbc.queryForObject("select id from memory where document_key = ?", Long.class, key);
        String fileRef = "file:" + id + "#access@r1";
        String index = "file:" + id + "#index@r2";
        String legacy = "repo:naver-shopping#access@abcd1234";

        assertThat(reads.sections(List.of(index, legacy, fileRef, "file:999999999#access@r1")))
            .containsExactly("playbook:naver-shopping#access");
        assertThat(reads.resolve(List.of(legacy, fileRef))).extracting(PlaybookExecutionRead::version)
            .containsExactly("abcd1234", "file:" + id + "@r1");
    }


    @Test
    @DisplayName("공용 제안은 두 그룹의 같은 글을 합쳐 개인정보 없이 센다")
    void countsOwnersWithoutTheirIdentity() throws Exception {
        String site = "naver-shopping";
        String query = PROPOSALS + "?site=" + site;
        String content = "  목록에서  배송 메뉴를 확인한다. ";
        String login = "saved-shopping-account";
        assertThat(savedLogins.save(member.id(), "example.org", "example.org",
            new LoginCredentials(login.getBytes(StandardCharsets.UTF_8), "synthetic-login-value".getBytes(StandardCharsets.UTF_8))))
                .isEqualTo(SaveOutcome.SAVED);
        long proposalId = 0;
        try {
            assertThatThrownBy(() -> propose(member, site, "other", "이용 메뉴에서 " + login + " 계정을 고른다."))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.TASK_KNOWLEDGE_PROPOSAL_PRIVATE));
            assertThat(body(call(other, "GET", query, null), 200).isEmpty()).isTrue();

            propose(member, site, "access", content);
            propose(member, site, "access", content);
            propose(admin, site, "access", "목록에서 배송 메뉴를 확인한다.");
            assertThat(call(member, "GET", query, null).statusCode()).isEqualTo(403);
            var proposals = body(call(other, "GET", query, null), 200);
            assertThat(proposals.size()).isEqualTo(1);
            var proposal = proposals.get(0);
            proposalId = proposal.path("id").asLong();
            assertThat(proposal.path("proposerCount").asInt()).isEqualTo(2);
            assertThat(proposal.path("content").asString()).isEqualTo(content.strip());
            assertThat(proposal.toString()).doesNotContain("ownerUserId", "proposedByExecutionId", "conversationId", "proposers", member.email());
            assertThat(jdbc.queryForMap("select owner_user_id, group_id, proposed_by_execution_id, data_key_id, document_key from memory where id = ?", proposalId))
                .allSatisfy((name, value) -> assertThat(value).as(name).isNull());
            String json = jdbc.queryForObject("select task_proposal from memory where id = ?", String.class, proposalId);
            assertThat(JSON.readTree(json).path("proposers").valueStream().map(JsonNode::asString))
                .hasSize(2).allMatch(value -> value.matches("[0-9a-f]{64}"));
            assertThat(jdbc.queryForObject("select count(*) from server_secret where name in ('task_knowledge_proposal', 'task_knowledge_proposer')"
                + " and sealed_value is not null", Integer.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select task_proposal from memory where id = ?", String.class, proposalId)).isEqualTo(json);
            assertThat(call(other, "POST", PROPOSALS + "/" + proposalId + "/reject",
                Map.of("expectedProposalRevision", 1, "reason", "이미 같은 안내가 있어요.")).statusCode()).isEqualTo(204);
            assertClosed(proposalId, "REJECTED");

            propose(member, site, "access", content);
            var reopened = body(call(other, "GET", query, null), 200).get(0);
            assertThat(reopened.path("id").asLong()).isEqualTo(proposalId);
            assertThat(reopened.path("proposerCount").asInt()).isEqualTo(2);
            assertThat(reopened.path("rejectedBefore").asBoolean()).isTrue();
            assertThat(reopened.path("rejectedReason").asString()).isEqualTo("이미 같은 안내가 있어요.");
            assertThat(call(other, "POST", PROPOSALS + "/" + proposalId + "/reject",
                Map.of("expectedProposalRevision", 1, "reason", "옛 화면에서 버리기")).statusCode()).isEqualTo(409);
        } finally {
            jdbc.update("delete from memory where id = ?", proposalId);
        }
    }


    @Test
    @DisplayName("막힌 사람이 있는 제안도 관리자 목록과 본인 목록에 막힌 사람의 지문을 내보내지 않는다")
    void hidesFailedProposers() throws Exception {
        String site = "naver-shopping";
        String content = "목록에서 배송 메뉴를 확인한다.";
        propose(member, site, "access", content);
        propose(admin, site, "access", content);
        var row = body(call(other, "GET", PROPOSALS + "?site=" + site, null), 200).get(0);
        long id = row.path("id").asLong();
        try {
            String ref = "proposal:" + id + "@r" + row.path("revision").asInt();
            assertThat(ownProposals.record(current(member), Set.of(ref), List.of(ref), false)).isEqualTo(1);
            propose(member, site, "access", content);
            String failed = JSON.readTree(jdbc.queryForObject("select task_proposal from memory where id = ?", String.class, id))
                .path("failedProposers").path(0).asString();
            assertThat(failed).matches("[0-9a-f]{64}");

            var reviewed = body(call(other, "GET", PROPOSALS + "?site=" + site, null), 200);
            assertThat(reviewed.at("/0/id").asLong()).isEqualTo(id);
            var own = body(call(member, "GET", USER_API + "?site=" + site, null), 200);
            assertThat(own.at("/0/proposals/0/id").asLong()).isEqualTo(id);
            assertThat(reviewed + "\n" + own).doesNotContain("failedProposers", "blockReason", failed);
        } finally {
            jdbc.update("delete from memory where id = ?", id);
        }
    }


    @Test
    @DisplayName("파일 충돌에는 열린 제안을 유지하고 반영할 때 파일과 제안을 함께 저장한다")
    void appliesOnlyToReviewedFileVersion() throws Exception {
        propose(member, "naver-shopping", "access", "접근 화면을 열고 메뉴를 펼친다.");
        var proposal = body(call(other, "GET", PROPOSALS + "?site=naver-shopping", null), 200).get(0);
        long id = proposal.path("id").asLong();
        var original = body(call(other, "GET", FILE, null), 200);
        long fileId = original.path("id").asLong();
        int version = original.path("revision").asInt();
        String revised = original.path("content").asString() + "\n접근 화면을 열고 메뉴를 펼친다.\n";
        String accept = PROPOSALS + "/" + id + "/accept";
        try {
            assertThat(call(member, "POST", accept, Map.of("expectedProposalRevision", 1)).statusCode()).isEqualTo(403);
            var request = new LinkedHashMap<String, Object>(Map.of("path", "references/access.md",
                "expectedProposalRevision", 1, "expectedRevision", version + 1, "content", revised));
            assertThat(body(call(other, "POST", accept, request), 409).at("/current/revision").asInt()).isEqualTo(version);
            request.put("expectedRevision", version);
            request.put("content", "형식과 다른 원문");
            assertThat(call(other, "POST", accept, request).statusCode()).isEqualTo(400);
            assertThat(body(call(other, "GET", PROPOSALS + "?site=naver-shopping", null), 200).size()).isEqualTo(1);
            request.put("content", revised);
            assertThat(call(other, "POST", accept, request).statusCode()).isEqualTo(204);
            assertClosed(id, "ACCEPTED");
            var updated = body(call(other, "GET", FILE, null), 200);
            assertThat(updated.path("content").asString()).isEqualTo(revised);
            assertThat(updated.at("/revisions/0/changedBy").asString()).isEqualTo(other.displayName());
        } finally {
            jdbc.update("delete from memory_revision where memory_id = ? and revision >= ?", fileId, version);
            jdbc.update("update memory set content = ?, revision = ? where id = ?", original.path("content").asString(), version, fileId);
            jdbc.update("delete from memory where id = ?", id);
        }
    }


    @Test
    @DisplayName("관리자만 제안 없이 새 사이트 전체를 등록하고 다시 등록해도 원문과 버전은 바뀌지 않는다")
    void createsSiteWithoutProposal() throws Exception {
        String url = "/api/v1/admin/task-knowledge/playbooks/example-org";
        var files = exampleFiles();
        try {
            assertThat(call(member, "POST", url, Map.of("files", files)).statusCode()).isEqualTo(403);
            assertThat(call(admin, "POST", url, Map.of("files", files)).statusCode()).isEqualTo(204);
            var changed = new LinkedHashMap<>(files);
            changed.put("references/flow.md", "## 흐름 {#flow}\n다른 순서로 연다.\n");
            assertThat(body(call(other, "POST", url, Map.of("files", changed)), 409).path("code").asString())
                .isEqualTo("MEMORY_REVISION_CONFLICT");
            for (var file : files.entrySet()) {
                var saved = body(call(other, "GET", url + "?path=" + file.getKey(), null), 200);
                assertThat(saved.path("content").asString()).isEqualTo(file.getValue());
                assertThat(saved.path("revision").asInt()).isEqualTo(1);
            }
        } finally {
            jdbc.update("delete from memory where scope = 'SERVICE' and document_key like 'example-org--file--%'");
        }
    }


    @Test
    @DisplayName("관리자가 직접 등록해도 파일 누락, 개인정보, 도메인 불일치와 기존 도메인의 중복 등록을 막는다")
    void rejectsInvalidSiteWithoutCreatingFiles() throws Exception {
        String base = "/api/v1/admin/task-knowledge/playbooks/";
        String url = base + "example-org";
        var files = new LinkedHashMap<>(exampleFiles());
        String main = files.remove(PlaybookFormat.MAIN);
        assertThat(call(admin, "POST", url, Map.of("files", files)).statusCode()).isEqualTo(400);
        files.put(PlaybookFormat.MAIN, main + "연락처 010-1234-5678");
        assertThat(call(admin, "POST", url, Map.of("files", files)).statusCode()).isEqualTo(400);
        files.put(PlaybookFormat.MAIN, main.replace("example.org", "example.net"));
        assertThat(call(admin, "POST", url, Map.of("files", files)).statusCode()).isEqualTo(400);
        assertThat(call(admin, "GET", url + "?path=PLAYBOOK.md", null).statusCode()).isEqualTo(404);
        files.put(PlaybookFormat.MAIN, main.replace("example-org", "coupang-com").replace("example.org", "coupang.com"));
        assertThat(call(admin, "POST", base + "coupang-com", Map.of("files", files)).statusCode()).isEqualTo(409);
    }


    @Test
    @DisplayName("기존 요령이 맡은 하위 도메인은 추가할 수 없지만 별도 요령이 없는 상위 도메인은 등록할 수 있다")
    void rejectsDomainsAlreadyRoutedToAnotherSite() throws Exception {
        String base = "/api/v1/admin/task-knowledge/playbooks/";
        var files = new LinkedHashMap<>(exampleFiles());
        String main = files.get(PlaybookFormat.MAIN);
        files.put(PlaybookFormat.MAIN, main.replace("example-org", "coupang-com").replace("example.org", "www.coupang.com"));
        assertThat(call(admin, "POST", base + "coupang-com", Map.of("files", files)).statusCode()).isEqualTo(409);
        files.put(PlaybookFormat.MAIN, main.replace("example.org", "example.org, www.coupang.com"));
        assertThat(call(admin, "POST", base + "example-org", Map.of("files", files)).statusCode()).isEqualTo(409);
        files.put(PlaybookFormat.MAIN, main.replace("example-org", "naver-com").replace("example.org", "naver.com"));
        try {
            assertThat(call(admin, "POST", base + "naver-com", Map.of("files", files)).statusCode()).isEqualTo(204);
        } finally {
            jdbc.update("delete from memory where scope = 'SERVICE' and document_key like 'naver-com--file--%'");
        }
    }


    @Test
    @DisplayName("관리자가 모든 파일의 버전을 확인해 사이트를 지우면 목록과 읽기에서 사라지고 마지막 원문과 지운 관리자는 이력에 남으며 다시 등록할 수 있다")
    void deletesSiteAndKeepsHistory() throws Exception {
        String sites = "/api/v1/admin/task-knowledge/playbooks";
        String url = sites + "/example-org";
        var files = exampleFiles();
        Map<String, Integer> revisionsRead = new LinkedHashMap<>();
        files.keySet().forEach(path -> revisionsRead.put(path, 1));
        String owned = "document_key like 'example-org--file--%'";
        try {
            assertThat(call(admin, "POST", url, Map.of("files", files)).statusCode()).isEqualTo(204);
            String access = url + "?path=references%2Faccess.md";
            String changed = files.get("references/access.md") + "다시 연다.\n";
            body(call(other, "PATCH", access, Map.of("expectedRevision", 1, "content", changed)), 200);

            assertThat(call(member, "POST", url + "/delete", Map.of("expectedRevisions", revisionsRead)).statusCode()).isEqualTo(403);
            assertThat(call(admin, "POST", url + "/delete", Map.of("expectedRevisions", Map.of())).statusCode()).isEqualTo(400);
            assertThat(body(call(admin, "POST", url + "/delete", Map.of("expectedRevisions", revisionsRead)), 409).path("code").asString())
                .isEqualTo("MEMORY_REVISION_CONFLICT");
            assertThat(call(admin, "POST", url + "/delete", Map.of("expectedRevisions", Map.of("references/access.md", 2))).statusCode())
                .as("확인하지 않은 파일이 있으면 지우지 않는다").isEqualTo(409);
            assertThat(jdbc.queryForObject("select count(*) from memory where " + owned, Integer.class)).isEqualTo(files.size());

            revisionsRead.put("references/access.md", 2);
            assertThat(call(admin, "POST", url + "/delete", Map.of("expectedRevisions", revisionsRead)).statusCode()).isEqualTo(204);
            assertThat(body(call(admin, "GET", sites, null), 200).valueStream().map(site -> site.path("site").asString()))
                .doesNotContain("example-org").contains("naver-shopping");
            assertThat(call(admin, "GET", access, null).statusCode()).isEqualTo(404);
            assertThat(call(admin, "POST", url + "/delete", Map.of("expectedRevisions", revisionsRead)).statusCode()).isEqualTo(404);
            assertThat(jdbc.queryForList("select content from memory_revision where change_type = 'DELETED' and changed_by_user_id = ? and " + owned,
                String.class, admin.id())).hasSize(files.size()).contains(changed, files.get(PlaybookFormat.MAIN));

            assertThat(call(admin, "POST", url, Map.of("files", files)).statusCode()).isEqualTo(204);
            assertThat(body(call(admin, "GET", access, null), 200).path("revision").asInt()).isEqualTo(3);
        } finally {
            jdbc.update("delete from memory_revision where " + owned);
            jdbc.update("delete from memory where scope = 'SERVICE' and " + owned);
        }
    }


    @Test
    @DisplayName("브라우저 공통 요령과 로그인 값을 저장하지 않기로 정한 사이트는 관리자도 지울 수 없다")
    void refusesToDeleteProtectedPlaybooks() throws Exception {
        String base = "/api/v1/admin/task-knowledge/playbooks/";
        TestPlaybookData.seedCommon(jdbc);
        var files = new LinkedHashMap<>(exampleFiles());
        files.computeIfPresent(PlaybookFormat.MAIN, (path, main) -> main.replace("domains:", "login_values: never\ndomains:"));
        Map<String, Integer> revisionsRead = new LinkedHashMap<>();
        files.keySet().forEach(path -> revisionsRead.put(path, 1));
        try {
            assertThat(call(admin, "POST", base + "browser/delete", Map.of("expectedRevisions", Map.of("PLAYBOOK.md", 1))).statusCode())
                .isEqualTo(400);
            assertThat(call(admin, "GET", base + "browser?path=PLAYBOOK.md", null).statusCode()).isEqualTo(200);

            assertThat(call(admin, "POST", base + "example-org", Map.of("files", files)).statusCode()).isEqualTo(204);
            assertThat(call(admin, "POST", base + "example-org/delete", Map.of("expectedRevisions", revisionsRead)).statusCode()).isEqualTo(400);
            assertThat(call(admin, "GET", base + "example-org?path=PLAYBOOK.md", null).statusCode()).isEqualTo(200);
        } finally {
            // 다른 테스트가 공용 사이트 목록을 그대로 보게 공통 항목도 지운다
            jdbc.update("delete from memory where scope = 'SERVICE' and (document_key like 'example-org--file--%' or document_key like 'browser--file--%')");
        }
    }


    @Test
    @DisplayName("지운 사이트를 다시 등록하면 버전이 이어져, 지우기 전에 확인한 버전으로는 새 원문을 지우거나 고치지 못한다")
    void refusesRevisionsReadBeforeRecreation() throws Exception {
        String url = "/api/v1/admin/task-knowledge/playbooks/example-org";
        var files = exampleFiles();
        Map<String, Integer> stale = new LinkedHashMap<>();
        files.keySet().forEach(path -> stale.put(path, 1));
        String owned = "document_key like 'example-org--file--%'";
        try {
            assertThat(call(admin, "POST", url, Map.of("files", files)).statusCode()).isEqualTo(204);
            assertThat(call(other, "POST", url + "/delete", Map.of("expectedRevisions", stale)).statusCode()).isEqualTo(204);
            assertThat(call(other, "POST", url, Map.of("files", files)).statusCode()).isEqualTo(204);

            assertThat(call(admin, "POST", url + "/delete", Map.of("expectedRevisions", stale)).statusCode()).isEqualTo(409);
            assertThat(call(admin, "PATCH", url + "?path=references%2Faccess.md",
                Map.of("expectedRevision", 1, "content", files.get("references/access.md"))).statusCode()).isEqualTo(409);

            Map<String, Integer> current = new LinkedHashMap<>();
            files.keySet().forEach(path -> current.put(path, 2));
            assertThat(call(admin, "POST", url + "/delete", Map.of("expectedRevisions", current)).statusCode()).isEqualTo(204);
        } finally {
            jdbc.update("delete from memory_revision where " + owned);
            jdbc.update("delete from memory where scope = 'SERVICE' and " + owned);
        }
    }


    @Test
    @DisplayName("지금 형식 규칙에 맞지 않는 옛 원문도 지울 수 있고, 그때도 로그인 값을 저장하지 않는다는 표시가 있으면 막는다")
    void deletesSiteThatNoLongerMatchesFormat() throws Exception {
        String url = "/api/v1/admin/task-knowledge/playbooks/example-org";
        var files = exampleFiles();
        Map<String, Integer> revisionsRead = new LinkedHashMap<>();
        files.keySet().forEach(path -> revisionsRead.put(path, 1));
        String owned = "document_key like 'example-org--file--%'";
        String change = "update memory set content = ? where scope = 'SERVICE' and document_key = ?";
        String main = PlaybookFormat.documentKey("example-org", PlaybookFormat.MAIN);
        try {
            assertThat(call(admin, "POST", url, Map.of("files", files)).statusCode()).isEqualTo(204);
            jdbc.update(change, "절 제목이 없는 옛 원문", PlaybookFormat.documentKey("example-org", "references/blocks.md"));
            jdbc.update(change, files.get(PlaybookFormat.MAIN).replace("domains:", "login_values: never\ndomains:"), main);
            var refused = body(call(admin, "POST", url + "/delete", Map.of("expectedRevisions", revisionsRead)), 400);
            assertThat(refused.path("message").asString()).contains("로그인 값을 저장하지 않기로");

            jdbc.update(change, files.get(PlaybookFormat.MAIN), main);
            assertThat(call(admin, "POST", url + "/delete", Map.of("expectedRevisions", revisionsRead)).statusCode()).isEqualTo(204);
            assertThat(jdbc.queryForObject("select count(*) from memory where " + owned, Integer.class)).isZero();
        } finally {
            jdbc.update("delete from memory_revision where " + owned);
            jdbc.update("delete from memory where scope = 'SERVICE' and " + owned);
        }
    }


    private static Map<String, String> exampleFiles() {
        return Map.of("PLAYBOOK.md", "---\nsite: example-org\ntitle: 이용 내역\ndomains: [example.org]\n---\n## 이용 내역 {#history}\n내역 메뉴를 연다.\n",
            "references/access.md", "## 접근 {#access}\n첫 화면을 연다.\n",
            "references/flow.md", "## 흐름 {#flow}\n메뉴에서 고른다.\n",
            "references/blocks.md", "## 막힘 {#blocks}\n새로 열어 확인한다.\n",
            "references/handoff.md", "## 넘기기 {#handoff}\n확인이 필요하면 알린다.\n");
    }


    @Test
    @DisplayName("새 사이트는 필수 파일을 한 번에 만들고 막힘은 파일 변경 없이 닫는다")
    void createsSiteAndAcknowledgesBlock() throws Exception {
        propose(member, "example-org", "history", "내역 메뉴를 연다.");
        var proposal = body(call(other, "GET", PROPOSALS + "?site=example-org", null), 200).get(0);
        assertThat(proposal.path("kind").asString()).isEqualTo("NEW_PLAYBOOK");
        long id = proposal.path("id").asLong();
        assertThat(body(call(member, "GET", USER_API + "?site=example-org", null), 200).at("/0/proposals/0/id").asLong()).isEqualTo(id);
        long blockId = transactions.execute(status -> {
            var metadata = TaskProposal.of(TaskProposal.Kind.BLOCKED, "example-org", "PLAYBOOK.md", "history", false)
                .withProposer("a".repeat(64));
            return memories.save(Memory.proposedForService(metadata, "이 절에서 막혔어요.", "b".repeat(64), Instant.now())).id();
        });
        var files = exampleFiles();
        try {
            var mismatched = new LinkedHashMap<>(files);
            mismatched.put(PlaybookFormat.MAIN, files.get(PlaybookFormat.MAIN).replace("example.org", "example.net"));
            assertThat(call(other, "POST", PROPOSALS + "/" + id + "/accept",
                Map.of("expectedProposalRevision", 1, "files", mismatched)).statusCode()).isEqualTo(400);
            assertThat(call(other, "POST", PROPOSALS + "/" + id + "/accept",
                Map.of("expectedProposalRevision", 1, "files", files)).statusCode()).isEqualTo(204);
            assertClosed(id, "ACCEPTED");
            assertThat(call(other, "POST", PROPOSALS + "/" + blockId + "/accept",
                Map.of("expectedProposalRevision", 1)).statusCode()).isEqualTo(204);
            assertClosed(blockId, "ACCEPTED");
            assertThat(body(call(member, "GET", USER_API + "?site=example-org", null), 200).isEmpty()).isTrue();
            for (var file : files.entrySet()) {
                String url = "/api/v1/admin/task-knowledge/playbooks/example-org?path=" + file.getKey();
                assertThat(body(call(other, "GET", url, null), 200).path("content").asString()).isEqualTo(file.getValue());
                assertThat(call(member, "GET", url, null).statusCode()).isEqualTo(403);
            }
        } finally {
            jdbc.update("delete from memory where id in (?, ?) or (scope = 'SERVICE' and document_key like 'example-org--file--%')", id, blockId);
        }
    }


    @Test
    @DisplayName("새 사이트 제안을 기존 파일에 반영할 때 먼저 저장된 다른 파일의 중복 절을 거절한다")
    void validatesLatestSiblingFileWhenAcceptingNewSiteProposal() {
        String site = "naver-shopping";
        String siblingPath = "references/access.md";
        var main = edits.read(site, PlaybookFormat.MAIN).file();
        var sibling = edits.read(site, siblingPath).file();
        var proposal = TaskProposal.of(TaskProposal.Kind.NEW_PLAYBOOK, site, null, "pending-section", false).withProposer("c".repeat(64));
        long id = memories.save(Memory.proposedForService(proposal, "메뉴를 열어 확인한다.", "d".repeat(64), clock.instant())).id();
        String duplicateSection = "\n## 다시 확인 {#concurrent-step}\n화면을 다시 열어 확인한다.\n";

        var precedingEdit = new TransactionTemplate(transactions.getTransactionManager());
        precedingEdit.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var racingEntries = mock(TaskKnowledgeRepository.class, delegatesTo(taskKnowledge));
        var wroteSibling = new AtomicBoolean();
        String mainKey = PlaybookFormat.documentKey(site, PlaybookFormat.MAIN);
        doAnswer(invocation -> {
            // 제안 반영이 사이트 잠금을 얻기 직전에 다른 관리자의 편집을 커밋한다.
            if (wroteSibling.compareAndSet(false, true)) {
                precedingEdit.executeWithoutResult(status -> assertThat(edits.save(other.id(), site, siblingPath,
                    sibling.revision(), sibling.content() + duplicateSection).conflict()).isFalse());
            }
            return taskKnowledge.lockPublicFile(mainKey);
        }).when(racingEntries).lockPublicFile(mainKey);
        var racingEdits = new ServicePlaybookEdits(racingEntries, new ServicePlaybooks(racingEntries), memories, revisions, users, clock);
        var reviews = new TaskProposalReviews(racingEntries, racingEdits, new ServicePlaybooks(racingEntries), transactions, clock);
        var acceptance = new TaskProposalAcceptance(1, PlaybookFormat.MAIN, main.revision(), main.content() + duplicateSection, null);

        try {
            assertThatThrownBy(() -> reviews.accept(admin.id(), id, acceptance)).isInstanceOfSatisfying(ApiException.class, error -> {
                assertThat(error.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                assertThat(error.getMessage()).contains("concurrent-step");
            });
            assertThat(wroteSibling).isTrue();
            assertThat(edits.read(site, siblingPath).file().content()).endsWith(duplicateSection);
            assertThat(edits.read(site, PlaybookFormat.MAIN).file().revision()).isEqualTo(main.revision());
            assertThat(memories.findById(id)).hasValueSatisfying(row -> assertThat(row.status()).isEqualTo(MemoryStatus.PROPOSED));
        } finally {
            jdbc.update("delete from memory_revision where memory_id = ? and revision >= ?", main.id(), main.revision());
            jdbc.update("delete from memory_revision where memory_id = ? and revision >= ?", sibling.id(), sibling.revision());
            jdbc.update("update memory set content = ?, revision = ? where id = ?", main.content(), main.revision(), main.id());
            jdbc.update("update memory set content = ?, revision = ? where id = ?", sibling.content(), sibling.revision(), sibling.id());
            jdbc.update("delete from memory where id = ?", id);
        }
    }


    /** 사용자가 말해 준 사이트의 사실로 제안을 낸다. */
    private void propose(AppUser user, String site, String section, String content) {
        assertThat(writer.submitFromExecution(current(user), new ProposalRequest(-1L, null, null, site, section, content, true, true)))
            .isIn(ProposalSubmission.STORED, ProposalSubmission.STORED_NOT_RETURNED);
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private void assertClosed(long id, String status) {
        assertThat(jdbc.queryForMap("select status, content from memory where id = ?", id))
            .containsEntry("STATUS", status).containsEntry("CONTENT", "");
        assertThat(jdbc.queryForObject("select count(*) from memory_revision where memory_id = ?", Integer.class, id)).isZero();
    }


    private AppUser user(String name, Long group, UserRole role) {
        return users.save(AppUser.of("playbook-" + UUID.randomUUID() + "@example.com", name, group, role));
    }


    private HttpResponse<String> call(AppUser user, String method, String path, Map<String, Object> request) throws Exception {
        var key = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));
        String token = Jwts.builder().subject(user.email()).claim("name", user.displayName())
            .expiration(Date.from(Instant.now().plusSeconds(120))).signWith(key).compact();
        var publisher = request == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(request));
        var http = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json").method(method, publisher).build();
        return AdminHttpResponseContract.check(client.send(http, HttpResponse.BodyHandlers.ofString()));
    }


    private static JsonNode body(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).describedAs(response.body()).isEqualTo(status);
        return JSON.readTree(response.body());
    }
}
