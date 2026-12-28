package com.bifos.assistant.browser.simpleauth.application.dto;

/**
 * 인증 요청 단추를 누른 뒤의 화면을 보고 요청이 나갔는지 판단한 결과다.
 *
 * @param reason 사이트가 요청을 받지 않은 까닭으로 보인 글. 사이트가 쓴 글이다. 거절이 아니거나 본인 정보가 섞였으면 빈 글이다
 * @param identityKept 거절이지만 까닭이 넣은 본인 정보와 상관없는가. 시간이 지난 화면이나 사이트의 오류가 그 예다. 분명하지 않으면 거짓이다
 */
public record SimpleAuthJudged(Outcome outcome, String reason, boolean identityKept) {

    public static final SimpleAuthJudged UNKNOWN = new SimpleAuthJudged(Outcome.UNKNOWN, "");


    public SimpleAuthJudged(Outcome outcome, String reason) {
        this(outcome, reason, false);
    }



    public enum Outcome {
        /** 승인을 기다리는 안내처럼 요청 뒤에만 나오는 것이 보인다. */
        SENT,
        /** 사이트가 까닭을 알리며 요청을 받지 않았다. */
        REFUSED,
        /** 화면만으로 알 수 없거나 판단하지 못했다. */
        UNKNOWN
    }
}
