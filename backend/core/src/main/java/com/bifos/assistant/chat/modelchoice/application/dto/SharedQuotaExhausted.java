package com.bifos.assistant.chat.modelchoice.application.dto;

/**
 * 한도를 다 쓴 지금 공용 범주로 새 글을 보내면 할 일이다. 화면이 보내기 전에 알린다.
 *
 * @param category 이어 갈 자기 구독의 범주. 멈추면 null 이다
 */
public record SharedQuotaExhausted(Action action, String category) {

    public enum Action {
        /** 자기 구독으로 이어 간다. */
        SWITCH,
        /** 쓸 자기 구독이 없어 거절한다. */
        STOP
    }


    public static SharedQuotaExhausted switchTo(String category) {
        return new SharedQuotaExhausted(Action.SWITCH, category);
    }


    public static SharedQuotaExhausted stop() {
        return new SharedQuotaExhausted(Action.STOP, null);
    }
}
