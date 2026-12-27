package com.bifos.assistant.chat.modelchoice.application.dto;

/**
 * 하루 한도를 보고 정한 결과다.
 *
 * @param model 이 실행이 쓸 값. 멈추면 null 이다
 */
public record SharedQuotaDecision(Outcome outcome, ResolvedModelTier model) {

    /** 판정이 정한 갈래다. */
    public enum Outcome {
        /** 처음 정한 범주 그대로 돈다. */
        KEPT,
        /** 공용 한도를 다 써 자기 구독으로 넘겼다. */
        SWITCHED,
        /** 공용 한도를 다 썼고 넘길 자기 구독이 없어 시작하지 않는다. */
        EXHAUSTED
    }


    /** 한도를 다 써 자기 구독으로 넘겼는가. */
    public boolean switched() {
        return outcome == Outcome.SWITCHED;
    }


    public static SharedQuotaDecision kept(ResolvedModelTier model) {
        return new SharedQuotaDecision(Outcome.KEPT, model);
    }


    public static SharedQuotaDecision switched(ResolvedModelTier model) {
        return new SharedQuotaDecision(Outcome.SWITCHED, model);
    }


    public static SharedQuotaDecision exhausted() {
        return new SharedQuotaDecision(Outcome.EXHAUSTED, null);
    }
}
