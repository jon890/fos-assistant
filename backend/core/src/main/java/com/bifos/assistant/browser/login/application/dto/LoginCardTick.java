package com.bifos.assistant.browser.login.application.dto;

/** 접힌 로그인 카드를 한 번 따라가 본 결과와, 펼쳤거나 끝났을 때의 카드다. 기다리거나 그만볼 때 {@code state} 는 null 이다. */
public record LoginCardTick(Kind kind, LoginCardState state) {

    /** 한 번 본 결과의 종류다. */
    public enum Kind {
        /** 판단 중이거나 잠금을 잡지 못했다. 다음 차례에 다시 본다 */
        WAIT,
        /** 기록이 없거나 닫혔거나 이미 펼쳤다. 그만 본다 */
        GONE,
        /** 로그인이 끝나 저장했다 */
        DONE,
        /** 사람이 할 단계로 펼쳤다 */
        REOPENED,
        /** 값을 보낸 때와 같은 단계이고 그 뒤 제출이 없어 다시 열기 알림 없이 접힘만 풀었다. 웹의 다음 읽기가 넣던 칸을 그대로 보인다 */
        UNFOLDED
    }


    public static LoginCardTick of(Kind kind) {
        return new LoginCardTick(kind, null);
    }
}
