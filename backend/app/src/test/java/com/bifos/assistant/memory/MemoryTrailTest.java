package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryForgetOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRemainder;
import com.bifos.assistant.memory.application.dto.MemoryRememberOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.application.dto.MemoryRememberResult;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.application.dto.MemorySearchItem;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 저장, 고치기, 합치기, 지우기, 되돌리기가 남기는 줄(상태, 버전, 까닭, 출처)과 답을 처음부터 끝까지 고정한다.
 *
 * <p>기억의 안쪽을 옮기는 변경이 기대값을 고치지 않고 통과해야 한다. 그래서 줄은 테이블에서, 글은 서비스의 답에서 읽고, 엔티티는 아래 보조 메서드
 * 밖으로 내지 않는다.
 */
@BackendIntegrationTest
class MemoryTrailTest {

    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final CurrentUser OTHER = new CurrentUser(2L, "other@example.com", "other", 1L, UserRole.ADMIN);
    private static final MemoryAccess ACCESS = MemoryAccess.of(Set.of("core", "knowledge"));
    private static final Instant NOW = Instant.parse("2026-12-20T03:00:00Z");
    private static final AtomicLong EXECUTIONS = new AtomicLong(990_000L);

    @Autowired
    MemoryCaptureService captures;

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    MemoryService memories;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;


    /** 지금 줄의 상태다. */
    private record Row(String status, int revision, String retrieval, String collection) {
    }

    /** 물러난 버전 하나다. {@code erased} 는 지운 때가 적혔는지다. */
    private record Version(int revision, String change, String status, Long changedBy, String reason, boolean erased) {
    }

    /** 대화에 남은 기록 하나다. */
    private record Capture(String kind, Integer baseRevision, String previousStatus, boolean externalRead, boolean undone) {
    }


    @BeforeEach
    void setUp() {
        clock.set(NOW);
    }


    @Test
    @DisplayName("새로 저장하면 받아들인 첫 버전과 실행 번호, 출처 표시, 만든 기록이 남고, 되돌리면 줄이 없어지고 지운 버전 하나만 남는다")
    void saveThenUndo() {
        long execution = EXECUTIONS.incrementAndGet();
        MemoryRememberResult saved = captures.remember(DAD, ACCESS, new MemoryRememberRequest(
            "산책", "아침마다 공원을 걷는다", "아침 산책", null, null, execution, null, true, List.of(), List.of(new Mark(Kind.EXTERNAL, null, execution, NOW))));
        Long id = saved.memoryId();

        assertThat(saved.outcome()).isEqualTo(MemoryRememberOutcome.REMEMBERED);
        assertThat(row(id)).contains(new Row("ACCEPTED", 1, "SEARCH", "core"));
        assertThat(jdbc.queryForObject("SELECT proposed_by_execution_id FROM memory WHERE id = ?", Long.class, id)).isEqualTo(execution);
        assertThat(jdbc.queryForObject("SELECT accepted_by_user_id FROM memory WHERE id = ?", Long.class, id)).isEqualTo(DAD.id());
        assertThat(markKinds(id)).containsExactly("EXTERNAL");
        assertThat(versions(id)).as("지금 값은 이전 버전으로 남기지 않는다").isEmpty();
        assertThat(captureRows(id)).containsExactly(new Capture("CREATED", 1, null, true, false));

        Long capture = captureOf(id);
        captures.undo(DAD, capture);
        captures.undo(DAD, capture);

        assertThat(row(id)).isEmpty();
        assertThat(versions(id)).as("두 번 되돌려도 한 번만 지운다")
            .containsExactly(new Version(1, "DELETED", "ACCEPTED", DAD.id(), null, false));
        assertThat(versionTexts(id)).containsExactly("아침마다 공원을 걷는다");
        assertThat(captureRows(id)).containsExactly(new Capture("CREATED", 1, null, true, true));
    }


    @Test
    @DisplayName("고치기를 되돌리면 옛 버전으로 돌아가지 않고 옛 글로 새 버전이 생기며, 고칠 때 붙은 출처 표시는 남는다")
    void updateThenUndo() {
        Long id = save("산책", "아침마다 공원을 걷는다");
        long execution = EXECUTIONS.incrementAndGet();

        MemoryRememberResult updated = captures.remember(DAD, ACCESS, new MemoryRememberRequest(
            "다른 제목", "저녁마다 강변을 걷는다", null, null, id, execution, null, true, List.of(), List.of(new Mark(Kind.EXTERNAL, null, execution, NOW))));

        assertThat(updated.outcome()).isEqualTo(MemoryRememberOutcome.UPDATED);
        assertThat(updated.memoryId()).isEqualTo(id);
        assertThat(titleOf(id)).as("고치기는 지금 제목을 그대로 둔다").isEqualTo("산책");
        assertThat(contentOf(id)).isEqualTo("저녁마다 강변을 걷는다");
        assertThat(versions(id)).containsExactly(new Version(1, "UPDATED", "ACCEPTED", DAD.id(), null, false));

        Long capture = captureOf(id);
        captures.undo(DAD, capture);
        captures.undo(DAD, capture);

        assertThat(row(id)).as("두 번 되돌려도 버전은 하나만 오른다").contains(new Row("ACCEPTED", 3, "SEARCH", "core"));
        assertThat(contentOf(id)).isEqualTo("아침마다 공원을 걷는다");
        assertThat(versions(id)).containsExactly(
            new Version(1, "UPDATED", "ACCEPTED", DAD.id(), null, false),
            new Version(2, "UPDATED", "ACCEPTED", DAD.id(), null, false));
        assertThat(versionTexts(id)).containsExactly("아침마다 공원을 걷는다", "저녁마다 강변을 걷는다");
        assertThat(markKinds(id)).containsExactly("EXTERNAL");
        assertThat(captureRows(id)).containsExactly(
            new Capture("CREATED", 1, null, false, false), new Capture("UPDATED", 1, null, true, true));
    }


    @Test
    @DisplayName("고친 뒤 사람이 또 고쳤으면 앞 고치기를 되돌리지 못하고, 줄과 버전과 기록이 그대로다")
    void updateChangedLaterIsNotUndone() {
        Long id = save("산책", "아침마다 공원을 걷는다");
        change(id, "저녁마다 강변을 걷는다");
        Long capture = captureOf(id);
        memories.update(DAD, id, "주말에만 걷는다", false, 2);
        List<Version> before = versions(id);

        assertThatThrownBy(() -> captures.undo(DAD, capture)).satisfies(refusedWith(ErrorCode.MEMORY_REVISION_CONFLICT));

        assertThat(row(id)).contains(new Row("ACCEPTED", 3, "SEARCH", "core"));
        assertThat(contentOf(id)).isEqualTo("주말에만 걷는다");
        assertThat(versions(id)).isEqualTo(before);
        assertThat(captureRows(id)).extracting(Capture::undone).containsExactly(false, false);
    }


    @Test
    @DisplayName("합치면 옛 기억의 대기 버전에 새 번호가 까닭으로 남고, 되돌리면 옛 기억은 새 버전으로 돌아오고 새 기억은 값 없는 지운 버전만 남긴다")
    void mergeThenUndo() {
        Long first = save("아침 산책", "아침마다 공원을 걷는다");
        Long second = save("저녁 산책", "저녁에도 가끔 걷는다");

        MemoryRememberResult merged = merge("산책 습관", "아침마다 걷고 저녁에도 가끔 걷는다", first, second);
        Long id = merged.memoryId();

        assertThat(merged.outcome()).isEqualTo(MemoryRememberOutcome.REMEMBERED);
        assertThat(merged.replaced()).containsExactly(first, second);
        assertThat(merged.notReplaced()).isEmpty();
        assertThat(row(id)).contains(new Row("ACCEPTED", 1, "SEARCH", "core"));
        for (Long old : List.of(first, second)) {
            assertThat(row(old)).contains(new Row("FORGOTTEN", 2, "SEARCH", "core"));
            assertThat(versions(old)).containsExactly(new Version(1, "FORGOTTEN", "ACCEPTED", DAD.id(), "merged:" + id, true));
        }

        captures.undo(DAD, captureOf(id));

        for (Long old : List.of(first, second)) {
            assertThat(row(old)).contains(new Row("ACCEPTED", 3, "SEARCH", "core"));
            assertThat(versions(old)).containsExactly(
                new Version(1, "FORGOTTEN", "ACCEPTED", DAD.id(), "merged:" + id, false),
                new Version(2, "UPDATED", "FORGOTTEN", DAD.id(), null, false));
        }
        assertThat(contentOf(first)).isEqualTo("아침마다 공원을 걷는다");
        assertThat(contentOf(second)).isEqualTo("저녁에도 가끔 걷는다");
        assertThat(row(id)).isEmpty();
        assertThat(versions(id)).containsExactly(new Version(1, "DELETED", "ACCEPTED", null, null, true));
        assertThat(versionTexts(id)).as("되돌린 합친 글은 이력에도 남지 않는다").containsExactly("");
        assertThat(captureRows(id)).containsExactly(new Capture("CREATED", 1, null, false, true));
    }


    @Test
    @DisplayName("합치기의 되돌리기 시간이 끝나면 옛 기억 줄이 없어지고, 이력에는 값 없이 새 번호와 옛 key 의 지문만 까닭으로 남는다")
    void mergeSettles() {
        Long old = save("아침 산책", "아침마다 공원을 걷는다");
        Long id = merge("산책 습관", "아침마다 공원을 한 시간 걷는다", old).memoryId();

        clock.set(NOW.plus(Duration.ofHours(24)));
        forgetting.settleExpired();

        assertThat(row(old)).isEmpty();
        assertThat(versions(old)).hasSize(2).first().isEqualTo(new Version(1, "FORGOTTEN", "ACCEPTED", DAD.id(), "merged:" + id, true));
        assertThat(versions(old).getLast()).satisfies(last -> {
            assertThat(last.revision()).isEqualTo(2);
            assertThat(last.change()).isEqualTo("DELETED");
            assertThat(last.changedBy()).as("시간이 끝나 지운 것은 사람이 바꾼 것이 아니다").isNull();
            assertThat(last.reason()).matches("merged:" + id + ":was:[0-9a-f]+");
            assertThat(last.erased()).isTrue();
        });
        assertThat(versionTexts(old)).containsExactly("", "");
        assertThat(row(id)).contains(new Row("ACCEPTED", 1, "SEARCH", "core"));
        assertThatThrownBy(() -> captures.undo(DAD, captureOf(id))).satisfies(refusedWith(ErrorCode.MEMORY_REVISION_CONFLICT));
    }


    @Test
    @DisplayName("key 를 넘겨받는 합치기는 옛 문서의 까닭에 key 를 넘겼다고 적는다")
    void mergeTakingOverKeyLeavesReason() {
        Long old = document("walk", "산책", "아침마다 공원을 걷는다", List.of());

        Long fresh = document("walk", "산책 정리", "아침마다 공원을 한 시간 걷는다", List.of(old));

        assertThat(versions(old)).containsExactly(new Version(1, "FORGOTTEN", "ACCEPTED", DAD.id(), "merged:" + fresh + ":key", true));
        assertThat(jdbc.queryForList("SELECT document_key FROM memory WHERE id IN (?, ?) ORDER BY id", String.class, old, fresh))
            .containsExactly(null, "walk");
    }


    @Test
    @DisplayName("통째로 지우면 대기 버전이 남고, 되돌리면 대기였던 버전을 하나 더 남기고 쓰는 중으로 돌아온다")
    void forgetThenUndo() {
        Long id = save("산책", "아침마다 공원을 걷는다");

        assertThat(forget(DAD, id, null)).isEqualTo(MemoryForgetOutcome.FORGOTTEN);

        assertThat(row(id)).contains(new Row("FORGOTTEN", 2, "SEARCH", "core"));
        assertThat(versions(id)).containsExactly(new Version(1, "FORGOTTEN", "ACCEPTED", DAD.id(), null, true));

        Long capture = captureOf(id);
        captures.undo(DAD, capture);
        captures.undo(DAD, capture);

        assertThat(row(id)).as("두 번 되돌려도 버전은 하나만 오른다").contains(new Row("ACCEPTED", 3, "SEARCH", "core"));
        assertThat(contentOf(id)).isEqualTo("아침마다 공원을 걷는다");
        assertThat(versions(id)).containsExactly(
            new Version(1, "FORGOTTEN", "ACCEPTED", DAD.id(), null, false),
            new Version(2, "UPDATED", "FORGOTTEN", DAD.id(), null, false));
        assertThat(captureRows(id)).containsExactly(
            new Capture("CREATED", 1, null, false, false), new Capture("FORGOTTEN", 1, null, false, true));
    }


    @Test
    @DisplayName("통째로 지운 뒤 되돌리기 시간이 끝나면 줄이 없어지고, 이력은 버전 번호와 바뀐 종류만 값 없이 남는다")
    void forgetSettles() {
        Long id = save("산책", "아침마다 공원을 걷는다");
        change(id, "저녁마다 강변을 걷는다");
        forget(DAD, id, null);

        clock.set(NOW.plus(Duration.ofHours(24)));
        forgetting.settleExpired();

        assertThat(row(id)).isEmpty();
        assertThat(versions(id)).containsExactly(
            new Version(1, "UPDATED", "ACCEPTED", DAD.id(), null, true),
            new Version(2, "FORGOTTEN", "ACCEPTED", DAD.id(), null, true),
            new Version(3, "DELETED", "FORGOTTEN", null, null, true));
        assertThat(versionTexts(id)).containsExactly("", "", "");
    }


    @Test
    @DisplayName("일부만 지우면 고친 버전으로 남고, 되돌리면 지우기 전 글로 새 버전이 생기며 지운 때가 비워진다")
    void forgetPartThenUndo() {
        Long id = save("음식", "해산물을 좋아하고 오이는 먹지 않는다");

        assertThat(forget(DAD, id, "해산물을 좋아한다")).isEqualTo(MemoryForgetOutcome.FORGOTTEN_PART);

        assertThat(row(id)).contains(new Row("ACCEPTED", 2, "SEARCH", "core"));
        assertThat(versions(id)).containsExactly(new Version(1, "UPDATED", "ACCEPTED", DAD.id(), null, true));

        captures.undo(DAD, captureOf(id));

        assertThat(row(id)).contains(new Row("ACCEPTED", 3, "SEARCH", "core"));
        assertThat(contentOf(id)).isEqualTo("해산물을 좋아하고 오이는 먹지 않는다");
        assertThat(versions(id)).containsExactly(
            new Version(1, "UPDATED", "ACCEPTED", DAD.id(), null, false),
            new Version(2, "UPDATED", "ACCEPTED", DAD.id(), null, false));
        assertThat(captureRows(id)).containsExactly(
            new Capture("CREATED", 1, null, false, false), new Capture("FORGOTTEN_PART", 1, null, false, true));
    }


    @Test
    @DisplayName("남길 글이 지금과 같으면 지운 것이 없다고 답하고 줄과 버전과 기록을 남기지 않는다")
    void forgetPartWithSameTextChangesNothing() {
        Long id = save("음식", "해산물을 좋아한다");

        assertThat(forget(DAD, id, "해산물을 좋아한다")).isEqualTo(MemoryForgetOutcome.UNCHANGED);

        assertThat(row(id)).contains(new Row("ACCEPTED", 1, "SEARCH", "core"));
        assertThat(versions(id)).isEmpty();
        assertThat(captureRows(id)).extracting(Capture::kind).containsExactly("CREATED");
    }


    @Test
    @DisplayName("찾기는 지금 버전의 글로만 맞춘다. 고치거나 일부 지우면 옛 낱말로 찾아지지 않고, 되돌리면 다시 찾아지며 답의 버전 번호가 오른다")
    void searchFollowsTheCurrentVersion() {
        Long id = save("주말", "토요일에 수영을 한다");
        assertThat(search("수영")).containsExactly(new Found(id, "주말", 1));

        change(id, "토요일에 탁구와 배드민턴을 친다");
        assertThat(search("수영")).isEmpty();
        assertThat(search("탁구")).containsExactly(new Found(id, "주말", 2));

        forget(DAD, id, "토요일에 배드민턴을 친다");
        assertThat(search("탁구")).isEmpty();
        assertThat(search("배드민턴")).containsExactly(new Found(id, "주말", 3));

        captures.undo(DAD, captureOf(id));
        assertThat(search("탁구")).containsExactly(new Found(id, "주말", 4));
    }


    @Test
    @DisplayName("같은 그룹의 다른 사람은 남의 기억을 고치거나 합치거나 지우거나 되돌리지 못하고, 그 기억의 줄과 버전과 기록이 그대로다")
    void othersCannotChangeOrUndo() {
        Long id = save("산책", "아침마다 공원을 걷는다");
        change(id, "저녁마다 강변을 걷는다");
        Long updated = captureOf(id);
        Long merged = merge("독서 습관", "밤마다 소설과 시를 읽는다", save("독서", "밤마다 소설을 읽는다")).memoryId();
        Long gone = save("커피", "아침에는 라떼를 마신다");
        forget(DAD, gone, null);
        List<Version> before = versions(id);

        assertThat(captures.remember(OTHER, ACCESS, request("산책", "남이 고친다", id, List.of())).outcome())
            .isEqualTo(MemoryRememberOutcome.UPDATE_TARGET_NOT_FOUND);
        MemoryRememberResult others = captures.remember(OTHER, ACCESS, request("남의 산책", "남이 합친다", null, List.of(id)));
        assertThat(others.replaced()).isEmpty();
        assertThat(others.notReplaced()).containsExactly(id);
        assertThat(forget(OTHER, id, null)).isEqualTo(MemoryForgetOutcome.NOT_FOUND);
        for (Long capture : List.of(updated, captureOf(merged), captureOf(gone))) {
            assertThatThrownBy(() -> captures.undo(OTHER, capture)).satisfies(refusedWith(ErrorCode.MEMORY_NOT_FOUND));
        }

        assertThat(row(id)).contains(new Row("ACCEPTED", 2, "SEARCH", "core"));
        assertThat(versions(id)).isEqualTo(before);
        assertThat(row(merged)).contains(new Row("ACCEPTED", 1, "SEARCH", "core"));
        assertThat(row(gone)).contains(new Row("FORGOTTEN", 2, "SEARCH", "core"));
        assertThat(captureRows(id)).extracting(Capture::undone).containsExactly(false, false);
    }


    /** 찾기가 답한 한 줄이다. */
    private record Found(Long id, String title, int revision) {
        private static Found of(MemorySearchItem item) {
            return new Found(item.id(), item.title(), item.revision());
        }
    }


    private List<Found> search(String query) {
        return memories.searchFor(DAD, ACCESS, query, 50, MemorySearchCursor.first(query), Optional.empty()).items().stream().map(Found::of).toList();
    }


    private Long save(String title, String content) {
        return captures.remember(DAD, ACCESS, request(title, content, null, List.of())).memoryId();
    }


    private void change(Long id, String content) {
        assertThat(captures.remember(DAD, ACCESS, request("제목", content, id, List.of())).outcome()).isEqualTo(MemoryRememberOutcome.UPDATED);
    }


    private MemoryRememberResult merge(String title, String content, Long... replaces) {
        return captures.remember(DAD, ACCESS, request(title, content, null, List.of(replaces)));
    }


    /** 대화 밖의 실행으로 저장한다. 되돌리기 시간이 메시지가 아니라 24시간으로만 끝난다. */
    private static MemoryRememberRequest request(String title, String content, Long memoryId, List<Long> replaces) {
        return new MemoryRememberRequest(title, content, null, null, memoryId, EXECUTIONS.incrementAndGet(), null, false, replaces, List.of());
    }


    private Long document(String key, String title, String content, List<Long> replaces) {
        return knowledge.write(DAD, new KnowledgeWriteRequest(
            key, title, content, null, EXECUTIONS.incrementAndGet(), null, false, List.of(), null, replaces)).memoryId();
    }


    private MemoryForgetOutcome forget(CurrentUser user, Long id, String remaining) {
        return forgetting.forget(user, ACCESS, id, remaining == null ? null : new MemoryRemainder(null, remaining, null),
            EXECUTIONS.incrementAndGet(), null, false);
    }


    private String titleOf(Long id) {
        return memories.bodyFor(DAD, ACCESS, id).title();
    }


    private String contentOf(Long id) {
        return memories.bodyFor(DAD, ACCESS, id).content();
    }


    private List<String> versionTexts(Long id) {
        return memories.revisionsOf(DAD, id).stream().map(revision -> revision.content()).toList();
    }


    private Optional<Row> row(Long id) {
        return jdbc.query("SELECT status, revision, retrieval, collection FROM memory WHERE id = ?",
            (rs, index) -> new Row(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4)), id).stream().findFirst();
    }


    private List<Version> versions(Long id) {
        return jdbc.query(
            "SELECT revision, change_type, status, changed_by_user_id, reason, erased_at FROM memory_revision WHERE memory_id = ? ORDER BY revision",
            (rs, index) -> new Version(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getObject(4, Long.class), rs.getString(5),
                rs.getObject(6) != null),
            id);
    }


    private List<Capture> captureRows(Long id) {
        return jdbc.query("SELECT kind, base_revision, previous_status, external_read, undone_at FROM memory_capture WHERE memory_id = ? ORDER BY id",
            (rs, index) -> new Capture(rs.getString(1), rs.getObject(2, Integer.class), rs.getString(3), rs.getBoolean(4), rs.getObject(5) != null), id);
    }


    /** 그 기억에 가장 늦게 남은 기록의 번호다. */
    private Long captureOf(Long id) {
        return jdbc.queryForObject("SELECT MAX(id) FROM memory_capture WHERE memory_id = ?", Long.class, id);
    }


    private List<String> markKinds(Long id) {
        return memories.bodyFor(DAD, ACCESS, id).provenance().marks().stream().map(mark -> mark.kind().name()).toList();
    }


    private static Consumer<Throwable> refusedWith(ErrorCode code) {
        return thrown -> assertThat(thrown).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }
}
