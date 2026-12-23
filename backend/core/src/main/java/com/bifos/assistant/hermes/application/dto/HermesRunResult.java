package com.bifos.assistant.hermes.application.dto;

import com.bifos.assistant.runtime.application.dto.SessionRuntime;

import com.bifos.assistant.runtime.domain.TokenUsage;

/**
 * 끝난 실행 하나를 {@code GET /v1/runs/{run_id}} 에서 읽은 것이다.
 *
 * <p>{@code model} 은 실제로 돈 모델이 아니다. Hermes 는 실행을 만들 때 요청 본문의 값을 한 번 적고
 * 끝난 뒤에 다시 쓰지 않는다. 실제로 돈 모델은 {@link SessionRuntime} 이 갖는다.
 *
 * @param error 실패했을 때 Hermes 가 적은 글. 성공하면 비어 있다
 * @param pendingSteer 끼워 넣었지만 모델에 넣지 못하고 끝나 돌아온 글. 여러 글은 줄바꿈으로 이어져 온다. 없으면 null 이다
 * @param pendingSteerKnown {@code pendingSteer} 를 아는가. 거짓이면 넣지 못한 글이 있었는지 모른다. Hermes 가 끝 사건을 주지 않고
 * 조회 응답에도 그 값이 없을 때다(v0.23.2). 부르는 쪽은 끼운 글을 「전달됐는지 확인 못 함」 으로 다룬다
 */
public record HermesRunResult(
    String runId,
    String sessionId,
    String status,
    String output,
    String model,
    String provider,
    String error,
    TokenUsage usage,
    SessionRuntime runtime,
    String pendingSteer,
    boolean pendingSteerKnown) {

    /** {@code pending_steer} 를 아는 결과로 만든다. 지금까지의 모든 자리가 쓴다. */
    public HermesRunResult(
        String runId,
        String sessionId,
        String status,
        String output,
        String model,
        String provider,
        String error,
        TokenUsage usage,
        SessionRuntime runtime,
        String pendingSteer) {
        this(runId, sessionId, status, output, model, provider, error, usage, runtime, pendingSteer, true);
    }


    /** 돌아온 글 없이 만든다. {@code pending_steer} 를 읽지 않는 자리와 테스트가 쓴다. */
    public HermesRunResult(
        String runId,
        String sessionId,
        String status,
        String output,
        String model,
        String provider,
        String error,
        TokenUsage usage,
        SessionRuntime runtime) {
        this(runId, sessionId, status, output, model, provider, error, usage, runtime, null);
    }


    /**
     * {@code runtime} 없이 만든다. v0.21.5 의 {@code runtime} 을 읽지 않는 자리와 테스트가 쓴다.
     *
     * <p>{@code runtime} 은 v0.21.5 실행 조회가 싣는 실제로 돈 provider 와 모델이다. {@code model}, {@code provider}
     * 와 달리 요청을 되돌려 준 값이 아니다. 없으면 null 이다.
     */
    public HermesRunResult(
        String runId,
        String sessionId,
        String status,
        String output,
        String model,
        String provider,
        String error,
        TokenUsage usage) {
        this(runId, sessionId, status, output, model, provider, error, usage, null);
    }


    /**
     * 그 provider 의 계정이 전부 막혔을 때 Hermes 가 붙이는 고정 접두사다.
     *
     * <p>{@code _ProviderAuthResolutionError} 하나만 이 경로를 타므로 판정 근거로 쓸 수 있다. 다른
     * 실패 글은 상류 provider 가 보낸 것이라 문구가 바뀔 수 있어 판정에 쓰지 않는다.
     */
    public static final String PROVIDER_AUTH_FAILED_PREFIX = "⚠️ Provider authentication failed:";

    /** 한도가 풀리기 전인 제공자를 준비하다 실패했을 때 Hermes 가 종료 사건의 {@code error} 에 적는 글이다. */
    public static final String QUOTA_EXHAUSTED = "quota exhausted (429)";


    /** 오류 글 없이 만든다. 실패 판정이 필요 없는 자리에서 쓴다. */
    public static HermesRunResult of(
        String runId,
        String sessionId,
        String status,
        String output,
        String model,
        String provider,
        TokenUsage usage) {
        return new HermesRunResult(runId, sessionId, status, output, model, provider, null, usage);
    }


    public boolean succeeded() {
        return "completed".equalsIgnoreCase(status);
    }


    /** 이 provider 의 계정이 전부 막혀 실패했는가. 그 실행은 {@code PROVIDER_BLOCKED} 로 남는다. */
    public boolean providerBlocked() {
        return !succeeded() && error != null && error.startsWith(PROVIDER_AUTH_FAILED_PREFIX);
    }


    /**
     * 고른 제공자의 사용 한도가 차서 모델을 부르지 못하고 실패했는가. 그 실행은 {@code MODEL_QUOTA_EXHAUSTED} 로 남는다.
     *
     * <p>Hermes 가 스스로 적은 {@code quota exhausted (429)} 만 본다. 상류 제공자가 보낸 글로는 판정하지 않는다.
     */
    public boolean quotaExhausted() {
        return !succeeded() && error != null && error.contains(QUOTA_EXHAUSTED);
    }
}
