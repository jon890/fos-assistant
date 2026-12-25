package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.memory.application.MemoryLinks;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.MemoryRevisionWriter;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemoryTopicSimilarity;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.application.dto.MemorySearchItem;
import com.bifos.assistant.memory.application.dto.SimilarTopic;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.maintenance.application.MemoryMaintenanceJob;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import com.bifos.assistant.memory.userprofile.infra.UserProfileCodec;
import com.bifos.assistant.memory.userprofile.infra.UserProfileRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 실행으로 가는 기억 읽기가 모두 가림을 보는지 확인한다(docs/features/memory/user-profile/design.md 의 「가린 글로 읽기(PR2)」, REQ13).
 *
 * <p>새 읽기 자리(실행 입력을 만드는 기억 읽기)를 더하는 PR 은 이 테스트에 그 자리를 보는 한 줄을 더한다. 실행용 읽기
 * ({@code MemoryExecutionReads}) 밖에서 실행 입력을 만드는 읽기가 생기지 않게 하려는 것이다.
 *
 * <p>{@code memory_search} 는 따로 연 트랜잭션에서 돌아 준비한 줄이 커밋돼야 보인다. 그래서 이 클래스는 트랜잭션으로 감싸지 않고, 사용자마다 만든 기억을
 * 끝에 지운다.
 */
@BackendIntegrationTest
class MemoryProfileHoldReadsTest {

    private static final MemoryAccess CORE = MemoryAccess.of(Set.of("core"));
    private static final String NAME_QUOTE = "지수라고 불러 줘.";
    private static final String FOOD = " 매운 건 못 먹어";
    private static final String CAT_QUOTE = "지수라고 불러.";
    private static final String CAT = " 고양이 두 마리를 키운다";
    private static final String WHOLE_TITLE = "호칭 전부-7781";
    private static final String STALE_TITLE = "생일 낡음-7782";
    private static final String UNSPLIT_TITLE = "섞임 못 나눔-7783";

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryRepository repository;

    @Autowired
    MemoryProfileHolds holds;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    MemoryTopicSimilarity similarity;

    @Autowired
    MemoryMerges merges;

    @Autowired
    MemoryLinks links;

    @Autowired
    MemoryRevisionWriter revisionWriter;

    @Autowired
    MemoryMaintenanceJob maintenance;

    @Autowired
    UserProfileRepository profileRepository;

    @Autowired
    UserProfileService profiles;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final List<Long> userIds = new ArrayList<>();
    private CurrentUser user;
    private Memory always;
    private Memory mixed;
    private Memory whole;
    private Memory stale;
    private Memory unsplit;
    private Memory plain;


    @BeforeEach
    void setUp() {
        user = newUser();
        inTransaction(() -> {
            // 처음 나누기 도중처럼 가림이 있는 기억과 없는 기억이 섞여 있다
            always = create("호칭과 음식", NAME_QUOTE + FOOD, true);
            holds.write(always, MemoryProfileHold.split(always.revision(),
                List.of(new Segment("name", NAME_QUOTE), new Segment(null, FOOD)), "음식", "매운 것을 못 먹는다"));
            mixed = create("호칭과 고양이", CAT_QUOTE + CAT, false);
            holds.write(mixed, MemoryProfileHold.split(mixed.revision(),
                List.of(new Segment("name", CAT_QUOTE), new Segment(null, CAT)), "고양이", "고양이 두 마리를 키운다"));
            whole = create(WHOLE_TITLE, "나를 지수라고 불러", false);
            holds.write(whole, MemoryProfileHold.split(whole.revision(), List.of(new Segment("name", "나를 지수라고 불러")), "", null));
            stale = create(STALE_TITLE, "지수 생일은 3월이고 고양이를 좋아한다", false);
            holds.write(stale, MemoryProfileHold.split(stale.revision() - 1,
                List.of(new Segment("name", "지수"), new Segment(null, " 생일은 3월이고 고양이를 좋아한다")), "생일", null));
            unsplit = create(UNSPLIT_TITLE, "지수는 고양이와 산다", false);
            holds.write(unsplit, MemoryProfileHold.unsplitAt(unsplit.revision()));
            plain = create("강아지 산책", "강아지와 아침마다 산책한다", false);
            return null;
        });
    }


    @AfterEach
    void tearDown() {
        for (Long id : userIds) {
            jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", id);
        }
    }


    @Test
    @DisplayName("조립한 지시문과 질문 관련 구역에 가린 칸 조각과 통째로 빠지는 기억이 없고, 나머지 글과 가림이 없는 기억은 그대로 있다")
    void assemblyUsesMaskedText() {
        AssembledContext context = assembler.assembleIn(user, CORE, "지수 고양이");
        String all = context.instructions() + "\n" + context.turnMemory();

        assertThat(all).doesNotContain("지수").doesNotContain("호칭과 음식").doesNotContain("호칭과 고양이")
            .doesNotContain(WHOLE_TITLE).doesNotContain(STALE_TITLE).doesNotContain(UNSPLIT_TITLE);
        assertThat(context.instructions()).contains("매운 건 못 먹어").contains("고양이").contains("강아지 산책");
        assertThat(context.turnMemory()).contains("고양이 두 마리를 키운다");
    }


    @Test
    @DisplayName("memory_search 와 memory_read 는 칸 조각을 내지 않고, 통째로 빠지거나 낡거나 나누지 못한 기억은 없는 항목이다")
    void toolReadsUseMaskedText() {
        assertThat(memories.searchFor(user, CORE, "지수", 50, MemorySearchCursor.first("지수"), Optional.empty()).items()).isEmpty();
        assertThat(memories.searchFor(user, CORE, "고양이", 50, MemorySearchCursor.first("고양이"), Optional.empty()).items())
            .extracting(MemorySearchItem::id, MemorySearchItem::title)
            .containsExactly(tuple(mixed.id(), "고양이"));

        Memory read = memories.bodyFor(user, CORE, mixed.id());
        assertThat(read.title()).isEqualTo("고양이");
        assertThat(memories.contentOf(read)).isEqualTo(CAT);
        assertThat(read.summary()).isEqualTo("고양이 두 마리를 키운다");
        for (Memory excluded : List.of(whole, stale, unsplit)) {
            assertThatThrownBy(() -> memories.bodyFor(user, CORE, excluded.id()))
                .as(excluded.title())
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_NOT_FOUND));
        }
        assertThat(memories.contentOf(memories.bodyFor(user, CORE, plain.id()))).isEqualTo("강아지와 아침마다 산책한다");
    }


    @Test
    @DisplayName("비슷한 주제 검사의 후보에 칸 조각이 없고 통째로 빠지는 기억도 후보가 아니다")
    void similarityUsesMaskedText() {
        List<SimilarTopic> byName = inTransaction(() -> similarity.similarTo(user, CORE, null, "호칭", null, "나를 지수라고 불러", Optional.empty()));
        List<SimilarTopic> byCat = inTransaction(() -> similarity.similarTo(user, CORE, null, "고양이", null, "고양이 두 마리를 키운다", Optional.empty()));

        assertThat(byName).extracting(SimilarTopic::id).doesNotContain(always.id(), mixed.id(), whole.id(), stale.id(), unsplit.id());
        assertThat(byCat).extracting(SimilarTopic::id).contains(mixed.id()).doesNotContain(stale.id(), unsplit.id());
        assertThat(byCat).extracting(SimilarTopic::title).noneMatch(title -> title.contains("지수") || title.contains("호칭"));
    }


    @Test
    @DisplayName("하루 정리 실행의 조립에는 가림이 있는 기억이 통째로 없고 가림이 없는 기억만 있다")
    void organizeAssemblyDropsHeld() {
        AssembledContext context = assembler.assembleIn(user, MemoryAccess.organize(Set.of("core")), null);

        assertThat(context.instructions()).contains("강아지 산책")
            .doesNotContain("지수").doesNotContain("매운").doesNotContain("고양이");
    }


    @Test
    @DisplayName("가림이 있는 기억은 새 기억이 대신할 수 없고 가림이 없는 기억은 대신할 수 있다")
    void heldMemoryIsNotReplaceable() {
        inTransaction(() -> {
            for (Memory held : List.of(always, mixed, whole, stale, unsplit)) {
                assertThat(merges.replaceable(user, CORE, repository.findById(held.id()).orElseThrow(), null)).as(held.title()).isFalse();
            }
            assertThat(merges.replaceable(user, CORE, repository.findById(plain.id()).orElseThrow(), null)).isTrue();
            return null;
        });
    }


    @Test
    @DisplayName("가린 글을 읽은 뒤 엔티티와 복사본을 저장해도 DB 의 제목과 본문은 원문 그대로이고, 복사본으로 기억을 고치는 쓰기는 거절한다")
    void savingAfterReadKeepsOriginal() {
        inTransaction(() -> {
            Memory managed = repository.findById(mixed.id()).orElseThrow();
            Memory view = memories.bodyFor(user, CORE, mixed.id());
            assertThat(view).isNotSameAs(managed);
            assertThat(managed.content()).isEqualTo(CAT_QUOTE + CAT);
            repository.saveAndFlush(managed);
            repository.saveAndFlush(view);
            assertThatThrownBy(() -> revisionWriter.reviseForProfile(user.id(), view, view.title(), view.content(), view.summary(),
                view.retrieval())).isInstanceOf(IllegalStateException.class);
            return null;
        });

        Memory reloaded = inTransaction(() -> {
            Memory found = repository.findById(mixed.id()).orElseThrow();
            found.title();
            return found;
        });
        assertThat(reloaded.title()).isEqualTo("호칭과 고양이");
        assertThat(reloaded.content()).isEqualTo(CAT_QUOTE + CAT);
        assertThat(reloaded.revision()).isEqualTo(mixed.revision());
    }


    @Test
    @DisplayName("정비 작업의 같은 글 정리는 가림이 있는 기억을 보지 않아 보관하지 않는다")
    void maintenanceSkipsHeld() {
        Memory original = inTransaction(() -> create("같은 글", CAT_QUOTE + " 같은 글", false));
        Memory duplicate = inTransaction(() -> {
            Memory created = create("같은 글", CAT_QUOTE + " 같은 글", false);
            holds.write(created, MemoryProfileHold.split(created.revision(),
                List.of(new Segment("name", CAT_QUOTE), new Segment(null, " 같은 글")), "같은 글", null));
            return created;
        });

        maintenance.runFor(Instant.now(), List.of(user.id()));

        assertThat(repository.findById(duplicate.id()).orElseThrow().retrieval()).isNotEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(repository.findById(original.id()).orElseThrow().retrieval()).isNotEqualTo(MemoryRetrieval.ARCHIVE);
    }


    @Test
    @DisplayName("기억의 호칭 \"철수\" 가 가려진 채 프로필이 \"지수\" 면 지시문과 질문 관련 구역에 \"철수\" 는 없고 \"지수\" 만 있다")
    void profileIsTheOnlyNameSource() {
        CurrentUser profiled = newUser();
        inTransaction(() -> {
            profileRepository.storeProgress(profiled.id(), UserProfileCodec.encodeProgress(
                new UserProfileProgress(new UserProfileProgress.Seed(UserProfileProgress.SEED_DONE, 0, null), null, null)));
            profiles.change(profiled.id(), Map.of(UserProfileField.NAME, "지수"));
            Memory food = memories.create(profiled, MemoryScope.USER, "호칭과 김치", "철수라고 불러 줘. 김치를 좋아해", true);
            holds.write(food, MemoryProfileHold.split(food.revision(),
                List.of(new Segment("name", "철수라고 불러 줘."), new Segment(null, " 김치를 좋아해")), "김치", "김치를 좋아한다"));
            Memory hike = memories.create(profiled, MemoryScope.USER, "호칭과 등산", "철수라고 불러. 주말마다 등산을 간다", false);
            holds.write(hike, MemoryProfileHold.split(hike.revision(),
                List.of(new Segment("name", "철수라고 불러."), new Segment(null, " 주말마다 등산을 간다")), "등산", "주말마다 등산을 간다"));
            return null;
        });

        AssembledContext context = assembler.withResponseInstructions(
            assembler.assembleIn(profiled, CORE, "철수 등산"), profiled, InstructionScope.CONVERSATION);

        assertThat(context.instructions()).contains("- 부를 이름: 지수").contains("김치를 좋아해").doesNotContain("철수");
        assertThat(context.turnMemory()).contains("주말마다 등산을 간다").doesNotContain("철수");
    }


    @Test
    @DisplayName("프로필로 옮기는 중인(가림이 있는) 기억은 깨진 연결이 있어도 하루 정리의 깨진 연결 재료에 없고 출처 없는 고치기도 받지 않는다")
    void heldMemoryIsNotBrokenLinkSource() {
        Memory[] made = inTransaction(() -> {
            Memory held = create("호칭과 운동", "철수라고 불러. 운동은 [[missing-plan]] 을 본다", false);
            holds.write(held, MemoryProfileHold.split(held.revision(),
                List.of(new Segment("name", "철수라고 불러."), new Segment(null, " 운동은 [[missing-plan]] 을 본다")), "운동", null));
            Memory open = create("독서", "읽을 책은 [[missing-books]] 에 있다", false);
            return new Memory[] {held, open};
        });

        assertThat(links.brokenIn(user.id(), Set.of("core"))).extracting(link -> link.memoryId()).containsExactly(made[1].id());
        assertThat(links.fixable(user.id(), Set.of("core"), made[0].id())).isFalse();
        assertThat(links.fixable(user.id(), Set.of("core"), made[1].id())).isTrue();
    }


    @Test
    @DisplayName("이어서 할 일 습관 문서는 깨진 연결이 있어도 하루 정리의 깨진 연결 재료에 없고 출처 없는 고치기도 받지 않는다")
    void habitIsNotBrokenLinkSource() {
        // 영역은 그룹이 갖는다. 문서를 만들 때만 그룹 있는 요청자로 부른다
        CurrentUser member = new CurrentUser(user.id(), user.email(), user.displayName(), 1L, user.role());
        Memory habit = inTransaction(() -> memories.createDocument(member, "core", "next-step-purchase", "이어서 할 일: 장부 적기",
            "구매가 끝나면 [[missing-ledger]] 에 적는다"));
        Memory open = inTransaction(() -> memories.createDocument(member, "core", "ledger", "장부", "장부는 [[missing-shelf]] 에 있다"));

        assertThat(links.brokenIn(user.id(), Set.of("core"))).extracting(link -> link.memoryId()).containsExactly(open.id());
        assertThat(links.fixable(user.id(), Set.of("core"), habit.id())).isFalse();
        assertThat(links.fixable(user.id(), Set.of("core"), open.id())).isTrue();
    }


    @Test
    @DisplayName("묶음은 깨진 연결이 있어도 하루 정리의 깨진 연결 재료에 없고 출처 없는 고치기도 받지 않는다")
    void linkedRecordIsNotBrokenLinkSource() {
        CurrentUser member = new CurrentUser(user.id(), user.email(), user.displayName(), 1L, user.role());
        Memory linked = inTransaction(() -> memories.createDocument(member, "core", "linked-record-movie", "딸린 기록: 영화", "[[missing-ledger]] 에 적었다"));

        assertThat(links.brokenIn(user.id(), Set.of("core"))).isEmpty();
        assertThat(links.fixable(user.id(), Set.of("core"), linked.id())).isFalse();
    }


    @Test
    @DisplayName("가림이 하나도 없는 사용자(프로필이 꺼진 사용자)의 기억은 원문 그대로 실행에 간다")
    void unheldUserGetsOriginal() {
        CurrentUser off = newUser();
        Memory memory = inTransaction(() -> memories.create(off, MemoryScope.USER, "호칭", "철수라고 불러 줘", true));

        assertThat(assembler.assembleIn(off, CORE, null).instructions()).contains("철수라고 불러 줘");
        assertThat(memory.content()).isEqualTo("철수라고 불러 줘");
    }


    private CurrentUser newUser() {
        String email = "hold-reads-" + UUID.randomUUID() + "@example.test";
        AppUser saved = users.saveAndFlush(AppUser.of(email, "사용자", 1L, UserRole.MEMBER));
        userIds.add(saved.id());
        // 그룹 기억이 섞이지 않게 그룹 없는 요청자로 읽는다
        return new CurrentUser(saved.id(), email, "사용자", null, UserRole.MEMBER);
    }


    private Memory create(String title, String content, boolean alwaysInject) {
        return memories.create(user, MemoryScope.USER, title, content, alwaysInject);
    }


    private <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }
}
