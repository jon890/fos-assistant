package com.bifos.assistant.memory.userprofile.application;

import com.bifos.assistant.memory.userprofile.domain.OnboardingSteps;
import com.bifos.assistant.memory.userprofile.domain.OnboardingSteps.Visit;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 온보딩의 접속 판정과 단계 끝내기다. 판정은 {@link OnboardingSteps} 가, 저장은 {@link UserProfileService#updateProgress} 가 한다.
 *
 * <p>꺼진 사용자는 띄우지 않고 띄운 횟수도 세지 않는다(설계 「켜지는 때」). 나눌 기억이 없는 사용자는 접속에서 켠다.
 */
@Service
@RequiredArgsConstructor
public class UserProfileOnboarding {

    private final UserProfileService profiles;
    private final UserProfileSeeding seeding;


    /**
     * 웹이 「접속」 한 번에 한 번 부른다. 띄우면 띄운 횟수를 올린다. 처음 나누기를 시작하지 않은 사용자에게 나눌 기억이 없으면 그 자리에서 프로필을 켠다(설계 「처음
     * 나누기(PR2)」 0단계). 그래서 새 사용자는 첫 접속부터 온보딩을 본다.
     */
    @Transactional
    public Visit visit(Long userId) {
        seeding.settleEmpty(userId);
        AtomicReference<Visit> result = new AtomicReference<>(new Visit(List.of(), false, false, null));
        profiles.updateProgress(userId, progress -> {
            if (!progress.active()) {
                return progress;
            }
            Visit visit = OnboardingSteps.visit(progress.onboarding());
            result.set(visit);
            return progress.withOnboarding(visit.next());
        });
        return result.get();
    }


    /** 횟수를 올리지 않고 지금 상태를 낸다. 띄우지 않고, 남은 단계가 있으면 띠를 보인다. */
    @Transactional(readOnly = true)
    public Visit current(Long userId) {
        UserProfileProgress progress = profiles.progress(userId);
        if (!progress.active()) {
            return new Visit(List.of(), false, false, progress.onboarding());
        }
        List<String> remaining = OnboardingSteps.remaining(progress.onboarding());
        return new Visit(remaining, false, !remaining.isEmpty(), progress.onboarding());
    }


    /** 그 단계를 끝내거나 건너뛴다. 값 저장은 부르는 쪽이 먼저 한다. */
    @Transactional
    public Visit finishStep(Long userId, String step, boolean skipped) {
        if (!OnboardingSteps.STEPS.contains(step)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "unknown onboarding step");
        }
        UserProfileProgress next = profiles.updateProgress(userId, progress -> {
            if (!progress.active()) {
                throw new ApiException(ErrorCode.PROFILE_NOT_READY, "the user profile is not ready yet");
            }
            return progress.withOnboarding(OnboardingSteps.finish(progress.onboarding(), step, skipped));
        });
        List<String> remaining = OnboardingSteps.remaining(next.onboarding());
        return new Visit(remaining, false, !remaining.isEmpty(), next.onboarding());
    }
}
