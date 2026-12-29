package com.bifos.assistant.browser.login.application.dto;

/**
 * 판단 실행 하나의 결과다. {@link #toString()} 은 답 글을 내지 않는다.
 *
 * @param text 모델의 답 글. 없으면 null 이다
 * @param unanswered 물었지만 시간 초과나 연결 실패로 결과를 받지 못했는가. 묻지 않았거나, 거절당했거나, 실행이 실패로 끝났거나, 사람이 멈췄으면
 * 거짓이다
 */
public record LoginJudgeAnswer(String text, boolean unanswered) {

    /** 물었지만 답을 받지 못했다. 다시 물으면 답을 받을 수 있다. */
    public static final LoginJudgeAnswer UNANSWERED = new LoginJudgeAnswer(null, true);
    /** 답이 없고 다시 물을 까닭도 없다. */
    public static final LoginJudgeAnswer NONE = new LoginJudgeAnswer(null, false);


    public static LoginJudgeAnswer of(String text) {
        return new LoginJudgeAnswer(text, false);
    }


    @Override
    public String toString() {
        return "LoginJudgeAnswer[received=" + (text != null) + ", unanswered=" + unanswered + "]";
    }
}
