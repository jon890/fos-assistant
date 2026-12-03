package com.bifos.assistant.chat.modelchoice.application.port;

/**
 * 사용자가 넣은 개인 구독 토큰의 상태를 읽는다(Claude 구독 설계 「범주를 쓸 수 있는 조건」).
 *
 * <p>토큰 항목은 {@code chat} 보다 위층의 {@code subscription} 이 갖는다. 그래서 port 를 여기 두고 그쪽이 구현한다. 구현이
 * 없는 동안은 모든 사용자에게 토큰이 없는 것으로 본다.
 */
public interface PersonalCredentials {

    /** 그 사용자의 그 선언 토큰 항목이 「입력됨」 이거나 「거절됨」 인가. 없거나 「지우는 중」 이면 거짓이다. */
    boolean usable(Long userId, String declarationId);
}
