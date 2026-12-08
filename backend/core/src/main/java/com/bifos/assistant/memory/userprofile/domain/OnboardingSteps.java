package com.bifos.assistant.memory.userprofile.domain;

import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress.Onboarding;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 온보딩 단계 목록과 접속 판정이다. 단계 목록은 이 한 곳의 순서 있는 목록이고 칸 하나가 단계 하나다(스펙 DECISION23). 판정은
 * {@code docs/features/memory/user-profile/design.md} 의 「온보딩 진행(PR1)」 이 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class OnboardingSteps {

    /** 단계 키의 순서 있는 목록이다. */
    public static final List<String> STEPS = Arrays.stream(UserProfileField.values()).map(UserProfileField::key).toList();
    /** 접속 때 자동으로 띄우는 횟수의 상한이다. 첫 띄움과 「다음 접속에 한 번만 다시」 를 합친 수다(스펙 DECISION16). */
    public static final int AUTO_OPENS_MAX = 2;


    /** 끝내지도 건너뛰지도 않은 단계다. */
    public static List<String> remaining(Onboarding onboarding) {
        return STEPS.stream().filter(step -> !onboarding.done().contains(step) && !onboarding.skipped().contains(step)).toList();
    }


    /**
     * 접속 한 번의 판정이다. 켜진 사용자만 부른다.
     *
     * @return 띄울지와 띠를 보일지, 바뀐 진행
     */
    public static Visit visit(Onboarding onboarding) {
        Onboarding current = onboarding;
        if (finishedBefore(current) && !current.knownSteps().containsAll(STEPS)) {
            // 앞서 모든 단계를 끝낸 사용자에게 새 단계가 생겼다. 처음처럼 다시 띄운다(스펙 DECISION17)
            current = new Onboarding(current.done(), current.skipped(), 0, STEPS);
        }
        List<String> remaining = remaining(current);
        if (remaining.isEmpty()) {
            return new Visit(remaining, false, false, current);
        }
        if (current.autoOpens() < AUTO_OPENS_MAX) {
            Onboarding opened = new Onboarding(current.done(), current.skipped(), current.autoOpens() + 1, current.knownSteps());
            return new Visit(remaining, true, false, opened);
        }
        return new Visit(remaining, false, true, current);
    }


    /** 그 단계를 끝내거나 건너뛴다. 남은 단계가 없어지면 지금 목록을 {@code knownSteps} 로 적는다. */
    public static Onboarding finish(Onboarding onboarding, String step, boolean skipped) {
        List<String> done = new ArrayList<>(onboarding.done());
        List<String> skippedSteps = new ArrayList<>(onboarding.skipped());
        done.remove(step);
        skippedSteps.remove(step);
        (skipped ? skippedSteps : done).add(step);
        Onboarding next = new Onboarding(done, skippedSteps, onboarding.autoOpens(), onboarding.knownSteps());
        return remaining(next).isEmpty() ? new Onboarding(done, skippedSteps, next.autoOpens(), STEPS) : next;
    }


    /** 앞서 목록의 모든 단계를 끝냈던 사용자인가. */
    private static boolean finishedBefore(Onboarding onboarding) {
        List<String> known = onboarding.knownSteps();
        return !known.isEmpty() && known.stream().allMatch(step -> onboarding.done().contains(step) || onboarding.skipped().contains(step));
    }


    /**
     * 접속 판정의 결과다.
     *
     * @param remaining 남은 단계
     * @param autoOpen 이번 접속에 단계 창을 띄운다
     * @param banner 「프로필 채우기 이어 하기」 띠를 보인다
     * @param next 저장할 진행
     */
    public record Visit(List<String> remaining, boolean autoOpen, boolean banner, Onboarding next) {
    }
}
