package com.bifos.assistant.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.UserProfileInstructions;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.memory.userprofile.application.dto.UserProfileSnapshot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Anniversary;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Formality;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Length;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.MonthDay;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Slot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import com.bifos.assistant.memory.userprofile.domain.UserProfileValues;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UserProfileInstructionsTest {

    @Test
    @DisplayName("값이 있는 칸은 값으로, 빈 칸은 없음과 기본 동작으로 적고, 기념일은 이름만 넣어 날짜를 넣지 않는다")
    void valuesAndDefaults() {
        UserProfile profile = UserProfile.empty()
            .with(UserProfileField.NAME, Slot.confirmed("지수"))
            .with(UserProfileField.PLACE, Slot.confirmed(new Place("서울 마포구", "America/New_York")))
            .with(UserProfileField.DATES, Slot.confirmed(new Dates(new MonthDay(3, 2), List.of(new Anniversary("결혼기념일", 5, 20, 2015)))));

        String section = sectionOf(profile, UserProfileProgress.empty(), InstructionScope.CONVERSATION);

        assertThat(section).contains("# 이 사람의 프로필")
            .contains("- 부를 이름: 지수")
            .contains("- 말투: 없음. 존댓말로 쓴다")
            .contains("- 사는 곳: 서울 마포구, 시간대 America/New_York (참고만 한다. 예약 작업 시각은 한국 시간이다)")
            .contains("- 직업과 회사: 없음")
            .contains("- 생일과 기념일: 생일, 결혼기념일 (날짜는 user_profile_read 로 읽는다)")
            .doesNotContain("5월").doesNotContain("20일").doesNotContain("3월");
        assertThat(sectionOf(UserProfile.empty(), UserProfileProgress.empty(), InstructionScope.CONVERSATION))
            .contains("- 부를 이름: 없음. 호칭 없이 부른다");
    }


    @Test
    @DisplayName("바꾸기와 묻기 안내는 대화 범위만, 프로필 칸 저장 지시는 기억을 남기는 범위만 받고 먼저 살펴보기는 값만 받는다")
    void rulesByScope() {
        UserProfileProgress skipped = new UserProfileProgress(null, new UserProfileProgress.Onboarding(List.of(), List.of("dates"), 0, List.of()), null);

        String conversation = sectionOf(UserProfile.empty(), skipped, InstructionScope.CONVERSATION);
        String scheduled = sectionOf(UserProfile.empty(), skipped, InstructionScope.SCHEDULED);
        String proactive = sectionOf(UserProfile.empty(), skipped, InstructionScope.PROACTIVE);

        assertThat(conversation).contains("묻지 않고 user_profile_update 로 바꾸고").contains("물어볼 수 있는 빈 칸: 생일과 기념일")
            .contains("글과 질문 카드는 한 답에 하나")
            .contains("계획 조건은 여러 개다")
            .contains("memory_remember 와 knowledge_write 로 남기지 않고");
        assertThat(scheduled).doesNotContain("묻지 않고 user_profile_update").doesNotContain("물어볼 수 있는 빈 칸")
            .contains("memory_remember 와 knowledge_write 로 남기지 않고");
        assertThat(proactive).doesNotContain("user_profile_update 로 바꾸고").doesNotContain("memory_remember");
    }


    @Test
    @DisplayName("이직 후 이전 회사를 경력에 남기는 안내는 대화에만 넣고 최초 등록과 같은 회사는 제외한다")
    void keepsPreviousCompanyOnlyOnJobChange() {
        UserProfile profile = UserProfile.empty().with(UserProfileField.WORK, Slot.confirmed(new Work("개발자", "한빛가상물류")));

        assertThat(sectionOf(profile, UserProfileProgress.empty(), InstructionScope.CONVERSATION))
            .contains("프로필 변경 성공 후에만 이전 회사를 memory_remember", "kinds=[career]", "최초 등록과 같은 회사는 제외",
                "퇴사일·업무는 추측하지 않는다", "경력 저장 실패는 따로 알린다", "「커리어: 현재 경력」", "앞으로 지수님이라고 부를게요");
        assertThat(sectionOf(profile, UserProfileProgress.empty(), InstructionScope.SCHEDULED)).doesNotContain("이직 시");
        assertThat(sectionOf(profile, UserProfileProgress.empty(), InstructionScope.PROACTIVE)).doesNotContain("이직 시");
    }


    @Test
    @DisplayName("칸 상한으로 만들 수 있는 가장 긴 구역도 1,000자 안이다. 칸 상한을 늘리면 이 테스트가 막는다")
    void longestSectionFits() {
        List<Anniversary> anniversaries = IntStream.range(0, UserProfileValues.ANNIVERSARY_COUNT_MAX)
            .mapToObj(i -> new Anniversary((char)('가' + i) + "가".repeat(UserProfileValues.ANNIVERSARY_NAME_MAX - 1), 1, 1, null))
            .toList();
        UserProfile longest = UserProfile.empty()
            .with(UserProfileField.NAME, Slot.confirmed("가".repeat(UserProfileValues.NAME_MAX)))
            .with(UserProfileField.TONE, Slot.confirmed(new Tone(Formality.POLITE, Length.DETAILED)))
            .with(UserProfileField.PLACE, Slot.confirmed(new Place("가".repeat(UserProfileValues.REGION_MAX), "America/Argentina/ComodRivadavia")))
            .with(UserProfileField.DATES, Slot.confirmed(new Dates(new MonthDay(1, 1), anniversaries)))
            .with(UserProfileField.WORK, Slot.confirmed(new Work("가".repeat(UserProfileValues.WORK_MAX), "가".repeat(UserProfileValues.WORK_MAX))));

        String section = sectionOf(longest, UserProfileProgress.empty(), InstructionScope.CONVERSATION).strip();
        // 물어볼 수 있는 빈 칸 줄은 빈 칸에만 붙는다. 가장 긴 값 넷과 건너뛴 빈 칸 하나가 함께인 구역도 상한 안이어야 한다
        UserProfileProgress skippedAll = new UserProfileProgress(null,
            new UserProfileProgress.Onboarding(List.of(), List.of("name", "tone", "place", "dates", "work"), 0, List.of()), null);
        String withAskable = sectionOf(longest.with(UserProfileField.TONE, null), skippedAll, InstructionScope.CONVERSATION).strip();

        assertThat(section.codePointCount(0, section.length())).isLessThanOrEqualTo(UserProfileInstructions.MAX_CHARS);
        assertThat(withAskable).contains("물어볼 수 있는 빈 칸: 말투");
        assertThat(withAskable.codePointCount(0, withAskable.length())).isLessThanOrEqualTo(UserProfileInstructions.MAX_CHARS);
    }


    @Test
    @DisplayName("프로필이 꺼졌거나 읽지 못한 사용자는 구역을 받지 않는다")
    void inactiveHasNoSection() {
        assertThat(UserProfileInstructions.none().sectionFor(1L, InstructionScope.CONVERSATION)).isEmpty();
    }


    private static String sectionOf(UserProfile profile, UserProfileProgress progress, InstructionScope scope) {
        return new UserProfileInstructions(userId -> Optional.of(new UserProfileSnapshot(true, profile, progress))).sectionFor(1L, scope);
    }
}
