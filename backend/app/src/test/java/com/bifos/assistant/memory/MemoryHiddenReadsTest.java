package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemoryTexts;
import com.bifos.assistant.memory.application.MemoryVectorCache;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryForgetOutcome;
import com.bifos.assistant.memory.application.dto.MemoryKindsCursor;
import com.bifos.assistant.memory.application.dto.MemoryKindsItem;
import com.bifos.assistant.memory.application.dto.MemoryRememberOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.application.dto.MemoryRememberResult;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.application.dto.MemorySearchItem;
import com.bifos.assistant.memory.config.MemoryEmbeddingProperties;
import com.bifos.assistant.memory.domain.EmbeddingText;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 남의 기억, 접근 범위 밖의 기억, 가린 기억, 지우기 대기인 기억이 찾기(낱말, 뜻, 종류)와 읽기(제목 목록, 본문)의 어느 길로도 나오지 않는지 한 자리에서 고정한다.
 *
 * <p>모든 기억에 같은 낱말과 같은 벡터, 같은 종류를 준다. 그래서 빠진 까닭은 관련이 없어서가 아니라 보이지 않아야 해서다.
 */
@BackendIntegrationTest
class MemoryHiddenReadsTest {

    private static final CurrentUser USER = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final CurrentUser OTHER = new CurrentUser(2L, "other@example.com", "other", 1L, UserRole.ADMIN);
    private static final MemoryAccess CORE = MemoryAccess.of(Set.of("core"));
    private static final MemoryAccess WIDE = MemoryAccess.of(Set.of("core", "health"));
    private static final MemoryKinds STUDY = new MemoryKinds(List.of(MemoryKind.STUDY));
    private static final Instant NOW = Instant.parse("2026-12-20T03:00:00Z");
    private static final float[] VECTOR = {1f, 0f};
    private static final AtomicLong EXECUTIONS = new AtomicLong(995_000L);

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryCaptureService captures;

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    MemoryArchiving archiving;

    @Autowired
    MemoryProfileHolds holds;

    @Autowired
    MemoryTexts texts;

    @Autowired
    MemoryEmbeddingProperties embeddingProperties;

    @Autowired
    MemoryVectorCache vectorCache;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    private Long visible;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        vectorCache.clear();
        visible = save(USER, WIDE, "core", "보이는 등산", "주말마다 등산을 간다");
    }


    @AfterEach
    void tearDown() {
        vectorCache.clear();
    }


    @Test
    @DisplayName("뜻으로 찾으면 질문 낱말이 없는 기억도 나온다. 아래 검사에서 벡터가 실제로 쓰인다는 것을 확인한다")
    void vectorFindsMemoryWithoutTheWord() {
        Long related = save(USER, WIDE, "core", "주말 산행", "정상에서 도시락을 먹는다");

        assertThat(byWord(USER, CORE)).containsExactly(visible);
        assertThat(byVector(USER, CORE)).containsExactlyInAnyOrder(visible, related);
    }


    @Test
    @DisplayName("남의 기억은 낱말, 뜻, 종류, 제목 목록, 본문 읽기 어디에도 나오지 않고 주인에게만 나온다")
    void othersMemoryIsHidden() {
        Long others = save(OTHER, WIDE, "core", "남의 등산", "남도 등산을 간다");

        assertOnlyVisible(USER, CORE, visible, others);
        assertOnlyVisible(OTHER, CORE, others, visible);
        assertOnlyVisible(USER, MemoryAccess.owner(), visible, others);
    }


    @Test
    @DisplayName("접근 범위 밖의 기억은 어디에도 나오지 않고, 그 영역을 받는 실행에는 모두 나온다")
    void memoryOutsideAccessIsHidden() {
        Long outside = save(USER, WIDE, "health", "건강 등산", "무릎에 좋은 등산을 한다");

        assertOnlyVisible(USER, CORE, visible, outside);
        assertThat(everyRead(USER, WIDE)).allSatisfy(ids -> assertThat(ids).containsExactlyInAnyOrder(visible, outside));
        assertThat(memories.bodyFor(USER, WIDE, outside).content()).isEqualTo("무릎에 좋은 등산을 한다");
    }


    @Test
    @DisplayName("통째로 가린 기억은 어디에도 나오지 않는다")
    void wholeHeldMemoryIsHidden() {
        Long held = save(USER, WIDE, "core", "가린 등산", "나를 등산왕이라고 불러");
        hold(held, List.of(new Segment("name", "나를 등산왕이라고 불러")), "", null);

        assertOnlyVisible(USER, CORE, visible, held);
    }


    @Test
    @DisplayName("일부를 가린 기억은 가린 글로만 찾아지고 읽힌다. 가린 낱말로는 낱말로도 뜻으로도 나오지 않고, 답의 제목도 가린 제목이다")
    void partlyHeldMemoryShowsOnlyTheMaskedText() {
        Long held = save(USER, WIDE, "core", "호칭과 캠핑", "등산왕이라고 불러. 여름에는 캠핑을 간다");
        hold(held, List.of(new Segment("name", "등산왕이라고 불러."), new Segment(null, " 여름에는 캠핑을 간다")), "캠핑", "여름 캠핑");

        assertThat(byWord(USER, CORE)).containsExactly(visible);
        assertThat(byVector(USER, CORE)).containsExactly(visible);
        assertThat(memories.searchFor(USER, CORE, "캠핑", 50, MemorySearchCursor.first("캠핑"), Optional.empty()).items())
            .singleElement().satisfies(item -> {
                assertThat(item.id()).isEqualTo(held);
                assertThat(item.title()).isEqualTo("캠핑");
            });
        assertThat(memories.findByKinds(USER, CORE, STUDY, 50, MemoryKindsCursor.first(STUDY)).items())
            .filteredOn(item -> item.id().equals(held)).extracting(MemoryKindsItem::title).containsExactly("캠핑");
        assertThat(memories.bodyFor(USER, CORE, held).content()).isEqualTo(" 여름에는 캠핑을 간다");
    }


    @Test
    @DisplayName("대화에서 지워 대기인 기억은 어디에도 나오지 않고, 되돌리면 모두 다시 나온다")
    void forgottenMemoryIsHiddenUntilUndone() {
        Long forgotten = save(USER, WIDE, "core", "지운 등산", "새벽 등산을 간다");
        assertThat(everyRead(USER, CORE)).allSatisfy(ids -> assertThat(ids).containsExactlyInAnyOrder(visible, forgotten));

        assertThat(forgetting.forget(USER, CORE, forgotten, null, EXECUTIONS.incrementAndGet(), null, false)).isEqualTo(MemoryForgetOutcome.FORGOTTEN);

        assertOnlyVisible(USER, CORE, visible, forgotten);
        assertOnlyVisible(USER, MemoryAccess.owner(), visible, forgotten);
        assertThat(memories.readableBy(USER)).extracting(Memory::id).containsExactly(visible);

        captures.undo(USER, captureOf(forgotten));
        assertThat(everyRead(USER, CORE)).allSatisfy(ids -> assertThat(ids).containsExactlyInAnyOrder(visible, forgotten));
        assertThat(memories.bodyFor(USER, CORE, forgotten).content()).isEqualTo("새벽 등산을 간다");
    }


    @Test
    @DisplayName("합쳐져 대기인 옛 기억은 어디에도 나오지 않고, 되돌리면 옛 기억이 나오고 합친 기억이 나오지 않는다")
    void mergedMemoryIsHiddenUntilUndone() {
        Long old = save(USER, WIDE, "core", "옛 등산", "가을 등산을 간다");
        MemoryRememberResult merged = captures.remember(USER, CORE, new MemoryRememberRequest(
            "합친 등산", "가을과 겨울에 등산을 간다", null, null, null, EXECUTIONS.incrementAndGet(), null, false, List.of(old), List.of()));
        embed(USER, merged.memoryId(), "합친 등산", "가을과 겨울에 등산을 간다");

        assertThat(everyRead(USER, CORE)).allSatisfy(ids -> assertThat(ids).containsExactlyInAnyOrder(visible, merged.memoryId()));
        assertUnreadable(USER, CORE, old);

        captures.undo(USER, captureOf(merged.memoryId()));
        assertThat(everyRead(USER, CORE)).allSatisfy(ids -> assertThat(ids).containsExactlyInAnyOrder(visible, old));
        assertUnreadable(USER, CORE, merged.memoryId());
    }


    @Test
    @DisplayName("지우기 대기인 기억은 번호를 알아도 고치기, 받아들이기, 보관, 되살리기, 삭제, 다시 지우기, 합치기가 모두 없는 기억처럼 답하고 줄이 그대로다")
    void pendingMemoryRefusesEveryWrite() {
        Long pending = save(USER, WIDE, "core", "지운 등산", "새벽 등산을 간다");
        forgetting.forget(USER, CORE, pending, null, EXECUTIONS.incrementAndGet(), null, false);

        assertNotFound(() -> memories.update(USER, pending, "다시 쓴다", false, 2));
        assertNotFound(() -> memories.accept(USER, pending));
        assertNotFound(() -> memories.delete(USER, pending));
        assertNotFound(() -> archiving.archive(USER, pending));
        assertNotFound(() -> archiving.restore(USER, pending));
        assertThat(captures.remember(USER, CORE, request("지운 등산", "다시 쓴다", pending, List.of())).outcome())
            .isEqualTo(MemoryRememberOutcome.UPDATE_TARGET_NOT_FOUND);
        assertThat(forgetting.forget(USER, CORE, pending, null, EXECUTIONS.incrementAndGet(), null, false)).isEqualTo(MemoryForgetOutcome.NOT_FOUND);
        assertThat(captures.remember(USER, CORE, request("다른 글", "바다에 간다", null, List.of(pending))).notReplaced()).containsExactly(pending);

        assertThat(jdbc.queryForList("SELECT status FROM memory WHERE id = ? AND revision = 2", String.class, pending)).containsExactly("FORGOTTEN");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM memory_revision WHERE memory_id = ?", Integer.class, pending)).isEqualTo(1);
    }


    /** 모든 찾기와 제목 목록에 {@code shown} 만 있고, {@code hidden} 의 본문은 없는 기억과 같다. */
    private void assertOnlyVisible(CurrentUser user, MemoryAccess access, Long shown, Long hidden) {
        assertThat(everyRead(user, access)).allSatisfy(ids -> assertThat(ids).containsExactly(shown));
        assertThat(memories.bodyFor(user, access, shown).id()).isEqualTo(shown);
        assertUnreadable(user, access, hidden);
    }


    private void assertUnreadable(CurrentUser user, MemoryAccess access, Long id) {
        assertNotFound(() -> memories.bodyFor(user, access, id));
    }


    private static void assertNotFound(ThrowingCallable read) {
        assertThatThrownBy(read).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_NOT_FOUND));
    }


    /** 낱말로 찾기, 뜻으로 찾기, 종류로 찾기, 제목 목록이 낸 번호다. */
    private List<List<Long>> everyRead(CurrentUser user, MemoryAccess access) {
        return List.of(
            byWord(user, access),
            byVector(user, access),
            memories.findByKinds(user, access, STUDY, 50, MemoryKindsCursor.first(STUDY)).items().stream().map(MemoryKindsItem::id).toList(),
            memories.indexedFor(user, access).stream().map(Memory::id).toList());
    }


    private List<Long> byWord(CurrentUser user, MemoryAccess access) {
        return search(user, access, Optional.empty());
    }


    private List<Long> byVector(CurrentUser user, MemoryAccess access) {
        return search(user, access, Optional.of(VECTOR));
    }


    private List<Long> search(CurrentUser user, MemoryAccess access, Optional<float[]> vector) {
        return memories.searchFor(user, access, "등산", 50, MemorySearchCursor.first("등산"), vector).items().stream().map(MemorySearchItem::id).toList();
    }


    /** 종류와 벡터가 있는 기억을 저장한다. */
    private Long save(CurrentUser user, MemoryAccess access, String collection, String title, String content) {
        Long id = captures.remember(user, access, new MemoryRememberRequest(
            title, content, null, collection, null, EXECUTIONS.incrementAndGet(), null, false, List.of(), List.of(), STUDY, null)).memoryId();
        embed(user, id, title, content);
        return id;
    }


    private static MemoryRememberRequest request(String title, String content, Long memoryId, List<Long> replaces) {
        return new MemoryRememberRequest(title, content, null, null, memoryId, EXECUTIONS.incrementAndGet(), null, false, replaces, List.of());
    }


    private void embed(CurrentUser user, Long id, String title, String content) {
        String text = EmbeddingText.of(title, content, embeddingProperties.maxTextChars());
        MemoryEmbeddingRows.write(jdbc, id, embeddingProperties.model(),
            texts.embeddingFingerprint(user.id(), embeddingProperties.model(), text).orElseThrow(), VECTOR);
    }


    private void hold(Long id, List<Segment> segments, String title, String summary) {
        transactions.executeWithoutResult(status -> {
            Memory memory = memories.bodyFor(USER, WIDE, id);
            holds.write(memory, MemoryProfileHold.split(memory.revision(), segments, title, summary));
        });
    }


    private Long captureOf(Long id) {
        return jdbc.queryForObject("SELECT MAX(id) FROM memory_capture WHERE memory_id = ?", Long.class, id);
    }
}
