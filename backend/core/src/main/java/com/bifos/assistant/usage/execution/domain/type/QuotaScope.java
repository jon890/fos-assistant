package com.bifos.assistant.usage.execution.domain.type;

/**
 * 실행이 하루 한도의 어느 쪽에 드는가(docs/features/admin/usage-daily-quota/design.md 의 "저장"). 실행을 시작할 때 한 번 적고 바꾸지 않는다.
 *
 * <p>칸이 비어 있으면 이 칸이 생기기 전의 실행이거나 모델을 정하지 못하고 끝난 실행이다. 한도에 세지 않는다.
 */
public enum QuotaScope {
    /** 그룹이 함께 쓰는 계정으로 돌았다. 오늘 금액에 드는 것은 이 값뿐이다. */
    SHARED,
    /** 품질 평가가 연 실행이거나 그 실행에서 이어진 일이다. 어느 계정으로 돌았든 이 값이다. */
    EVALUATION,
    /** 사용자가 연결한 자기 구독으로 돌았다. */
    PERSONAL;


    /** 앞 실행에서 이어받는 것은 평가인지뿐이다. 평가가 아니면 이 실행이 실제로 쓰는 계정을 적는다. */
    public static QuotaScope following(QuotaScope previous, QuotaScope own) {
        return previous == EVALUATION ? EVALUATION : own;
    }


    /** 이미 적힌 구분을 읽을 때 쓴다. 구분을 새로 정하는 자리는 {@code ResolvedModelTier} 뿐이다. */
    public boolean isShared() {
        return this == SHARED;
    }


    public boolean isPersonal() {
        return this == PERSONAL;
    }


    public boolean isEvaluation() {
        return this == EVALUATION;
    }
}
