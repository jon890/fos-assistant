package com.bifos.assistant.memory.userprofile.domain;

import java.time.Instant;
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
    /** 처음 나누기를 시작했고 아직 끝나지 않은 상태다. */
    public static final String SEED_PENDING = "PENDING";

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


    public UserProfileProgress withSeed(Seed replaced) {
        return new UserProfileProgress(replaced, onboarding, asked);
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
     * 처음 나누기의 상태다. 칸의 뜻은 {@code docs/features/memory/user-profile/design.md} 의 「처음 나누기(PR2)」 와 「다시 나누기」 가 갖는다.
     *
     * @param state {@code PENDING} 이나 {@code DONE}
     * @param attempts 실행 실패 수. 실행을 열 때 하나 올리고 결과를 적으면 0 으로 되돌린다
     * @param cursor 다음 묶음이 시작할 기억 번호의 앞 번호
     * @param startedAt 처음 나누기를 시작한 때. 시작 뒤 바뀐 기억을 한 번 더 볼 때 쓴다
     * @param retry 앞 시도에서 검사를 통과하지 못해 다시 볼 기억과 그 시도 수. 다시 나누기의 실패도 여기 센다
     * @param recheckCursor 시작 뒤 바뀐 기억을 한 번 더 보는 차례의 다음 번호의 앞 번호. 그 차례 전이면 null
     */
    public record Seed(String state, Integer attempts, Long cursor, Instant startedAt, List<Retry> retry, Long recheckCursor) {

        public Seed {
            retry = retry == null ? List.of() : List.copyOf(retry);
        }


        /** PR1 이 쓰던 세 칸만 둔 상태다. */
        public Seed(String state, Integer attempts, Long cursor) {
            this(state, attempts, cursor, null, null, null);
        }


        /** 막 시작한 처음 나누기다. */
        public static Seed started(Instant at) {
            return new Seed(SEED_PENDING, 0, 0L, at, List.of(), null);
        }


        public Seed done() {
            return new Seed(SEED_DONE, attempts, cursor, startedAt, retry, recheckCursor);
        }


        /** 실행 하나를 열었다. 결과를 적기 전에 끝나면 실패로 남는다. */
        public Seed attempted() {
            return new Seed(state, (attempts == null ? 0 : attempts) + 1, cursor, startedAt, retry, recheckCursor);
        }


        /** 결과를 적은 뒤의 상태다. 실패 수를 0 으로 되돌린다. */
        public Seed settled(Long nextCursor, List<Retry> nextRetry, Long nextRecheckCursor) {
            return new Seed(state, 0, nextCursor, startedAt, nextRetry, nextRecheckCursor);
        }


        /** 시작 뒤 바뀐 기억을 한 번 더 보는 차례에 들어간다. */
        public Seed rechecking() {
            return new Seed(state, attempts, cursor, startedAt, retry, 0L);
        }


        /** 그 기억의 지난 시도 수다. 없으면 0 이다. */
        public int triesOf(Long memoryId) {
            return retry.stream().filter(entry -> entry.memoryId().equals(memoryId)).mapToInt(Retry::tries).findFirst().orElse(0);
        }
    }

    /**
     * 다시 볼 기억 하나다.
     *
     * @param memoryId 기억 번호
     * @param tries 검사를 통과하지 못한 수
     */
    public record Retry(Long memoryId, int tries) {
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
