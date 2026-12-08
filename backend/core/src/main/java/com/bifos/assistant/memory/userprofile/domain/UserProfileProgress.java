package com.bifos.assistant.memory.userprofile.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * 처음 나누기, 온보딩, 물어본 칸의 진행 상태다. 모양은 {@code docs/features/memory/user-profile/design.md} 의 「저장(PR1)」 이 갖는다.
 *
 * <p>{@code seed} 가 없으면 처음 나누기를 아직 시작하지 않았다. 처음 나누기가 끝나야({@code DONE}) 그 사용자의 프로필이 켜진다(설계 「켜지는 때」).
 *
 * @param seed 처음 나누기의 상태. 없으면 null
 * @param onboarding 온보딩 단계의 진행
 * @param asked 비서가 대화에서 이미 물어본 칸의 키
 */
public record UserProfileProgress(Seed seed, Onboarding onboarding, List<String> asked) {


    /** 처음 나누기를 마친 상태다. */
    public static final String SEED_DONE = "DONE";

    public UserProfileProgress {
        onboarding = onboarding == null ? Onboarding.empty() : onboarding;
        asked = asked == null ? List.of() : List.copyOf(asked);
    }


    public static UserProfileProgress empty() {
        return new UserProfileProgress(null, null, null);
    }


    /** 이 사용자의 프로필이 켜졌는가. */
    public boolean active() {
        return seed != null && SEED_DONE.equals(seed.state());
    }


    public UserProfileProgress withOnboarding(Onboarding replaced) {
        return new UserProfileProgress(seed, replaced, asked);
    }


    /** 그 칸을 물었다고 적은 새 상태다. 이미 있으면 그대로다. */
    public UserProfileProgress withAsked(String key) {
        if (asked.contains(key)) {
            return this;
        }
        List<String> next = new ArrayList<>(asked);
        next.add(key);
        return new UserProfileProgress(seed, onboarding, next);
    }


    /**
     * 처음 나누기의 상태다. PR2 가 칸을 더한다.
     *
     * @param state {@code PENDING} 이나 {@code DONE}
     * @param attempts 실행 실패 수
     * @param cursor 다음 묶음이 시작할 기억 번호의 앞 번호
     */
    public record Seed(String state, Integer attempts, Long cursor) {
    }

    /**
     * 온보딩 단계의 진행이다.
     *
     * @param done 끝낸 단계
     * @param skipped 건너뛴 단계
     * @param autoOpens 접속 때 자동으로 띄운 횟수
     * @param knownSteps 앞서 모든 단계를 끝냈을 때의 단계 목록. 새 단계가 생겼는지 알아본다
     */
    public record Onboarding(List<String> done, List<String> skipped, int autoOpens, List<String> knownSteps) {

        public Onboarding {
            done = done == null ? List.of() : List.copyOf(done);
            skipped = skipped == null ? List.of() : List.copyOf(skipped);
            knownSteps = knownSteps == null ? List.of() : List.copyOf(knownSteps);
        }


        public static Onboarding empty() {
            return new Onboarding(null, null, 0, null);
        }
    }
}
