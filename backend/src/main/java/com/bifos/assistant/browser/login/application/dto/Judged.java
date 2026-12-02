package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;

/**
 * 로그인 탭을 판정한 한 번의 결과다. {@code form} 은 읽지 못했으면 null 이고, {@code progress} 는 다음 판정에 그대로 넘긴다. {@code submitted} 는
 * 받은 값을 칸에 넣고 제출했는지이고, 넣지 않았으면 받은 값을 저장 후보로 삼지 않는다.
 */
public record Judged(LoginStep step, LoginForm form, LoginForm.Progress progress, boolean submitted) {

    /** 넣지 않은 판정이다. */
    public Judged(LoginStep step, LoginForm form, LoginForm.Progress progress) {
        this(step, form, progress, false);
    }
}
