package com.bifos.assistant.memory.userprofile;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.memory.userprofile.application.UserProfileOnboarding;
import com.bifos.assistant.memory.userprofile.application.UserProfileSeeding;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.application.dto.SeedBatch;
import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Slot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.SlotState;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress.Retry;
import com.bifos.assistant.memory.userprofile.infra.UserProfileCodec;
import com.bifos.assistant.memory.userprofile.infra.repository.UserProfileRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * 처음 나누기와 다시 나누기의 대상 고르기, 결과 검사, 적기를 모델 없이 결과 블록 글로 본다(docs/features/memory/user-profile/design.md 의 「처음
 * 나누기(PR2)」, 「다시 나누기」). 모든 값은 합성이다.
 */
@BackendIntegrationTest
@Transactional
class UserProfileSeedingTest {

    private static final String NAME_QUOTE = "지수라고 불러 줘.";
    private static final String FOOD = "매운 건 못 먹어";
    private static final String HABIT_TITLE = "이어서 할 일: 장부 적기";

    @Autowired
    UserProfileSeeding seeding;

    @Autowired
    UserProfileService profiles;

    @Autowired
    UserProfileOnboarding onboarding;

    @Autowired
    UserProfileRepository profileRepository;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryProfileHolds holds;

    @Autowired
    MemoryExecutionReads executionReads;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    EntityManager entityManager;

    @Autowired
    Clock clock;

    private CurrentUser user;


    @BeforeEach
    void setUp() {
        user = newUser();
    }


    @Test
    @DisplayName("본문에 없는 구절과 겹치는 구절은 받지 않고 다시 볼 기억에 넣으며, 세 번 실패한 기억은 unsplit 가림으로 실행에서 통째로 빠지고 처음 나누기는 끝난다")
    void rejectsBadQuotesThenUnsplits() {
        Memory memory = memoryService.create(user, MemoryScope.USER, "호칭과 음식", NAME_QUOTE + " " + FOOD, true);

        SeedBatch first = seeding.next(user.id()).orElseThrow();
        assertThat(first.entries()).extracting(SeedBatch.Entry::memoryId).containsExactly(memory.id());
        assertThat(seeding.receive(first, block(memory, "{\"field\":\"name\",\"text\":\"철수라고 불러\"}", "{\"name\":\"철수\"}"))).isNull();
        assertThat(progress().seed().retry()).containsExactly(new Retry(memory.id(), 1));
        assertThat(holds.holdOf(memory)).as("받지 않은 기억은 가리지 않는다").isEmpty();

        SeedBatch second = seeding.next(user.id()).orElseThrow();
        assertThat(second.entries()).extracting(SeedBatch.Entry::memoryId).containsExactly(memory.id());
        seeding.receive(second, block(memory, "{\"field\":\"name\",\"text\":\"지수라고 불러\"},{\"field\":\"name\",\"text\":\"라고 불러 줘.\"}",
            "{\"name\":\"지수\"}"));
        assertThat(progress().seed().retry()).as("겹치는 구절도 받지 않는다").containsExactly(new Retry(memory.id(), 2));

        SeedBatch third = seeding.next(user.id()).orElseThrow();
        seeding.receive(third, block(memory, "{\"field\":\"name\",\"text\":\"" + NAME_QUOTE + "\"}", "{}"));

        MemoryProfileHold hold = holds.holdOf(memory).orElseThrow();
        assertThat(hold.unsplit()).isTrue();
        assertThat(progress().seed().retry()).isEmpty();
        assertThat(executionReads.forExecution(List.of(reload(memory)), false)).as("나누지 못한 기억은 실행에서 통째로 빠진다").isEmpty();
        assertThat(seeding.next(user.id())).as("나누지 못한 기억을 기다리지 않고 끝낸다").isEmpty();
        assertThat(profiles.active(user.id())).isTrue();
    }


    @Test
    @DisplayName("같은 칸의 값이 다른 두 기억이면 더 최근에 고친 기억의 값으로 확인 전 칸을 채우고 memoryIds 에 두 기억을 모두 적으며 둘 다 가린다")
    void newestValueWinsAndKeepsBothIds() {
        Memory older = memoryService.create(user, MemoryScope.USER, "호칭", "철수라고 불러.", false);
        Memory newer = memoryService.create(user, MemoryScope.USER, "새 호칭", "지수라고 불러.", false);
        Instant base = Instant.parse("2026-11-01T00:00:00Z");
        touch(older, base);
        touch(newer, base.plus(Duration.ofDays(3)));

        SeedBatch batch = seeding.next(user.id()).orElseThrow();
        String output = "다 봤다.\n<profile-seed>\n[" + item(reload(older), "{\"field\":\"name\",\"text\":\"철수라고 불러.\"}", "{\"name\":\"철수\"}")
            + "," + item(reload(newer), "{\"field\":\"name\",\"text\":\"지수라고 불러.\"}", "{\"name\":\"지수\"}") + "]\n</profile-seed>";
        assertThat(seeding.receive(batch, output)).isNull();

        Slot slot = profiles.read(user.id()).profile().slot(UserProfileField.NAME).orElseThrow();
        assertThat(slot.value()).isEqualTo("지수");
        assertThat(slot.state()).isEqualTo(SlotState.PENDING);
        assertThat(slot.memoryIds()).containsExactly(older.id(), newer.id());
        assertThat(slot.sourceUpdatedAt()).isEqualTo(base.plus(Duration.ofDays(3)));
        assertThat(holds.holdOf(reload(older)).orElseThrow().whole()).isTrue();
        assertThat(holds.holdOf(reload(newer)).orElseThrow().whole()).isTrue();
    }


    @Test
    @DisplayName("기억 「커리어: 현재 경력」 의 지금 회사 문장은 work 칸으로 가고 경력 이력 문장은 나머지 조각으로 실행에 남는다(REQ12)")
    void careerCurrentCompanyMovesToWork() {
        String now = "지금 오름회사 백엔드 개발자로 일한다.";
        String history = " 2019년부터 2023년까지 바람회사에서 결제 서버를 만들었다.";
        Memory career = memoryService.create(user, MemoryScope.USER, "커리어: 현재 경력", now + history, false);

        SeedBatch batch = seeding.next(user.id()).orElseThrow();
        seeding.receive(batch, block(career, "{\"field\":\"work\",\"text\":\"" + now + "\"}",
            "{\"work\":{\"job\":\"백엔드 개발자\",\"company\":\"오름회사\"}}", "커리어: 현재 경력", "바람회사 결제 서버 경력"));

        MemoryProfileHold hold = holds.holdOf(reload(career)).orElseThrow();
        assertThat(hold.heldFields()).containsExactly("work");
        assertThat(hold.visibleText()).isEqualTo(history).doesNotContain("오름회사");
        Memory view = executionReads.forExecution(List.of(reload(career)), false).getFirst();
        assertThat(view.content()).contains("바람회사").doesNotContain("오름회사");
        UserProfile profile = profiles.read(user.id()).profile();
        assertThat(profile.value(UserProfileField.WORK, Work.class)).contains(new Work("백엔드 개발자", "오름회사"));
        assertThat(profile.stateOf(UserProfileField.WORK)).isEqualTo("PENDING");
    }


    @Test
    @DisplayName("본문 차례대로 넘어가 처음 나누기를 다 본 뒤, 시작한 때보다 뒤에 고친 가림 없는 기억을 한 번 더 보고 그다음에 끝낸다")
    void rechecksMemoriesChangedAfterStart() {
        Memory memory = memoryService.create(user, MemoryScope.USER, "음식", FOOD, false);
        SeedBatch first = seeding.next(user.id()).orElseThrow();
        seeding.receive(first, "<profile-seed>[]</profile-seed>");
        Instant startedAt = progress().seed().startedAt();
        memoryService.update(user, memory.id(), FOOD + " " + NAME_QUOTE, MemoryRetrieval.SEARCH);
        touch(memory, startedAt.plusSeconds(60));

        SeedBatch recheck = seeding.next(user.id()).orElseThrow();
        assertThat(recheck.entries()).extracting(SeedBatch.Entry::memoryId).containsExactly(memory.id());
        assertThat(recheck.recheckCursorAfter()).isEqualTo(memory.id());
        assertThat(profiles.active(user.id())).isFalse();
        seeding.receive(recheck, block(reload(memory), "{\"field\":\"name\",\"text\":\"" + NAME_QUOTE + "\"}", "{\"name\":\"지수\"}", "음식",
            "매운 것을 못 먹는다"));

        assertThat(holds.holdOf(reload(memory)).orElseThrow().heldFields()).containsExactly("name");
        assertThat(seeding.next(user.id())).isEmpty();
        assertThat(profiles.active(user.id())).isTrue();
    }


    @Test
    @DisplayName("기억이 없는 사용자와 평가 전용 사용자는 모델 없이 바로 DONE 이고, 기억이 없는 새 사용자는 첫 접속부터 온보딩이 뜬다")
    void emptyAndEvaluationUsersFinishWithoutModel() {
        assertThat(seeding.next(user.id())).isEmpty();
        assertThat(profiles.active(user.id())).isTrue();

        CurrentUser evaluation = newUser();
        memoryService.create(evaluation, MemoryScope.USER, "호칭", NAME_QUOTE, true);
        users.markEvaluation(evaluation.id(), clock.instant());
        assertThat(seeding.next(evaluation.id())).isEmpty();
        assertThat(profiles.active(evaluation.id())).isTrue();

        CurrentUser fresh = newUser();
        assertThat(onboarding.visit(fresh.id()).autoOpen()).isTrue();
        assertThat(profiles.active(fresh.id())).isTrue();

        CurrentUser withMemory = newUser();
        memoryService.create(withMemory, MemoryScope.USER, "호칭", NAME_QUOTE, true);
        assertThat(onboarding.visit(withMemory.id()).autoOpen()).as("나눌 기억이 있으면 접속에서 켜지 않는다").isFalse();
        assertThat(profileRepository.findProgress(withMemory.id())).isEmpty();
    }


    @Test
    @DisplayName("다시 나누기는 앞 가림에 있던 칸만 가리고 사용자가 새로 쓴 다른 칸 구절은 나머지로 두며, 프로필 값은 바꾸지 않고 가린 칸의 memoryIds 에 기억을 더한다")
    void resplitKeepsOnlyPreviousFields() {
        done();
        Memory memory = heldMemory(List.of());
        storeProfile(UserProfile.empty().with(UserProfileField.NAME, new Slot("지수", SlotState.PENDING, List.of(), null)));
        memoryService.update(user, memory.id(), NAME_QUOTE + " 오름회사에 다닌다. " + FOOD, MemoryRetrieval.SEARCH);

        SeedBatch batch = seeding.next(user.id()).orElseThrow();
        assertThat(batch.resplit()).isTrue();
        assertThat(batch.entries().getFirst().fields()).containsExactly("name");
        seeding.receive(batch, block(reload(memory), "{\"field\":\"name\",\"text\":\"" + NAME_QUOTE + "\"},{\"field\":\"work\",\"text\":\"오름회사에 다닌다.\"}",
            "{}", "음식", "매운 것을 못 먹는다"));

        MemoryProfileHold hold = holds.holdOf(reload(memory)).orElseThrow();
        assertThat(hold.stale(reload(memory).revision())).isFalse();
        assertThat(hold.heldFields()).containsExactly("name");
        assertThat(hold.visibleText()).contains("오름회사에 다닌다.", FOOD).doesNotContain("지수");
        UserProfile profile = profiles.read(user.id()).profile();
        assertThat(profile.slots()).as("다시 나누기는 프로필 값을 바꾸지 않는다").containsOnlyKeys(UserProfileField.NAME);
        assertThat(profile.slot(UserProfileField.NAME).orElseThrow().value()).isEqualTo("지수");
        assertThat(profile.slot(UserProfileField.NAME).orElseThrow().memoryIds()).containsExactly(memory.id());
        assertThat(seeding.next(user.id())).isEmpty();
    }


    @Test
    @DisplayName("다시 나누는 동안 사용자가 기억을 또 고치고 모델이 결과에서 그 기억을 빼면 옛 본문의 판단으로 가림을 지우지 않고 다음 차례가 새 본문을 다시 본다")
    void omittedResplitKeepsHoldWhenMemoryChanged() {
        done();
        Memory memory = heldMemory(List.of());
        storeProfile(UserProfile.empty().with(UserProfileField.NAME, new Slot("지수", SlotState.PENDING, List.of(), null)));
        memoryService.update(user, memory.id(), FOOD + " 그리고 단 것도.", MemoryRetrieval.SEARCH);

        SeedBatch batch = seeding.next(user.id()).orElseThrow();
        assertThat(batch.resplit()).isTrue();
        memoryService.update(user, memory.id(), NAME_QUOTE + " " + FOOD, MemoryRetrieval.SEARCH);
        seeding.receive(batch, "<profile-seed>[]</profile-seed>");

        Memory after = reload(memory);
        MemoryProfileHold hold = holds.holdOf(after).orElseThrow();
        assertThat(hold.stale(after.revision())).as("가림이 남아 실행에서 그 기억 전체가 빠진다").isTrue();
        assertThat(seeding.next(user.id())).as("다음 차례가 새 본문을 다시 나눈다").isPresent();
    }


    @Test
    @DisplayName("나누지 못한(unsplit) 기억을 사용자가 고쳐 다시 나누면 확인 전이고 값이 있는 칸만 가리고 그 칸 memoryIds 에 기억을 더하며, 이어 그 칸을 확인하면 조각이 지워져 가림이 풀린다")
    void resplitOfUnsplitHoldsPendingOnlyAndConfirmReleases() {
        done();
        Memory memory = memoryService.create(user, MemoryScope.USER, "호칭과 음식", NAME_QUOTE + " " + FOOD, true);
        holds.write(memory, MemoryProfileHold.unsplitAt(memory.revision()));
        storeProfile(UserProfile.empty()
            .with(UserProfileField.NAME, new Slot("지수", SlotState.PENDING, List.of(), null))
            .with(UserProfileField.WORK, Slot.confirmed(new Work("백엔드 개발자", "오름회사"))));
        String content = NAME_QUOTE + " 오름회사에 다닌다. " + FOOD;
        memoryService.update(user, memory.id(), content, MemoryRetrieval.SEARCH);

        SeedBatch batch = seeding.next(user.id()).orElseThrow();
        assertThat(batch.resplit()).isTrue();
        assertThat(batch.entries().getFirst().fields()).as("확인한 칸과 빈 칸은 보지 않는다").containsExactly("name");
        seeding.receive(batch, block(reload(memory), "{\"field\":\"name\",\"text\":\"" + NAME_QUOTE
            + "\"},{\"field\":\"work\",\"text\":\"오름회사에 다닌다.\"}", "{}", "음식", "매운 것을 못 먹는다"));

        MemoryProfileHold hold = holds.holdOf(reload(memory)).orElseThrow();
        assertThat(hold.unsplit()).isFalse();
        assertThat(hold.heldFields()).containsExactly("name");
        assertThat(hold.visibleText()).contains("오름회사에 다닌다.", FOOD);
        assertThat(profiles.read(user.id()).profile().slot(UserProfileField.NAME).orElseThrow().memoryIds()).containsExactly(memory.id());

        profiles.confirm(user.id(), UserProfileField.NAME);

        assertThat(holds.holdOf(reload(memory))).as("확인이 그 기억의 호칭 조각을 지워 가림이 풀린다").isEmpty();
        assertThat(reload(memory).content()).doesNotContain("지수").contains("오름회사에 다닌다.", FOOD);
    }


    @Test
    @DisplayName("다시 나누기는 이미 확인한 칸을 앞 가림에 있었어도 가리지 않고, 볼 칸이 없으면 모델 없이 가림을 지운다")
    void resplitSkipsConfirmedField() {
        done();
        Memory memory = heldMemory(List.of());
        storeProfile(UserProfile.empty().with(UserProfileField.NAME, Slot.confirmed("지수")));
        memoryService.update(user, memory.id(), NAME_QUOTE + " " + FOOD + "!", MemoryRetrieval.SEARCH);

        assertThat(seeding.next(user.id())).as("볼 칸이 없어 모델을 부르지 않는다").isEmpty();

        assertThat(holds.holdOf(reload(memory))).isEmpty();
        assertThat(reload(memory).content()).isEqualTo(NAME_QUOTE + " " + FOOD + "!");
        assertThat(profiles.read(user.id()).profile().slot(UserProfileField.NAME).orElseThrow().state()).isEqualTo(SlotState.CONFIRMED);
    }


    @Test
    @DisplayName("다시 나누기가 세 번 실패해 unsplit 으로 덮여도 낡은 동안 확인한 칸(resolved)을 이어 가서, 다시 고친 뒤 나누면 그 칸을 가리지 않고 조각을 지운다")
    void unsplitAfterResplitKeepsResolved() {
        done();
        Memory memory = heldMemory(List.of("name"));
        storeProfile(UserProfile.empty().with(UserProfileField.NAME, Slot.confirmed("지수")));
        memoryService.update(user, memory.id(), NAME_QUOTE + " " + FOOD + "!", MemoryRetrieval.SEARCH);

        for (int i = 0; i < UserProfileSeeding.TRIES_MAX; i++) {
            SeedBatch batch = seeding.next(user.id()).orElseThrow();
            assertThat(batch.entries().getFirst().fields()).containsExactly("name");
            seeding.receive(batch, block(reload(memory), "{\"field\":\"name\",\"text\":\"철수라고 불러\"}", "{}"));
        }
        MemoryProfileHold unsplit = holds.holdOf(reload(memory)).orElseThrow();
        assertThat(unsplit.unsplit()).isTrue();
        assertThat(unsplit.resolved()).containsExactly("name");

        memoryService.update(user, memory.id(), NAME_QUOTE + " " + FOOD + "!!", MemoryRetrieval.SEARCH);
        SeedBatch batch = seeding.next(user.id()).orElseThrow();
        assertThat(batch.entries().getFirst().fields()).containsExactly("name");
        seeding.receive(batch, block(reload(memory), "{\"field\":\"name\",\"text\":\"" + NAME_QUOTE + "\"}", "{}", "음식", "매운 것"));

        assertThat(holds.holdOf(reload(memory))).as("확인한 칸을 다시 가리지 않는다").isEmpty();
        assertThat(reload(memory).content()).isEqualTo(FOOD + "!!");
        assertThat(profiles.read(user.id()).profile().slot(UserProfileField.NAME).orElseThrow().memoryIds()).isEmpty();
    }


    @Test
    @DisplayName("값 검사로 회사 칸을 풀어도 가림의 제목과 요약은 모델 값이라 원래 제목의 호칭이 실행에 나가지 않고, 호칭을 고친 뒤에도 옛 호칭이 남지 않는다")
    void releasedFieldKeepsModelTitle() {
        Memory memory = memoryService.create(user, MemoryScope.USER, "호칭 지수, 회사 오름", NAME_QUOTE + " 오름회사에 다닌다. " + FOOD, true);

        SeedBatch batch = seeding.next(user.id()).orElseThrow();
        seeding.receive(batch, block(memory, "{\"field\":\"name\",\"text\":\"" + NAME_QUOTE + "\"},{\"field\":\"work\",\"text\":\"오름회사에 다닌다.\"}",
            "{\"name\":\"지수\",\"work\":\"회사\"}", "음식", "매운 것을 못 먹는다"));

        Memory reloaded = reload(memory);
        MemoryProfileHold hold = holds.holdOf(reloaded).orElseThrow();
        assertThat(hold.heldFields()).containsExactly("name");
        assertThat(hold.visibleText()).contains("오름회사에 다닌다.");
        assertThat(hold.title()).isEqualTo("음식");
        assertThat(profiles.read(user.id()).profile().slot(UserProfileField.WORK)).as("값이 없는 칸은 채우지 않는다").isEmpty();
        done();
        assertThat(executionReads.forExecution(List.of(reloaded), false)).allSatisfy(view -> {
            assertThat(view.title()).doesNotContain("지수");
            assertThat(view.content()).doesNotContain("지수");
        });

        profiles.change(user.id(), Map.of(UserProfileField.NAME, "철수"));

        Memory after = reload(memory);
        assertThat(after.title()).doesNotContain("지수").isEqualTo("음식");
        assertThat(after.content()).doesNotContain("지수").contains("오름회사에 다닌다.");
        assertThat(holds.holdOf(after)).isEmpty();
    }


    @Test
    @DisplayName("다시 나누기에서 앞 칸 구절이 없어졌으면 그 칸을 빼고, 낡은 동안 확인으로 정해진 칸은 칸 조각 지우기처럼 바로 지운다")
    void resplitAppliesResolvedAndDropsMissingFields() {
        done();
        Memory gone = heldMemory(List.of());
        memoryService.update(user, gone.id(), FOOD + " 그리고 단 것도.", MemoryRetrieval.SEARCH);
        Memory resolved = heldMemory(List.of("name"));
        memoryService.update(user, resolved.id(), NAME_QUOTE + " " + FOOD + "!", MemoryRetrieval.SEARCH);

        SeedBatch batch = seeding.next(user.id()).orElseThrow();
        String output = "<profile-seed>[" + item(reload(resolved), "{\"field\":\"name\",\"text\":\"" + NAME_QUOTE + "\"}", "{}", "음식", "매운 것")
            + "]</profile-seed>";
        seeding.receive(batch, output);

        assertThat(holds.holdOf(reload(gone))).as("가린 칸이 남지 않으면 가림을 지운다").isEmpty();
        assertThat(holds.holdOf(reload(resolved))).isEmpty();
        assertThat(reload(resolved).content()).isEqualTo(FOOD + "!");
    }


    @Test
    @DisplayName("이어서 할 일 습관 문서는 처음 나누기의 묶음에 들지 않고, 결과가 그 문서를 가리키거나 세 번 실패해도 가리지 않아 사람이 시작한 실행의 문맥에 그대로 보인다")
    void seedNeverReadsNorHoldsHabit() {
        Memory habit = habit();
        Memory other = memoryService.create(user, MemoryScope.USER, "음식", FOOD, false);
        assertThat(humanInstructions()).as("나누기 전").contains(HABIT_TITLE);

        SeedBatch batch = seeding.next(user.id()).orElseThrow();
        assertThat(batch.entries()).extracting(SeedBatch.Entry::memoryId).containsExactly(other.id());

        // 고른 뒤 적을 때도 막는다. 습관 문서를 담은 묶음을 만들어 검사에 세 번 실패시킨다
        SeedBatch forged = new SeedBatch(user.id(), false,
            List.of(new SeedBatch.Entry(habit.id(), habit.revision(), habit.title(), habit.summary(), habit.content(), List.of("name"))), null, null);
        for (int i = 0; i < UserProfileSeeding.TRIES_MAX; i++) {
            seeding.receive(forged, block(habit, "{\"field\":\"name\",\"text\":\"본문에 없는 구절\"}", "{\"name\":\"지수\"}"));
        }
        seeding.receive(forged, block(habit, "{\"field\":\"name\",\"text\":\"" + NAME_QUOTE + "\"}", "{\"name\":\"지수\"}", "장부", "장부"));
        assertThat(holds.holdOf(reload(habit))).isEmpty();
        assertThat(progress().seed().retry()).isEmpty();

        seeding.receive(seeding.next(user.id()).orElseThrow(), "<profile-seed>[]</profile-seed>");
        assertThat(seeding.next(user.id())).isEmpty();
        assertThat(profiles.active(user.id())).isTrue();
        assertThat(humanInstructions()).as("나누기를 끝낸 뒤").contains(HABIT_TITLE);
    }


    @Test
    @DisplayName("기억이 이어서 할 일 습관 문서뿐이면 나눌 기억이 없는 사용자처럼 모델 없이 끝난다")
    void onlyHabitFinishesWithoutModel() {
        habit();

        assertThat(seeding.next(user.id())).isEmpty();
        assertThat(profiles.active(user.id())).isTrue();
        assertThat(humanInstructions()).contains(HABIT_TITLE);
    }


    @Test
    @DisplayName("기억이 묶음뿐이면 나눌 기억이 없는 사용자처럼 모델 없이 끝나고 묶음을 가리지 않는다")
    void onlyLinkedRecordFinishesWithoutModel() {
        CurrentUser member = new CurrentUser(user.id(), user.email(), user.displayName(), 1L, user.role());
        Memory linked = memoryService.createDocument(member, "core", "linked-record-movie", "딸린 기록: 영화", NAME_QUOTE);

        assertThat(seeding.next(user.id())).isEmpty();
        assertThat(profiles.active(user.id())).isTrue();
        assertThat(holds.holdOf(reload(linked))).isEmpty();
    }


    @Test
    @DisplayName("다시 나누기도 이어서 할 일 습관 문서를 묶음에 넣지 않고 그 문서의 가림을 새로 적지 않는다")
    void resplitSkipsHabit() {
        done();
        storeProfile(UserProfile.empty().with(UserProfileField.NAME, new Slot("지수", SlotState.PENDING, List.of(), null)));
        Memory habit = habit();
        // 가림이 있을 수 없는 문서다. 다시 나누기의 대상 고르기만 보려고 낡은 가림을 직접 넣는다
        MemoryProfileHold stale = MemoryProfileHold.unsplitAt(habit.revision() - 1);
        holds.write(habit, stale);

        assertThat(seeding.next(user.id())).isEmpty();

        SeedBatch forged = new SeedBatch(user.id(), true,
            List.of(new SeedBatch.Entry(habit.id(), habit.revision(), habit.title(), habit.summary(), habit.content(), List.of("name"))), null, null);
        seeding.receive(forged, block(habit, "{\"field\":\"name\",\"text\":\"" + NAME_QUOTE + "\"}", "{}", "장부", "장부"));
        assertThat(holds.holdOf(reload(habit)).orElseThrow().revision()).isEqualTo(stale.revision());
    }


    private Memory habit() {
        return memoryService.createDocument(user, "core", "next-step-purchase", HABIT_TITLE, "구매 뒤 장부 적기를 제안하지 않는다. " + NAME_QUOTE);
    }


    /** 사람이 시작한 실행이 받는 지시문이다. */
    private String humanInstructions() {
        return assembler.assembleIn(user, MemoryAccess.owner().startedBy(false), null).instructions();
    }


    private Memory heldMemory(List<String> resolved) {
        Memory memory = memoryService.create(user, MemoryScope.USER, "호칭과 음식", NAME_QUOTE + " " + FOOD, true);
        MemoryProfileHold split = MemoryProfileHold.split(memory.revision(),
            List.of(new Segment("name", NAME_QUOTE), new Segment(null, " " + FOOD)), "음식", "매운 것을 못 먹는다");
        holds.write(memory, new MemoryProfileHold(split.revision(), split.segments(), split.title(), split.summary(), resolved, false));
        return memory;
    }


    private void storeProfile(UserProfile profile) {
        profileRepository.storeText(user.id(), UserProfileCodec.encodeProfile(profile), null);
    }


    private void done() {
        profileRepository.storeProgress(user.id(), UserProfileCodec.encodeProgress(
            new UserProfileProgress(new UserProfileProgress.Seed(UserProfileProgress.SEED_DONE, 0, null), null, null)));
    }


    private static String block(Memory memory, String quotes, String values) {
        return block(memory, quotes, values, "", "");
    }


    private static String block(Memory memory, String quotes, String values, String title, String summary) {
        return "나눴다.\n<profile-seed>\n[" + item(memory, quotes, values, title, summary) + "]\n</profile-seed>";
    }


    private static String item(Memory memory, String quotes, String values) {
        return item(memory, quotes, values, "", "");
    }


    private static String item(Memory memory, String quotes, String values, String title, String summary) {
        return "{\"id\":" + memory.id() + ",\"revision\":" + memory.revision() + ",\"quotes\":[" + quotes + "],\"values\":" + values
            + ",\"title\":\"" + title + "\",\"summary\":\"" + summary + "\"}";
    }


    private void touch(Memory memory, Instant at) {
        memories.flush();
        jdbc.update("UPDATE memory SET updated_at = ? WHERE id = ?", Timestamp.from(at), memory.id());
        entityManager.clear();
    }


    private Memory reload(Memory memory) {
        memories.flush();
        entityManager.clear();
        return memories.findById(memory.id()).orElseThrow();
    }


    private UserProfileProgress progress() {
        return UserProfileCodec.decodeProgress(profileRepository.findProgress(user.id()).orElse(null));
    }


    private CurrentUser newUser() {
        String email = "seeding-" + UUID.randomUUID() + "@example.test";
        AppUser saved = users.saveAndFlush(AppUser.of(email, "사용자", 1L, UserRole.MEMBER));
        return new CurrentUser(saved.id(), email, "사용자", 1L, UserRole.MEMBER);
    }
}
