package com.bifos.assistant.memory.userprofile;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.userprofile.domain.OnboardingSteps;
import com.bifos.assistant.memory.userprofile.domain.OnboardingSteps.Visit;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress.Onboarding;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OnboardingVisitsTest {

    @Test
    @DisplayName("남은 단계가 있으면 첫 접속과 두 번째 접속에 띄우고, 세 번째 접속부터는 띄우지 않고 띠만 보인다")
    void opensTwiceThenBanner() {
        Visit first = OnboardingSteps.visit(Onboarding.empty());
        Visit second = OnboardingSteps.visit(first.next());
        Visit third = OnboardingSteps.visit(second.next());

        assertThat(first.autoOpen()).isTrue();
        assertThat(second.autoOpen()).isTrue();
        assertThat(third.autoOpen()).isFalse();
        assertThat(third.banner()).isTrue();
        assertThat(third.next().autoOpens()).as("띠만 보인 접속은 횟수를 올리지 않는다").isEqualTo(2);
        assertThat(first.remaining()).containsExactly("name", "tone", "place", "dates", "work");
    }


    @Test
    @DisplayName("모든 단계를 끝내거나 건너뛰면 띄우지도 띠를 보이지도 않는다")
    void finishedShowsNothing() {
        Onboarding onboarding = Onboarding.empty();
        for (String step : OnboardingSteps.STEPS) {
            onboarding = OnboardingSteps.finish(onboarding, step, "dates".equals(step));
        }

        Visit visit = OnboardingSteps.visit(onboarding);

        assertThat(visit.autoOpen()).isFalse();
        assertThat(visit.banner()).isFalse();
        assertThat(onboarding.knownSteps()).containsExactlyElementsOf(OnboardingSteps.STEPS);
        assertThat(onboarding.skipped()).containsExactly("dates");
    }


    @Test
    @DisplayName("앞서 모든 단계를 끝낸 사용자에게 새 단계가 생기면 횟수를 0 으로 되돌려 다시 띄운다")
    void newStepReopens() {
        Onboarding finishedOld = new Onboarding(List.of("name", "tone", "place", "dates"), List.of(), 2, List.of("name", "tone", "place", "dates"));

        Visit visit = OnboardingSteps.visit(finishedOld);

        assertThat(visit.autoOpen()).isTrue();
        assertThat(visit.remaining()).containsExactly("work");
        assertThat(visit.next().autoOpens()).isEqualTo(1);
        assertThat(visit.next().knownSteps()).containsExactlyElementsOf(OnboardingSteps.STEPS);
    }


    @Test
    @DisplayName("끝내지 않은 사용자에게 새 단계가 생기면 남은 단계에 더해질 뿐 횟수는 그대로다")
    void newStepForUnfinishedUser() {
        Onboarding partial = new Onboarding(List.of("name"), List.of(), 2, List.of());

        Visit visit = OnboardingSteps.visit(partial);

        assertThat(visit.autoOpen()).isFalse();
        assertThat(visit.banner()).isTrue();
    }
}
