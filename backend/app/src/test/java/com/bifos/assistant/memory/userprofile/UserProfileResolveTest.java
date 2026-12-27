package com.bifos.assistant.memory.userprofile;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.memory.userprofile.application.UserProfileOnboarding;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Slot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.SlotState;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import com.bifos.assistant.memory.userprofile.infra.UserProfileCodec;
import com.bifos.assistant.memory.userprofile.infra.repository.UserProfileRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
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
 * 확인 전 프로필 칸의 확인, 고침, 지움, 건너뛰기와 기억 화면의 고침, 지움이 기억의 칸 조각을 어떻게 바꾸는지 본다(docs/features/memory/user-profile/design.md
 * 의 「확인과 고침, 지우기, 건너뛰기(PR2)」 표).
 */
@BackendIntegrationTest
@Transactional
class UserProfileResolveTest {

    private static final String NAME_QUOTE = "지수라고 불러 줘.";
    private static final String FOOD = "매운 건 못 먹어";

    @Autowired
    UserProfileService profiles;

    @Autowired
    UserProfileOnboarding onboarding;

    @Autowired
    UserProfileRepository profileRepository;

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryRepository memoryRepository;

    @Autowired
    MemoryProfileHolds holds;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    private CurrentUser user;


    @BeforeEach
    void setUp() {
        String email = "resolve-" + UUID.randomUUID() + "@example.test";
        AppUser saved = users.saveAndFlush(AppUser.of(email, "사용자", 1L, UserRole.MEMBER));
        user = new CurrentUser(saved.id(), email, "사용자", 1L, UserRole.MEMBER);
        profileRepository.storeProgress(user.id(), UserProfileCodec.encodeProgress(
            new UserProfileProgress(new UserProfileProgress.Seed(UserProfileProgress.SEED_DONE, 0, null), null, null)));
    }


    /** "지수라고 불러 줘. 매운 건 못 먹어" 를 호칭 조각과 나머지로 가린 기억이다. */
    private Memory mixedMemory() {
        Memory memory = memories.create(user, MemoryScope.USER, "호칭과 음식", NAME_QUOTE + " " + FOOD, true);
        holds.write(memory, MemoryProfileHold.split(memory.revision(),
            List.of(new Segment("name", NAME_QUOTE), new Segment(null, " " + FOOD)), "음식", "매운 것을 못 먹는다"));
        return memory;
    }


    /** "지수라고 불러 줘." 뿐인 기억이다. */
    private Memory wholeMemory(String quote) {
        Memory memory = memories.create(user, MemoryScope.USER, "호칭", quote, true);
        holds.write(memory, MemoryProfileHold.split(memory.revision(), List.of(new Segment("name", quote)), "", null));
        return memory;
    }


    private void pending(UserProfileField field, Object value, Long... memoryIds) {
        UserProfile profile = UserProfile.empty()
            .with(field, new Slot(value, SlotState.PENDING, List.of(memoryIds), Instant.parse("2026-12-01T00:00:00Z")));
        profileRepository.storeText(user.id(), UserProfileCodec.encodeProfile(profile), null);
    }


    private Memory reload(Memory memory) {
        memoryRepository.flush();
        return memoryRepository.findById(memory.id()).orElseThrow();
    }


    private List<String> reasons(Memory memory) {
        return jdbc.queryForList("SELECT reason FROM memory_revision WHERE memory_id = ? ORDER BY revision", String.class, memory.id());
    }


    @Test
    @DisplayName("확인하면 칸이 확인한 값이 되고, 섞인 기억은 호칭 조각만 빠지며 제목과 요약이 가림의 값으로 바뀌고 가림이 지워진다")
    void confirmRemovesSegmentFromMixedMemory() {
        Memory memory = mixedMemory();
        pending(UserProfileField.NAME, "지수", memory.id());

        profiles.confirm(user.id(), UserProfileField.NAME);

        Memory after = reload(memory);
        assertThat(profiles.read(user.id()).profile().stateOf(UserProfileField.NAME)).isEqualTo("CONFIRMED");
        assertThat(after.content()).isEqualTo(FOOD);
        assertThat(after.title()).isEqualTo("음식");
        assertThat(after.summary()).isEqualTo("매운 것을 못 먹는다");
        assertThat(holds.holdOf(after)).isEmpty();
        assertThat(reasons(memory)).contains("profile:moved");
    }


    @Test
    @DisplayName("칸 조각뿐인 기억을 확인하면 그 기억은 보관되고 가림이 지워진다")
    void confirmArchivesWholeMemory() {
        Memory memory = wholeMemory(NAME_QUOTE);
        pending(UserProfileField.NAME, "지수", memory.id());

        profiles.confirm(user.id(), UserProfileField.NAME);

        Memory after = reload(memory);
        assertThat(after.retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(holds.holdOf(after)).isEmpty();
    }


    @Test
    @DisplayName("확인 전에 하늘로 고치면 칸은 하늘로 확인되고 호칭 조각이 있는 두 기억 모두에서 조각이 빠진다")
    void changeRemovesSegmentsFromAllMemories() {
        Memory older = wholeMemory("철수라고 불러.");
        Memory mixed = mixedMemory();
        pending(UserProfileField.NAME, "지수", older.id(), mixed.id());

        profiles.change(user.id(), Map.of(UserProfileField.NAME, "하늘"));

        assertThat(profiles.read(user.id()).profile().value(UserProfileField.NAME, String.class)).contains("하늘");
        assertThat(reload(older).retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(reload(mixed).content()).isEqualTo(FOOD);
    }


    @Test
    @DisplayName("확인 전에 칸을 비우면 빈 칸이 되고 기억에서도 호칭 조각이 지워져 돌아오지 않는다")
    void clearRemovesSegmentWithoutRestoring() {
        Memory memory = mixedMemory();
        pending(UserProfileField.NAME, "지수", memory.id());
        Map<UserProfileField, Object> clear = new HashMap<>();
        clear.put(UserProfileField.NAME, null);

        profiles.change(user.id(), Collections.unmodifiableMap(clear));

        assertThat(profiles.read(user.id()).profile().stateOf(UserProfileField.NAME)).isEqualTo("EMPTY");
        assertThat(reload(memory).content()).isEqualTo(FOOD).doesNotContain("지수");
    }


    @Test
    @DisplayName("온보딩 단계를 건너뛰면 칸은 확인 전으로 남고 기억과 가림은 그대로다")
    void skipKeepsPendingAndMemory() {
        Memory memory = mixedMemory();
        pending(UserProfileField.NAME, "지수", memory.id());

        onboarding.finishStep(user.id(), "name", true);

        assertThat(profiles.read(user.id()).profile().stateOf(UserProfileField.NAME)).isEqualTo("PENDING");
        assertThat(reload(memory).content()).isEqualTo(NAME_QUOTE + " " + FOOD);
        assertThat(holds.holdOf(reload(memory))).isPresent();
    }


    @Test
    @DisplayName("호칭과 회사가 섞인 기억에서 호칭만 확인하면 회사 조각은 가려진 채 남고 제목은 그대로다")
    void confirmOneFieldKeepsOtherHeld() {
        Memory memory = memories.create(user, MemoryScope.USER, "나에 대해", NAME_QUOTE + " 지금 ○○회사 다녀. " + FOOD, true);
        holds.write(memory, MemoryProfileHold.split(memory.revision(), List.of(
            new Segment("name", NAME_QUOTE), new Segment(null, " "), new Segment("work", "지금 ○○회사 다녀."), new Segment(null, " " + FOOD)),
            "음식", "매운 것을 못 먹는다"));
        UserProfile profile = UserProfile.empty()
            .with(UserProfileField.NAME, new Slot("지수", SlotState.PENDING, List.of(memory.id()), null))
            .with(UserProfileField.WORK, new Slot(new Work(null, "○○회사"), SlotState.PENDING, List.of(memory.id()), null));
        profileRepository.storeText(user.id(), UserProfileCodec.encodeProfile(profile), null);

        profiles.confirm(user.id(), UserProfileField.NAME);

        Memory after = reload(memory);
        assertThat(after.content()).isEqualTo("지금 ○○회사 다녀. " + FOOD);
        assertThat(after.title()).isEqualTo("나에 대해");
        MemoryProfileHold hold = holds.holdOf(after).orElseThrow();
        assertThat(hold.heldFields()).containsExactly("work");
        assertThat(hold.revision()).isEqualTo(after.revision());
        assertThat(hold.visibleText()).isEqualTo(" " + FOOD);
        assertThat(profiles.read(user.id()).profile().stateOf(UserProfileField.WORK)).isEqualTo("PENDING");
    }


    @Test
    @DisplayName("기억 화면에서 그 기억을 고치면 프로필은 그대로이고, 그 뒤 확인은 본문을 고치지 않고 지울 칸만 가림에 적는다")
    void staleHoldRecordsResolved() {
        Memory memory = mixedMemory();
        pending(UserProfileField.NAME, "지수", memory.id());
        memories.update(user, memory.id(), "하늘이라고 불러 줘. " + FOOD, true, 1);

        assertThat(profiles.read(user.id()).profile().value(UserProfileField.NAME, String.class)).contains("지수");
        profiles.confirm(user.id(), UserProfileField.NAME);

        Memory after = reload(memory);
        assertThat(after.content()).isEqualTo("하늘이라고 불러 줘. " + FOOD);
        assertThat(holds.holdOf(after).orElseThrow().resolved()).containsExactly("name");
    }


    @Test
    @DisplayName("기억 화면에서 그 기억을 지우면 미리 채운 값은 확인 전으로 남고 확인해도 지운 기억 때문에 실패하지 않는다")
    void deletedMemoryKeepsPending() {
        Memory memory = mixedMemory();
        pending(UserProfileField.NAME, "지수", memory.id());

        memories.deleteFromMemoryScreen(user, memory.id());

        assertThat(profiles.read(user.id()).profile().stateOf(UserProfileField.NAME)).isEqualTo("PENDING");
        profiles.confirm(user.id(), UserProfileField.NAME);
        assertThat(profiles.read(user.id()).profile().stateOf(UserProfileField.NAME)).isEqualTo("CONFIRMED");
    }


    @Test
    @DisplayName("나누지 못한 기억이 있는 동안 칸을 확인하면 본문은 그대로이고 그 칸을 지우기로 정해 다시 나누기가 다시 가리지 않게 한다")
    void unsplitHoldRecordsResolved() {
        Memory memory = memories.create(user, MemoryScope.USER, "호칭", NAME_QUOTE + " " + FOOD, true);
        holds.write(memory, MemoryProfileHold.unsplitAt(memory.revision()));
        pending(UserProfileField.NAME, "지수", memory.id());

        profiles.confirm(user.id(), UserProfileField.NAME);

        Memory after = reload(memory);
        assertThat(after.content()).isEqualTo(NAME_QUOTE + " " + FOOD);
        MemoryProfileHold hold = holds.holdOf(after).orElseThrow();
        assertThat(hold.unsplit()).isTrue();
        assertThat(hold.resolved()).containsExactly("name");
    }
}
