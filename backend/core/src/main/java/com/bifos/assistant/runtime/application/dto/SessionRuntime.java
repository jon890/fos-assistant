package com.bifos.assistant.runtime.application.dto;

/**
 * 세션 하나가 마지막으로 실제로 쓴 provider 와 모델이다.
 *
 * <p>두 곳에서 온다. {@code GET /api/sessions/{session_id}} 의 세션 행과, v0.21.5 {@code GET /v1/runs/{run_id}} 의
 * {@code runtime} 이다. 같은 실행 조회의 {@code model} 칸은 우리가 보낸 값을 되돌려 줄 뿐이라 넘김이 일어난 실행에서는
 * 실제와 어긋난다.
 *
 * @param conflicting 같은 실행의 응답이 서로 다른 모델이나 제공자를 명시했는가
 * @param confirmed 요청값을 보충하지 않고 실제 사용한 짝을 확인했는가
 * @param model 실제로 돈 모델. 읽지 못하면 null
 * @param provider 실제로 돈 provider. 세션 조회가 주지 않으면 null
 */
public record SessionRuntime(String model, String provider, boolean confirmed, boolean conflicting) {

    public SessionRuntime {
        model = model == null || model.isBlank() ? null : model;
        provider = provider == null || provider.isBlank() ? null : provider;
        confirmed = confirmed && !conflicting && model != null && provider != null;
    }


    public SessionRuntime(String model, String provider, boolean confirmed) {
        this(model, provider, confirmed, false);
    }


    /** 한 응답에서 받은 두 칸이다. */
    public SessionRuntime(String model, String provider) {
        this(model, provider, true);
    }


    /** 정산에는 빈 칸만 보충한다. 서로 다른 응답에서 모은 짝은 단독 근거가 없거나 모순이 있으면 확정하지 않는다. */
    public SessionRuntime supplement(SessionRuntime other) {
        if (other == null) {
            return this;
        }
        boolean conflict = conflicting || other.conflicting || disagrees(model, other.model) || disagrees(provider, other.provider);
        return new SessionRuntime(model == null ? other.model : model, provider == null ? other.provider : provider,
            confirmed || other.confirmed, conflict);
    }


    private static boolean disagrees(String first, String second) {
        return first != null && second != null && !first.equals(second);
    }
}
