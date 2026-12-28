package com.bifos.assistant.chat.modelchoice.application.dto;

/**
 * 오늘 공용 한도를 다 쓴 사용자가 한 에이전트에서 공용 범주로 새 부탁을 보내면 할 일이다.
 *
 * @param category 이어 갈 자기 구독 범주의 선언 id. 멈추면 null 이다
 */
public record SharedQuotaFallback(Action action, String category) {

    /** 다 썼을 때의 갈래다. */
    public enum Action {
        /** 자기 구독으로 이어 간다. */
        SWITCH,
        /** 새 부탁을 받지 않는다. */
        STOP
    }


    public static SharedQuotaFallback switchTo(String category) {
        return new SharedQuotaFallback(Action.SWITCH, category);
    }


    public static SharedQuotaFallback stop() {
        return new SharedQuotaFallback(Action.STOP, null);
    }
}
