package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;

/**
 * 로그인 탭을 판정한 한 번의 결과와 그때 쓴 진행이다.
 *
 * @param step 정한 단계
 * @param form 읽은 칸 모양. 읽지 못했으면 null
 * @param progress 판정에 쓴 진행. 다음 판정에 그대로 넘긴다
 * @param submitted 이번에 받은 값을 칸에 넣고 제출했는가. 넣지 않았으면 받은 값을 저장 후보로 삼지 않는다
 */
public record Judged(LoginStep step, LoginForm form, LoginForm.Progress progress, boolean submitted) {

    /** 넣지 않은 판정이다. */
    public Judged(LoginStep step, LoginForm form, LoginForm.Progress progress) {
        this(step, form, progress, false);
    }
}
