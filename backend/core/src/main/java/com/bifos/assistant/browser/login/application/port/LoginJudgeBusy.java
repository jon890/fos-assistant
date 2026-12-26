package com.bifos.assistant.browser.login.application.port;

/** 사용자의 동시 실행 자리가 없어 판단 실행을 시작하지 못했다. 다른 실행이 끝나면 다시 물을 수 있다. */
public class LoginJudgeBusy extends RuntimeException {

    public LoginJudgeBusy() {
        super("no free execution slot for judgment");
    }
}
