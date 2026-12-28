package com.bifos.assistant.chat.modelchoice.application.dto;

import java.time.Instant;

/**
 * 하루 한도를 보고 정한 결과다.
 *
 * @param model 이 실행이 쓸 값. 멈추면 null 이다
 * @param resetsAt 다 써서 자기 구독으로 넘겼거나 멈췄을 때 그 한도가 다시 채워지는 때. 그대로 돌면 null 이다
 */
public record SharedQuotaDecision(Outcome outcome, ResolvedModelTier model, Instant resetsAt) {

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
        return new SharedQuotaDecision(Outcome.KEPT, model, null);
    }


    public static SharedQuotaDecision switched(ResolvedModelTier model, Instant resetsAt) {
        return new SharedQuotaDecision(Outcome.SWITCHED, model, resetsAt);
    }


    public static SharedQuotaDecision exhausted(Instant resetsAt) {
        return new SharedQuotaDecision(Outcome.EXHAUSTED, null, resetsAt);
    }
}
