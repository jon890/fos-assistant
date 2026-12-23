package com.bifos.assistant.runtime.application.dto;

import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;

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

    /** 고른 제공자의 사용 한도가 차서 실패한 실행의 {@code statusLabel} 이다. 다른 모델로 넘기지 않는다. */
    public static final String QUOTA_EXHAUSTED = "model_quota_exhausted";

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


    /** 고른 제공자의 사용 한도가 차서 실패했는가. */
    public boolean quotaExhausted() {
        return QUOTA_EXHAUSTED.equals(statusLabel);
    }


    /** 성공했는데 답 글이 비었거나 공백뿐인가. */
    public boolean succeededWithoutAnswer() {
        return succeeded() && (output == null || output.isBlank());
    }


    /**
     * 중지한 대화 turn 에서 답으로 쓸 글이다. 없으면 null 이다.
     *
     * <p>Hermes 가 취소로 끝낸 run 의 {@code output} 은 답이 아니다. 시작 전에 멈추면 Hermes 가 중지 안내 글을 담는다.
     * ACP 는 모은 답 조각을 취소 결과의 {@code output} 으로 주므로 그대로 쓴다.
     *
     * @param kind 이 실행이 돈 런타임
     */
    public String stoppedAnswer(RuntimeKind kind) {
        boolean notice = outcome == RunOutcome.CANCELLED && kind == RuntimeKind.HERMES;
        return notice || output == null || output.isBlank() ? null : output;
    }


    /**
     * 같은 세션에 이어 보낸 run 의 결과와 합친다. 답과 상태, 끼워 넣지 못한 글은 {@code next} 의 것이고 사용량은 두 run 을 더한다. 끼워 넣지 못한 글이
     * 돌아온 run 뒤에는 이어 보내지 않으므로 이 run 의 글은 없다.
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
            next.pendingSteer,
            pendingSteerKnown && next.pendingSteerKnown,
            next.providerBlocked,
            sessionLost || next.sessionLost);
    }


    /** run 번호만 바꾼 결과다. 다음 run 을 기다리다 실패했을 때 이 run 의 사용량을 남기면서 실행 줄의 run 번호는 기다리던 run 으로 둔다. */
    public RunResult withRunId(String otherRunId) {
        return new RunResult(otherRunId, sessionId, outcome, statusLabel, output, model, provider, error, usage, runtime, pendingSteer,
            pendingSteerKnown, providerBlocked, sessionLost);
    }
}
