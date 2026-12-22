package com.bifos.assistant.chat.modelchoice.application.port;

import java.util.OptionalInt;

/**
 * 사용자가 넣은 개인 구독 토큰의 상태를 읽는다(Claude 구독 설계 「범주를 쓸 수 있는 조건」).
 *
 * <p>토큰 항목은 {@code chat} 보다 위층의 {@code subscription} 이 갖는다. 그래서 port 를 여기 두고 그쪽이 구현한다.
 */
public interface PersonalCredentials {

    /** 그 사용자의 그 선언 토큰 항목이 「입력됨」 이거나 「거절됨」 인가. 없거나 「지우는 중」 이면 거짓이다. */
    boolean usable(Long userId, String declarationId);


    /**
     * 그 토큰 항목이 「거절됨」 이거나, 넣은 날로부터 {@code lifetimeDays} 가 지났는가. 사람 없는 실행은 그런 토큰의 범주를 쓰지 않는다.
     *
     * @param lifetimeDays 선언의 토큰 수명 일수. 선언이 밝히지 않으면 비어 있고 만료는 보지 않는다
     */
    boolean rejectedOrExpired(Long userId, String declarationId, OptionalInt lifetimeDays);


    /** 지우는 중을 포함해 그 선언의 항목이 남아 있는가. */
    boolean contains(Long userId, String declarationId);


    /** 상태와 관계없이 그 사용자의 토큰 항목이 하나라도 남았는가. */
    boolean containsAny(Long userId);
}
