package com.bifos.assistant.memory.userprofile;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.userprofile.application.UserProfileOnboarding;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Slot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.SlotState;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import com.bifos.assistant.memory.userprofile.infra.UserProfileCodec;
import com.bifos.assistant.memory.userprofile.infra.repository.UserProfileRepository;
import com.bifos.assistant.memory.userprofile.presentation.UserProfileController;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

/** 「내 프로필」 과 온보딩 API, 프로필 구역, 알림 본문을 실제 저장으로 확인한다(docs/features/memory/user-profile/design.md). */
@BackendIntegrationTest
@Transactional
class UserProfileApiTest {

    private static final String PROFILE = "/api/v1/me/profile";

    @Autowired
    UserProfileService profiles;

    @Autowired
    UserProfileOnboarding onboarding;

    @Autowired
    UserProfileRepository repository;

    @Autowired
    AppUserRepository users;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    NotificationService notifications;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MemoryService memories;

    private CurrentUser alice;
    private CurrentUser bob;
    private CurrentUser requester;
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        alice = userOf("profile-alice-" + UUID.randomUUID() + "@example.test", UserRole.MEMBER);
        bob = userOf("profile-bob-" + UUID.randomUUID() + "@example.test", UserRole.ADMIN);
        requester = alice;
        CurrentUserProvider current = mock(CurrentUserProvider.class);
        when(current.require()).thenAnswer(invocation -> requester);
        mvc = MockMvcBuilders.standaloneSetup(new UserProfileController(current, profiles, onboarding))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }


    @Test
    @DisplayName("나눌 기억이 있어 처음 나누기 전인 사용자는 프로필이 꺼져 있다: 읽기는 active=false, 쓰기는 409, 접속은 띄우지도 세지도 않고, 지시문 구역이 없다")
    void inactiveUntilSeedDone() throws Exception {
        // 나눌 기억이 없는 사용자는 접속에서 바로 켜지므로 기억 하나를 둔다
        memories.create(alice, MemoryScope.USER, "호칭", "지수라고 불러 줘.", true);
        mvc.perform(get(PROFILE)).andExpect(status().isOk())
            .andExpect(jsonPath("$.active").value(false))
            .andExpect(matchesContract("platform"));
        mvc.perform(patch(PROFILE).contentType(APPLICATION_JSON).content("{\"name\":\"지수\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("PROFILE_NOT_READY"));
        mvc.perform(post("/api/v1/me/onboarding/visit")).andExpect(status().isOk())
            .andExpect(jsonPath("$.autoOpen").value(false))
            .andExpect(jsonPath("$.banner").value(false))
            .andExpect(matchesContract("platform"));

        assertThat(repository.findProgress(alice.id())).as("꺼진 사용자의 접속은 진행 상태를 만들지 않는다").isEmpty();
        assertThat(section(alice, InstructionScope.CONVERSATION)).doesNotContain("# 이 사람의 프로필");
        assertThat(profiles.active(alice.id())).isFalse();
    }


    @Test
    @DisplayName("켜진 사용자가 다섯 칸을 저장하면 다시 읽을 때 같은 값이 CONFIRMED 로 오고, DB 칸은 암호문이다")
    void savesAndReadsBack() throws Exception {
        activate(alice);

        mvc.perform(patch(PROFILE).contentType(APPLICATION_JSON).content("""
                {"name":"지수","tone":{"formality":"CASUAL","length":"SHORT"},"place":{"region":"서울 마포구","timezone":"Asia/Seoul"},
                 "dates":{"birthday":{"month":3,"day":2},"anniversaries":[{"name":"결혼기념일","month":5,"day":20,"year":2015}]},
                 "work":{"job":"백엔드 개발자","company":"오름회사"}}
                """))
            .andExpect(status().isOk())
            .andExpect(matchesContract("platform"));

        mvc.perform(get(PROFILE)).andExpect(status().isOk())
            .andExpect(jsonPath("$.active").value(true))
            .andExpect(jsonPath("$.name.value").value("지수"))
            .andExpect(jsonPath("$.name.state").value("CONFIRMED"))
            .andExpect(jsonPath("$.tone.value.formality").value("CASUAL"))
            .andExpect(jsonPath("$.dates.value.anniversaries[0].name").value("결혼기념일"))
            .andExpect(jsonPath("$.work.value.company").value("오름회사"))
            .andExpect(jsonPath("$.limits.name").value(20))
            .andExpect(matchesContract("platform"));

        Map<String, Object> row = jdbc.queryForMap("SELECT user_profile_text, user_profile_key_id FROM app_user WHERE id = ?", alice.id());
        assertThat((String)row.get("USER_PROFILE_TEXT")).doesNotContain("지수").startsWith("v1.");
        assertThat(row.get("USER_PROFILE_KEY_ID")).isNotNull();
    }


    @Test
    @DisplayName("칸에 null 을 주면 그 칸만 비우고, 상한을 넘는 값은 reason 과 함께 거절하며 프로필은 그대로다")
    void clearsAndRejects() throws Exception {
        activate(alice);
        profiles.change(alice.id(), Map.of(UserProfileField.NAME, "지수", UserProfileField.WORK, new UserProfile.Work("개발자", null)));

        mvc.perform(patch(PROFILE).contentType(APPLICATION_JSON).content("{\"name\":null}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name.state").value("EMPTY"))
            .andExpect(jsonPath("$.work.value.job").value("개발자"));
        mvc.perform(patch(PROFILE).contentType(APPLICATION_JSON).content("{\"name\":\"" + "가".repeat(21) + "\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.reason").value("name:NAME_TOO_LONG"));
        mvc.perform(patch(PROFILE).contentType(APPLICATION_JSON).content("{\"dates\":{\"birthday\":{\"month\":2,\"day\":30},\"anniversaries\":[]}}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.reason").value("dates:DATE_INVALID"));

        assertThat(profiles.read(alice.id()).profile().slot(UserProfileField.NAME)).isEmpty();
        assertThat(profiles.read(alice.id()).profile().slot(UserProfileField.DATES)).isEmpty();
    }


    @Test
    @DisplayName("화면이 본 값(expected)이 잠근 뒤 읽은 지금 값과 다르면 PROFILE_FIELD_CHANGED 로 거절해 그사이 대화가 더한 기념일을 옛 화면 값으로 지우지 않고, 같으면 저장한다")
    void rejectsStaleScreenValue() throws Exception {
        activate(alice);
        // 화면이 「내 프로필」 을 열 때 생일과 기념일은 빈 칸이었다. 그 사이 비서가 대화로 결혼기념일을 더한다.
        profiles.change(alice.id(), Map.of(UserProfileField.DATES,
            new UserProfile.Dates(null, List.of(new UserProfile.Anniversary("결혼기념일", 5, 20, null)))));

        mvc.perform(patch(PROFILE).contentType(APPLICATION_JSON)
            .content("{\"dates\":{\"birthday\":{\"month\":3,\"day\":2},\"anniversaries\":[]},\"expected\":{\"dates\":null}}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("PROFILE_FIELD_CHANGED"))
            .andExpect(matchesContract("platform"));
        UserProfile.Dates kept = (UserProfile.Dates)profiles.read(alice.id()).profile().slot(UserProfileField.DATES).orElseThrow().value();
        assertThat(kept.anniversaries()).as("옛 화면 값으로 덮지 않아 대화가 더한 기념일이 남는다")
            .extracting(UserProfile.Anniversary::name).containsExactly("결혼기념일");
        assertThat(kept.birthday()).isNull();

        // 바뀐 값을 다시 읽어 본 화면은 저장할 수 있다. 화면이 본 칸만 비교하고 다른 칸은 보지 않는다.
        mvc.perform(patch(PROFILE).contentType(APPLICATION_JSON)
            .content("{\"dates\":{\"birthday\":{\"month\":3,\"day\":2},\"anniversaries\":[{\"name\":\"결혼기념일\",\"month\":5,\"day\":20,\"year\":null}]},"
                + "\"expected\":{\"dates\":{\"birthday\":null,\"anniversaries\":[{\"name\":\"결혼기념일\",\"month\":5,\"day\":20,\"year\":null}]}}}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.dates.value.birthday.month").value(3))
            .andExpect(jsonPath("$.dates.value.anniversaries[0].name").value("결혼기념일"));
        // expected 가 없는 요청(대화 도구와 옛 화면)은 지금처럼 비교 없이 바꾼다.
        mvc.perform(patch(PROFILE).contentType(APPLICATION_JSON).content("{\"name\":\"지수\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name.value").value("지수"));
    }


    @Test
    @DisplayName("응답은 늘 요청자 자신의 줄이다: 관리자인 다른 사용자가 읽어도 앨리스의 값이 보이지 않고, 그 사람의 실행 구역에도 앨리스의 이름이 없다")
    void onlyOwnRow() throws Exception {
        activate(alice);
        activate(bob);
        profiles.change(alice.id(), Map.of(UserProfileField.NAME, "지수"));

        requester = bob;
        mvc.perform(get(PROFILE)).andExpect(status().isOk())
            .andExpect(jsonPath("$.name.state").value("EMPTY"));

        assertThat(section(alice, InstructionScope.CONVERSATION)).contains("- 부를 이름: 지수");
        assertThat(section(bob, InstructionScope.CONVERSATION)).contains("- 부를 이름: 없음. 호칭 없이 부른다").doesNotContain("부를 이름: 지수");
    }


    @Test
    @DisplayName("확인 전 칸을 확인하면 CONFIRMED 가 되고 다시 눌러도 같으며, 빈 칸을 확인하면 PROFILE_FIELD_EMPTY 다")
    void confirmsPending() throws Exception {
        activate(alice);
        UserProfile pending = UserProfile.empty().with(UserProfileField.NAME,
            new Slot("철수", SlotState.PENDING, List.of(12L), Instant.parse("2026-11-30T01:02:03Z")));
        repository.storeText(alice.id(), UserProfileCodec.encodeProfile(pending), null);

        mvc.perform(get(PROFILE)).andExpect(jsonPath("$.name.state").value("PENDING"));
        mvc.perform(post(PROFILE + "/name/confirm")).andExpect(status().isOk())
            .andExpect(jsonPath("$.name.state").value("CONFIRMED"))
            .andExpect(jsonPath("$.name.value").value("철수"))
            .andExpect(matchesContract("platform"));
        mvc.perform(post(PROFILE + "/name/confirm")).andExpect(status().isOk())
            .andExpect(jsonPath("$.name.state").value("CONFIRMED"));
        mvc.perform(post(PROFILE + "/work/confirm")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("PROFILE_FIELD_EMPTY"));
    }


    @Test
    @DisplayName("켜진 사용자의 접속은 두 번 띄우고 세 번째부터 띠를 보이며, 읽기는 횟수를 올리지 않고, 단계를 끝내면 남은 단계에서 빠진다")
    void onboardingVisits() throws Exception {
        activate(alice);

        mvc.perform(post("/api/v1/me/onboarding/visit")).andExpect(jsonPath("$.autoOpen").value(true));
        mvc.perform(get("/api/v1/me/onboarding")).andExpect(jsonPath("$.autoOpen").value(false))
            .andExpect(jsonPath("$.banner").value(true))
            .andExpect(matchesContract("platform"));
        mvc.perform(post("/api/v1/me/onboarding/visit")).andExpect(jsonPath("$.autoOpen").value(true));
        mvc.perform(post("/api/v1/me/onboarding/visit")).andExpect(jsonPath("$.autoOpen").value(false))
            .andExpect(jsonPath("$.banner").value(true));
        mvc.perform(post("/api/v1/me/onboarding/steps/name").contentType(APPLICATION_JSON).content("{\"result\":\"DONE\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.remaining[0]").value("tone"))
            .andExpect(matchesContract("platform"));
        mvc.perform(post("/api/v1/me/onboarding/steps/dates").contentType(APPLICATION_JSON).content("{\"result\":\"SKIPPED\"}"))
            .andExpect(status().isOk());

        UserProfileProgress progress = profiles.read(alice.id()).progress();
        assertThat(progress.onboarding().autoOpens()).isEqualTo(2);
        assertThat(progress.onboarding().done()).containsExactly("name");
        assertThat(progress.onboarding().skipped()).containsExactly("dates");
    }


    @Test
    @DisplayName("건너뛴 빈 칸은 대화 구역에만 물어볼 수 있는 빈 칸으로 들어가고, 물어본 칸으로 적으면 빠진다")
    void askableFields() {
        activate(alice);
        profiles.updateProgress(alice.id(), progress -> progress.withOnboarding(
            new UserProfileProgress.Onboarding(List.of(), List.of("dates"), 0, List.of())));

        assertThat(section(alice, InstructionScope.CONVERSATION)).contains("물어볼 수 있는 빈 칸: 생일과 기념일");
        assertThat(section(alice, InstructionScope.SCHEDULED)).doesNotContain("물어볼 수 있는 빈 칸").doesNotContain("묻지 않고 user_profile_update");

        profiles.updateProgress(alice.id(), progress -> progress.withAsked("dates"));

        assertThat(section(alice, InstructionScope.CONVERSATION)).doesNotContain("물어볼 수 있는 빈 칸");
    }


    @Test
    @DisplayName("문장 알림은 받는 사람의 말투와 부를 이름을 따르고, 이름표 알림과 꺼진 사람의 알림은 그대로다")
    void noticeBodies() {
        activate(alice);
        profiles.change(alice.id(), Map.of(UserProfileField.NAME, "지수",
            UserProfileField.TONE, new UserProfile.Tone(UserProfile.Formality.CASUAL, null)));
        NoticeBody briefing = NoticeBody.sentence("오늘 아침 브리핑이 도착했어요", "오늘 아침 브리핑 왔어");

        assertThat(notifications.notify(alice.id(), NotificationKind.MORNING_BRIEFING, "아침 브리핑", briefing, null).body())
            .isEqualTo("지수, 오늘 아침 브리핑 왔어");
        assertThat(notifications.notify(alice.id(), NotificationKind.APPROVAL_REQUESTED, "승인", NoticeBody.label("「메모 쓰기」"), null).body())
            .isEqualTo("「메모 쓰기」");
        assertThat(notifications.notify(bob.id(), NotificationKind.MORNING_BRIEFING, "아침 브리핑", briefing, null).body())
            .as("프로필이 꺼진 사람은 지금 문구다")
            .isEqualTo("오늘 아침 브리핑이 도착했어요");
    }


    private String section(CurrentUser user, InstructionScope scope) {
        return assembler.withResponseInstructions(AssembledContext.empty(), user, scope).instructions();
    }


    private void activate(CurrentUser user) {
        repository.storeProgress(user.id(), UserProfileCodec.encodeProgress(
            new UserProfileProgress(new UserProfileProgress.Seed(UserProfileProgress.SEED_DONE, 0, null), null, null)));
    }


    private CurrentUser userOf(String email, UserRole role) {
        AppUser user = users.saveAndFlush(AppUser.of(email, "사용자", 1L, role));
        return new CurrentUser(user.id(), email, "사용자", 1L, role);
    }
}
