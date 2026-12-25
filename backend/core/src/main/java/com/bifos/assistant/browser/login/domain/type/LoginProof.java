package com.bifos.assistant.browser.login.domain.type;

/**
 * 로그인 카드를 마침으로 닫을 때 로그인됐는지를 무엇으로 아는가(docs/features/browser/in-chat-login/design.md 의 「마침 단추의 화면 확인」). 닫는 까닭과
 * 비서에게 전하는 글, 로그인을 마친 사건을 모두 이 값으로 정한다.
 */
public enum LoginProof {
    /** 서버가 로그인된 화면을 판단으로 확인했다. */
    CONFIRMED,
    /** 카드가 값 칸을 보였다. 화면을 다시 묻지 않고 마쳤다는 사람의 말을 믿는다. */
    TRUSTED,
    /** 확인하지 못했다. 볼 화면이나 진행 기록이 없거나 사람이 그대로 이어서 하기를 골랐다. 로그인을 마친 것으로 남기지 않는다. */
    UNCONFIRMED;


    /** 로그인을 마친 것으로 닫아도 되는가. */
    public boolean done() {
        return this != UNCONFIRMED;
    }
}
