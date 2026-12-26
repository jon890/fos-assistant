package com.bifos.assistant.browser.lock.application.dto;

/**
 * 같은 대화의 앞 답이 띄운 로그인 카드가 브라우저를 붙잡고 있을 때, 새 글로 시작한 turn 에 알리는 재료다.
 *
 * @param state 그 카드를 지금 어떻게 할 수 있는가
 * @param site 로그인하는 사이트. 모르면 빈 글이다
 * @param openedMinutes 카드를 띄운 지 지난 분
 * @param delegated 맡긴 하위 작업이 띄운 카드인가. 로그인을 마치면 그 하위 작업이 스스로 이어 간다
 */
public record HeldLogin(State state, String site, long openedMinutes, boolean delegated) {

    /** 붙잡은 로그인 카드의 상태다. */
    public enum State {
        /** 새 카드로 바꿀 수 있다. */
        OPEN,
        /** 여기서 새로 열 수 없는 로그인 카드다. 사이트가 막았거나 플러그인이 연 카드다. */
        FIXED,
        /** 서버가 로그인의 결과를 확인하는 중이거나 이미 확인했다. 곧 끝나므로 바꾸지 않고 기다린다. */
        CHECKING,
        /** 사람이 카드나 원격 화면에서 로그인하는 중이거나, 값을 낸 뒤 휴대폰 승인을 기다리거나, 저장할 값을 카드에 다시 넣을 차례다. 언제 끝날지 몰라 바꾸지도 기다리지도 않는다. */
        HANDS_ON,
        /** 이번 요청이 자리를 넘겨받았다. 새 카드가 뜨면 앞 카드가 바뀐다. */
        REPLACED,
        /** 사람이 그 로그인을 기다린다. 카드를 그대로 두고, 로그인이 끝나면 카드를 띄운 일을 이어 간다. */
        KEPT
    }
}
