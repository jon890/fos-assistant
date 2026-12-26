package com.bifos.assistant.quality.domain.type;

/**
 * 평가 문항이 통과하지 못한 까닭의 나눔이다. 까닭 코드마다 어느 쪽인지는 여기서만 정하고 화면은 옮겨 적기만 한다.
 */
public enum EvalCause {
    /** 비서가 답했고 기대와 다르다. */
    ANSWER,
    /** 정한 조건으로 답을 재지 못했다. */
    ENVIRONMENT,
    /** 시간 초과다. 비서가 헤맨 것과 느린 것이 섞여 있다. */
    TIMED_OUT,
    /** 코드만으로는 비서의 답인지 평가 환경인지 모른다. */
    UNKNOWN;


    /**
     * @param reasonCode 문항 결과의 까닭 코드. 없으면 null
     * @param failuresLeft 기대와 어긋난 까닭의 글이 결과에 남았는가
     */
    public static EvalCause of(String reasonCode, boolean failuresLeft) {
        return switch (reasonCode) {
            case "RULES" -> failuresLeft ? ANSWER : UNKNOWN;
            case "NO_ANSWER" -> ANSWER;
            case "MODEL_MISMATCH", "RUN_FAILED", "JUDGE_FAILED", "BUSY", "ENVIRONMENT", "INTERRUPTED", "NOT_RUN" -> ENVIRONMENT;
            case "TIMED_OUT" -> TIMED_OUT;
            case null, default -> UNKNOWN;
        };
    }
}
