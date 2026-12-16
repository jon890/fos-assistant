package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LoginJudgeBasisTest {

    private static LoginJudgment judgment(JudgeStage stage, Integer error, String message) {
        return new LoginJudgment(true, stage, 1, 2, 3, List.of(), null, List.of(), List.of(), null, false, List.of(), null, error, null, List.of(), false,
            null, null, null, null, null, message);
    }


    @Test
    @DisplayName("값이 틀렸다는 판단은 판단이 고른 오류 글과 안내 한 줄을 근거로 남겨, 비밀번호가 틀렸는지 사이트가 막았는지 로그로 알 수 있다")
    void wrongStageKeepsErrorAndMessage() {
        LoginScreenDigest shown = new LoginScreenDigest(List.of(new LoginScreenDigest.Text(0, "아이디 또는 비밀번호를 잘못 입력했습니다.")), List.of());

        Optional<String> basis = LoginJudge.basis(judgment(JudgeStage.WRONG, 0, "비밀번호가 틀렸어요"), shown, List.of());

        assertThat(basis).hasValue("dialog=\"\", error=\"아이디 또는 비밀번호를 잘못 입력했습니다.\", message=\"비밀번호가 틀렸어요\"");
    }


    @Test
    @DisplayName("값이 틀렸다는 판단은 모델이 본 안내창 글을 80자까지 남긴다")
    void dialogKeepsFirstDialogClipped() {
        String longText = "가".repeat(120);
        LoginScreenDigest shown = new LoginScreenDigest(List.of(new LoginScreenDigest.Text(0, longText, -1, 0, true)), List.of());

        String basis = LoginJudge.basis(judgment(JudgeStage.WRONG, null, null), shown, List.of()).orElseThrow();

        String dialog = basis.substring("dialog=\"".length(), basis.indexOf("\", error="));
        assertThat(dialog).startsWith("가").hasSize(80);
    }


    @Test
    @DisplayName("쥔 값이 든 오류 글과 안내는 근거 로그에 남기지 않아 아이디나 비밀번호가 로그로 새지 않는다")
    void heldValueTextIsDropped() {
        LoginScreenDigest shown = new LoginScreenDigest(List.of(new LoginScreenDigest.Text(0, "fos-sample-user 님 비밀번호가 다릅니다")), List.of());

        String basis = LoginJudge.basis(judgment(JudgeStage.REJECTED, 0, "fos-sample-user 계정을 확인해 주세요"), shown, List.of("fos-sample-user"))
            .orElseThrow();

        assertThat(basis).doesNotContain("fos-sample-user").isEqualTo("dialog=\"\", error=\"\", message=\"\"");
    }


    @Test
    @DisplayName("틀림이 아닌 판단은 안내창이 떠도 근거 줄을 남기지 않아, 새 기기 알림 같은 안내창 글이 로그에 남지 않는다")
    void otherStageHasNoBasisEvenWithDialog() {
        LoginScreenDigest shown = new LoginScreenDigest(List.of(new LoginScreenDigest.Text(0, "새 기기에서 로그인했어요", -1, 0, true)), List.of());

        assertThat(LoginJudge.basis(judgment(JudgeStage.CAPTCHA, null, null), shown, List.of())).isEmpty();
        assertThat(LoginJudge.basis(judgment(JudgeStage.CREDENTIALS, null, null), shown, List.of())).isEmpty();
    }


    @Test
    @DisplayName("로그에 남길 사이트 글에서 숫자가 이어진 토막과 가림 표시(*)가 든 토막을 지워 전화번호나 부분 가린 아이디가 남지 않는다")
    void logSafeDropsDigitAndMaskedTokens() {
        assertThat(LoginJudge.logSafe("ab**** 계정에 010-1234-5678 로 인증번호 482913 을 보냈어요")).isEqualTo("계정에 로 인증번호 을 보냈어요");
        assertThat(LoginJudge.logSafe("비밀번호를 3번 잘못 입력했어요")).isEqualTo("비밀번호를 3번 잘못 입력했어요");
        assertThat(LoginJudge.logSafe(null)).isEmpty();
    }
}
