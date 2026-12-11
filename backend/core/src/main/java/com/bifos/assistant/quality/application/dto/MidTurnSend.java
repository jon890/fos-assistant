package com.bifos.assistant.quality.application.dto;

/**
 * 앞 차례의 답이 도는 중에 보낼 다음 차례 글과 그 결과다(차례의 {@code whileRunning}, docs/features/admin/agent-quality/design.md 의 「묶음 파일」).
 * 보내는 쪽이 결과를 적고 실행기가 읽는다.
 */
public final class MidTurnSend {

    private final String text;
    private boolean sent;
    private boolean judged;


    public MidTurnSend(String text) {
        this.text = text;
    }


    public String text() {
        return text;
    }


    /** 답이 도는 중에 대기 줄에 넣었다. */
    public boolean sent() {
        return sent;
    }


    /** 넣은 글이 판단 대상 표시를 받았다. 거짓이면 판단을 타지 않고 보통 대기 글로 갔다. */
    public boolean judged() {
        return judged;
    }


    /** 대기 줄에 넣었고 판단 대상 표시를 받았는지 적는다. */
    public void markSent(boolean judgedNow) {
        this.sent = true;
        this.judged = judgedNow;
    }
}
