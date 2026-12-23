package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 공개 표시를 읽어도 되는 로그인 판단인지 본다. 입력 칸 수로는 거르지 않는다. */
class LoginSiteScreensTest {

    @Test
    @DisplayName("입력 칸이 없어도 로그인 화면으로 본 판단이면 공개 표시를 읽는다")
    void credentialsWithoutFieldsAreReadable() {
        assertThat(LoginSiteScreens.readable(judgment(JudgeStage.CREDENTIALS, LoginJudgment.Flow.NONE, List.of()))).isTrue();
        assertThat(LoginSiteScreens.readable(judgment(JudgeStage.CODE, LoginJudgment.Flow.NONE, List.of()))).isTrue();
    }


    @Test
    @DisplayName("로그인됐거나 계정이 보이거나 화면이 넘어가는 중이면 공개 표시를 읽지 않는다")
    void skipsLoggedInAndAccountScreens() {
        assertThat(LoginSiteScreens.readable(null)).isFalse();
        assertThat(LoginSiteScreens.readable(LoginJudgment.notLogin())).isFalse();
        assertThat(LoginSiteScreens.readable(judgment(JudgeStage.DONE, LoginJudgment.Flow.NONE, List.of()))).isFalse();
        assertThat(LoginSiteScreens.readable(judgment(JudgeStage.KEEP_ASK, LoginJudgment.Flow.NONE, List.of()))).isFalse();
        assertThat(LoginSiteScreens.readable(judgment(JudgeStage.ACCOUNT, LoginJudgment.Flow.NONE, List.of()))).isFalse();
        assertThat(LoginSiteScreens.readable(judgment(JudgeStage.CREDENTIALS, LoginJudgment.Flow.NONE, List.of(1)))).isFalse();
        assertThat(LoginSiteScreens.readable(judgment(JudgeStage.CREDENTIALS, new LoginJudgment.Flow(false, null, true, null), List.of()))).isFalse();
        assertThat(LoginSiteScreens.readable(judgment(JudgeStage.CREDENTIALS, new LoginJudgment.Flow(true, null, false, null), List.of()))).isFalse();
    }


    private static LoginJudgment judgment(JudgeStage stage, LoginJudgment.Flow flow, List<Integer> accounts) {
        return new LoginJudgment(true, stage, null, null, null, List.of(), null, List.of(), List.of(), null, false, List.of(), null, null, null, accounts,
            false, null, null, null, null, null, null, null, flow);
    }
}
