package com.bifos.assistant.runtime.application.dto;

import com.bifos.assistant.runtime.domain.TokenUsage;

/**
 * 끝난 실행 하나의 결과다.
 *
 * <p>{@code model} 과 {@code provider} 는 요청에 적은 값이고 실제로 돈 모델은 {@link SessionRuntime} 이 갖는다.
 *
 * @param outcome 성공, 실패, 취소 가운데 무엇으로 끝났는지
 * @param statusLabel 런타임이 적은 종료 상태 글자. 실행 기록의 오류 코드와 로그에 그대로 쓴다. 분기에는 {@code outcome} 을
 * 쓴다
 * @param error 실패했을 때 런타임이 적은 글. 성공하면 비어 있다
 * @param pendingSteer 끼워 넣었지만 모델에 넣지 못하고 끝나 돌아온 글. 없으면 null 이다
 * @param pendingSteerKnown {@code pendingSteer} 를 아는가. 거짓이면 넣지 못한 글이 있었는지 모른다
 * @param providerBlocked 그 provider 의 계정이 전부 막혀 실패했는가
 * @param sessionLost 이어 가려던 세션을 런타임이 불러오지 못해 새 세션으로 돌았는가. 부르는 쪽이 대화에 알림 줄을 남긴다
 */
public record RunResult(
    String runId,
    String sessionId,
    RunOutcome outcome,
    String statusLabel,
    String output,
    String model,
    String provider,
    String error,
    TokenUsage usage,
    SessionRuntime runtime,
    String pendingSteer,
    boolean pendingSteerKnown,
    boolean providerBlocked,
    boolean sessionLost) {


    /** 런타임이 로그인을 요구해 실패한 실행의 {@code statusLabel} 이다. */
    public static final String AUTH_REQUIRED = "auth_required";

    /** 사진을 받지 못하는 런타임에 사진이 든 실행을 보내 실패한 실행의 {@code statusLabel} 이다. */
    public static final String IMAGE_UNSUPPORTED = "image_unsupported";

    /** 세션을 잃지 않는 런타임의 결과다. */
    public RunResult(String runId, String sessionId, RunOutcome outcome, String statusLabel, String output, String model,
        String provider, String error, TokenUsage usage, SessionRuntime runtime, String pendingSteer,
        boolean pendingSteerKnown, boolean providerBlocked) {
        this(runId, sessionId, outcome, statusLabel, output, model, provider, error, usage, runtime, pendingSteer,
            pendingSteerKnown, providerBlocked, false);
    }


    public boolean succeeded() {
        return outcome == RunOutcome.SUCCEEDED;
    }


    /** 성공했는데 답 글이 비었거나 공백뿐인가. */
    public boolean succeededWithoutAnswer() {
        return succeeded() && (output == null || output.isBlank());
    }


    /**
     * 같은 세션에 이어 보낸 run 의 결과와 합친다. 답과 상태는 {@code next} 의 것이고 사용량은 두 run 을 더한다. 끼워 넣지 못한 글은 두 run 의 것을 받은
     * 순서대로 줄바꿈으로 잇는다. Hermes 가 한 run 에서 돌려주는 모양과 같아 steer 정리가 두 말풍선을 함께 다음 차례로 넘긴다.
     */
    public RunResult followedBy(RunResult next) {
        TokenUsage summed = usage == null ? next.usage : usage.plus(next.usage);
        return new RunResult(
            next.runId,
            next.sessionId == null || next.sessionId.isBlank() ? sessionId : next.sessionId,
            next.outcome,
            next.statusLabel,
            next.output,
            next.model,
            next.provider,
            next.error,
            summed,
            next.runtime != null ? next.runtime : runtime,
            joinSteer(pendingSteer, next.pendingSteer),
            pendingSteerKnown && next.pendingSteerKnown,
            next.providerBlocked,
            sessionLost || next.sessionLost);
    }


    /** run 번호만 바꾼 결과다. 다음 run 을 기다리다 실패했을 때 이 run 의 사용량을 남기면서 실행 줄의 run 번호는 기다리던 run 으로 둔다. */
    public RunResult withRunId(String otherRunId) {
        return new RunResult(otherRunId, sessionId, outcome, statusLabel, output, model, provider, error, usage, runtime, pendingSteer,
            pendingSteerKnown, providerBlocked, sessionLost);
    }


    private static String joinSteer(String earlier, String later) {
        if (earlier == null || earlier.isBlank()) {
            return later;
        }
        return later == null || later.isBlank() ? earlier : earlier + "\n" + later;
    }
}
