package com.bifos.assistant.browser.login.application.dto;

import java.time.Instant;

/**
 * 카드로 받은 아이디나 비밀번호를 사이트에 넣은 기록이다. 진행 기록의 마지막에 낸 값과 함께 바꾸고 지운다.
 *
 * @param at 넣기 시작한 때. 사람이 값을 낸 때와 달리 다시 넣을 때마다 바뀐다
 * @param namedAt 그 값의 아이디를 낸 때. 비밀번호만 넣어 앞서 낸 아이디를 이어받았으면 {@code at} 보다 앞선다
 * @param accepted 사이트가 값을 받아들인 단계를, 다른 곳의 입력이나 로그인보다 먼저 보았는가. 그 뒤의 인증은 어디에서 마쳐도 그 값으로 끝난 로그인이다
 */
public record CardFill(Instant at, Instant namedAt, boolean accepted) {

    public static CardFill of(Instant at, Instant inheritedNameAt) {
        return new CardFill(at, inheritedNameAt == null ? at : inheritedNameAt, false);
    }


    public CardFill acceptedBySite() {
        return new CardFill(at, namedAt, true);
    }
}
