package com.bifos.assistant.quality.domain.type;

/** 평가 정리를 마쳤는지, 남은 정리를 다시 시도해야 하는지 나타낸다. */
public enum EvalCleanupOutcome {
    CLEANED,
    REJECTED,
    RETRY;


    public static EvalCleanupOutcome of(boolean cleaned) {
        return cleaned ? CLEANED : RETRY;
    }


    public EvalCleanupOutcome and(EvalCleanupOutcome other) {
        if (this == RETRY || other == RETRY) {
            return RETRY;
        }
        return this == REJECTED || other == REJECTED ? REJECTED : CLEANED;
    }
}
