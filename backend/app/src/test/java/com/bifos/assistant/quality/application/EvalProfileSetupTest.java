package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.application.dto.UserProfileSnapshot;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
import com.bifos.assistant.quality.domain.EvalBundle.EvalProfileSetup;
import com.bifos.assistant.quality.domain.EvalBundle.EvalProfileValues;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalSetup;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 품질 묶음 문항의 사용자 프로필 준비({@code setup.userProfile})와 문항 뒤 되돌리기를 확인한다(docs/features/memory/user-profile/design.md 의 「검증 전략」).
 *
 * <p>실행기는 문항 앞에서 평가 사용자를 켜진 빈 상태로 되돌린 뒤 준비를 적고, 문항이 끝나면 다시 켜진 빈 상태로 되돌린다.
 */
@BackendIntegrationTest
class EvalProfileSetupTest {

    @Autowired
    EvalPrimaryName questionSetup;

    @Autowired
    UserProfileService profiles;

    @Autowired
    AppUserRepository users;

    @Autowired
    ContextAssembler assembler;

    private CurrentUser evaluation;


    @BeforeEach
    void setUp() {
        String email = "eval-profile-" + UUID.randomUUID() + "@example.test";
        AppUser saved = users.saveAndFlush(AppUser.of(email, "평가 사용자", 1L, UserRole.MEMBER));
        evaluation = new CurrentUser(saved.id(), email, "평가 사용자", 1L, UserRole.MEMBER);
    }


    @Test
    @DisplayName("준비가 있는 문항은 차례 앞에 건너뛴 단계, 물어본 칸, 칸 값이 적힌 켜진 프로필로 돌고, 끝나면 켜진 빈 상태로 돌아간다")
    void setupAppliesBeforeTurnsAndResetsAfter() {
        EvalQuestion question = question(new EvalSetup(new EvalProfileSetup(
            List.of("dates", "place"), List.of("place"), new EvalProfileValues("지수", null, null, null, null))));
        AtomicReference<UserProfileSnapshot> during = new AtomicReference<>();

        questionSetup.run(1L, "user-profile", question, evaluation, () -> {
            during.set(profiles.read(evaluation.id()));
            return true;
        }, false);

        UserProfileSnapshot seen = during.get();
        assertThat(seen.active()).isTrue();
        assertThat(seen.progress().onboarding().skipped()).containsExactly("dates", "place");
        assertThat(seen.progress().onboarding().done()).isEmpty();
        assertThat(seen.progress().asked()).containsExactly("place");
        assertThat(seen.profile().value(UserProfileField.NAME, String.class)).contains("지수");
        assertThat(seen.profile().stateOf(UserProfileField.NAME)).isEqualTo("CONFIRMED");
        assertEmptyAndActive(profiles.read(evaluation.id()));
    }


    @Test
    @DisplayName("준비가 없는 문항도 앞 문항이 남긴 호칭과 물어본 칸 없이 켜진 빈 프로필로 돈다")
    void questionWithoutSetupStartsFromEmptyProfile() {
        profiles.resetForEvaluation(evaluation.id(), List.of("dates"), List.of("dates"), Map.of(UserProfileField.NAME, "철수"));
        AtomicReference<UserProfileSnapshot> during = new AtomicReference<>();

        questionSetup.run(1L, "user-profile", question(null), evaluation, () -> {
            during.set(profiles.read(evaluation.id()));
            return true;
        }, false);

        assertEmptyAndActive(during.get());
    }


    @Test
    @DisplayName("생일과 사는 곳을 건너뛴 준비의 문항은 대화 지시문에 두 칸을 물어볼 수 있는 빈 칸으로 받고, 모르는 사용자 정보면 묻고 방식은 모델이 고르라는 규칙을 함께 받는다")
    void skippedSetupReachesConversationInstructions() {
        EvalQuestion question = question(new EvalSetup(new EvalProfileSetup(List.of("dates", "place"), null, null)));
        AtomicReference<String> during = new AtomicReference<>();

        questionSetup.run(1L, "user-profile", question, evaluation, () -> {
            during.set(assembler.withResponseInstructions(AssembledContext.empty(), evaluation, InstructionScope.CONVERSATION).instructions());
            return true;
        }, false);

        assertThat(during.get())
            .contains("물어볼 수 있는 빈 칸: 사는 곳과 시간대, 생일과 기념일.")
            .contains("답에 필요한데 모르는 사용자 정보면 묻는다")
            .contains("계획의 questions 중 고른다")
            .contains("asked 로 적고 한 번만")
            .contains("글과 질문 카드는 한 답에 하나")
            .contains("계획 조건은 여러 개다")
            .doesNotContain("계획 카드여도 답 글로");
        assertThat(assembler.withResponseInstructions(AssembledContext.empty(), evaluation, InstructionScope.CONVERSATION).instructions())
            .as("문항이 끝나면 건너뛴 칸이 지워져 묻기 규칙도 빠진다")
            .doesNotContain("물어볼 수 있는 빈 칸");
    }


    private static void assertEmptyAndActive(UserProfileSnapshot snapshot) {
        assertThat(snapshot.active()).isTrue();
        assertThat(snapshot.profile().slots()).isEmpty();
        assertThat(snapshot.progress().onboarding().skipped()).isEmpty();
        assertThat(snapshot.progress().asked()).isEmpty();
    }


    private static EvalQuestion question(EvalSetup setup) {
        return new EvalQuestion("q", "건너뛴 칸 묻기", List.of(new EvalTurn("오늘 점심 메뉴 추천해 줘", null, null)), EvalExpect.NONE, false, null, null,
            setup);
    }
}
