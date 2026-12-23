package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.LoginJudgment;

/**
 * 공개 표시를 읽어도 되는 로그인 판단이다. 입력 칸 수로 제외하지 않는다. 기존 판단이 로그인 화면으로 본 문서만 읽고, 로그인됐거나 계정이 보이는 화면은 읽지
 * 않는다.
 */
final class LoginSiteScreens {

    private LoginSiteScreens() {
    }


    /** 그 판단이 본 최상위 문서에서 공개 이름과 파비콘을 읽어도 되는가. */
    static boolean readable(LoginJudgment judgment) {
        if (judgment == null || !judgment.login() || judgment.stage() == null) {
            return false;
        }
        LoginJudgment.Flow flow = judgment.flow();
        if (flow != null && (flow.done() || flow.moving())) {
            return false;
        }
        if (judgment.accounts() != null && !judgment.accounts().isEmpty()) {
            return false;
        }
        return switch (judgment.stage()) {
            case DONE, KEEP_ASK, ACCOUNT -> false;
            default -> true;
        };
    }
}
