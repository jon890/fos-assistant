package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 모델의 판단 답을 화면 요약과 맞춰 확인하는 규칙을 본다(in-chat-login 설계 「PR8 판단 호출」 의 결과 확인). */
class LoginJudgmentReaderTest {

    /** 글 0~9, 아이디 칸 1, 비밀번호 칸 2, 로그인 단추 3, 간편 로그인 단추 4, 링크 5, 숫자 칸 6, 역할만 단추인 div 7. */
    private static final LoginScreenDigest SCREEN = new LoginScreenDigest(
        IntStream.range(0, 10).mapToObj(n -> new LoginScreenDigest.Text(n, "글 " + n)).toList(),
        List.of(
            new LoginScreenDigest.Element(1, "input", "email", "", "이메일"),
            new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"),
            new LoginScreenDigest.Element(3, "button", "submit", "", "로그인"),
            new LoginScreenDigest.Element(4, "button", "button", "", "Google 로 계속하기"),
            new LoginScreenDigest.Element(5, "a", "", "", "비밀번호 찾기"),
            new LoginScreenDigest.Element(6, "input", "number", "", "인증번호"),
            new LoginScreenDigest.Element(7, "div", "", "button", "카카오"),
            new LoginScreenDigest.Element(100_000, "img", "", "", "captcha.png")));


    @Test
    @DisplayName("보안 질문의 글과 답 칸, 그림 글자의 그림과 글자 칸, 다른 그림 단추를 번호로 받는다")
    void readsQuestionAndCaptcha() {
        LoginJudgment question = read("{\"login\": true, \"stage\": \"question\", \"question\": 2, \"answer\": 6}").orElseThrow();
        LoginJudgment captcha = read("{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 100000, \"field\": 6, \"refresh\": 3}}")
            .orElseThrow();

        assertThat(question.stage()).isEqualTo(JudgeStage.QUESTION);
        assertThat(List.of(question.question(), question.answer())).containsExactly(2, 6);
        assertThat(captcha.stage()).isEqualTo(JudgeStage.CAPTCHA);
        assertThat(captcha.captcha()).isEqualTo(new LoginJudgment.Captcha(100_000, 6, 3, null));
    }


    @Test
    @DisplayName("그림 글자의 질문 글 번호를 받고, 화면에 없는 번호나 숫자가 아닌 값이면 판단을 버리지 않고 질문 글만 비운다")
    void readsCaptchaPrompt() {
        LoginJudgment asked = read("{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 100000, \"field\": 6, \"prompt\": 4}}")
            .orElseThrow();
        LoginJudgment missing = read("{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 100000, \"field\": 6, \"prompt\": 77}}")
            .orElseThrow();
        LoginJudgment wrongKind = read("{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 100000, \"field\": 6, \"prompt\": \"총 금액\"}}")
            .orElseThrow();

        assertThat(asked.captcha()).isEqualTo(new LoginJudgment.Captcha(100_000, 6, null, 4));
        assertThat(missing.captcha().prompt()).isNull();
        assertThat(wrongKind.captcha().prompt()).isNull();
    }


    @Test
    @DisplayName("답 칸이 비밀번호 칸이거나, 그림 번호가 그림 요소가 아니거나, 질문 번호가 글이 아니면 판단 실패다")
    void rejectsWrongQuestionAndCaptchaKinds() {
        assertThat(read("{\"login\": true, \"stage\": \"question\", \"question\": 2, \"answer\": 2}")).isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"question\", \"question\": 77, \"answer\": 6}")).isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 3, \"field\": 6}}")).isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 100000, \"field\": 3}}")).isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"captcha\", \"captcha\": 100000}")).isEmpty();
    }


    @Test
    @DisplayName("고른 칸과 단추, 간편 로그인 제공자를 번호로 받는다")
    void readsCredentialsScreen() {
        LoginJudgment judged = read("""
            {"login": true, "stage": "credentials", "username": 1, "password": 2, "submit": 3,
             "providers": [{"n": 4, "site": "google.com"}, {"n": 7, "site": "kakao.com"}], "code": null, "codeRequests": [],
             "guide": [], "remainingSeconds": null, "expired": false, "buttons": [], "resend": null, "error": null,
             "consent": null, "accounts": [], "blocked": false}
            """).orElseThrow();

        assertThat(judged.stage()).isEqualTo(JudgeStage.CREDENTIALS);
        assertThat(List.of(judged.username(), judged.password(), judged.submit())).containsExactly(1, 2, 3);
        assertThat(judged.providers()).containsExactly(new LoginJudgment.Provider(4, "google.com"), new LoginJudgment.Provider(7, "kakao.com"));
    }


    @Test
    @DisplayName("JSON 앞뒤에 글이 붙어도 그 객체만 읽고, 로그인 화면이 아니면 다른 칸을 보지 않는다")
    void readsNotLoginWithSurroundingText() {
        LoginJudgment judged = read("답:\n```json\n{\"login\": false, \"stage\": \"아무거나\", \"password\": 99}\n```").orElseThrow();

        assertThat(judged.login()).isFalse();
        assertThat(judged.stage()).isNull();
        assertThat(judged.password()).isNull();
    }


    @Test
    @DisplayName("요약에 없는 번호, 종류가 맞지 않는 요소, 모르는 단계, 모양이 틀린 답은 판단 실패다")
    void rejectsWrongNumbersKindsAndShapes() {
        assertThat(read("{\"login\": true, \"stage\": \"credentials\", \"password\": 42}")).as("요약에 없는 번호").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"credentials\", \"password\": 1}")).as("비밀번호가 아닌 칸").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"credentials\", \"username\": 2}")).as("비밀번호 칸을 아이디로").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"credentials\", \"submit\": 1}")).as("입력 칸을 단추로").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"code\", \"code\": 2}")).as("비밀번호 칸을 인증번호로").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"wrong\", \"error\": 12}")).as("요약에 없는 글 번호").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"approval\", \"buttons\": [3, 1]}")).as("목록 안의 입력 칸").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"approve\"}")).as("모르는 단계").isEmpty();
        assertThat(read("{\"login\": \"yes\", \"stage\": \"done\"}")).as("login 이 참거짓이 아님").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"done\", \"buttons\": 3}")).as("목록 자리에 숫자").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"done\", \"expired\": \"no\"}")).as("참거짓 자리에 글").isEmpty();
        assertThat(read("로그인 화면입니다")).as("JSON 없음").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"done\"}" + " ".repeat(LoginJudgmentReader.MAX_ANSWER))).as("너무 긴 답").isEmpty();
    }


    @Test
    @DisplayName("등록 도메인이 아닌 제공자 단추만 빼고 판단은 받는다")
    void dropsProvidersWhoseSiteIsNotARegisteredDomain() {
        LoginJudgment judged = read("""
            {"login": true, "stage": "credentials", "providers": [
              {"n": 4, "site": "accounts.google.com"}, {"n": 4, "site": "com"}, {"n": 4}, {"n": 7, "site": "Kakao.com"}]}
            """).orElseThrow();

        assertThat(judged.providers()).containsExactly(new LoginJudgment.Provider(7, "kakao.com"));
    }


    @Test
    @DisplayName("목록은 정한 개수에서 자르고 남은 초는 0 부터 1800 까지만 받는다")
    void cutsListsAndClampsSeconds() {
        LoginJudgment judged = read("""
            {"login": true, "stage": "approval", "guide": [0, 1, 2, 3, 4], "buttons": [3, 4, 5, 7, 3], "codeRequests": [3, 4, 5, 7],
             "accounts": [3, 4, 5, 7, 3, 4, 5, 7, 3], "remainingSeconds": 1801, "expired": true}
            """).orElseThrow();

        assertThat(judged.guide()).containsExactly(0, 1, 2);
        assertThat(judged.buttons()).hasSize(LoginJudgmentReader.MAX_BUTTONS);
        assertThat(judged.codeRequests()).hasSize(LoginJudgmentReader.MAX_CODE_REQUESTS);
        assertThat(judged.accounts()).hasSize(LoginJudgmentReader.MAX_ACCOUNTS);
        assertThat(judged.remainingSeconds()).isNull();
        assertThat(judged.expired()).isTrue();
        assertThat(read("{\"login\": true, \"stage\": \"approval\", \"remainingSeconds\": 90}").orElseThrow().remainingSeconds()).isEqualTo(90);
    }


    @Test
    @DisplayName("승인 단추는 쓰임을 함께 받고, 목록 밖 쓰임과 번호만 온 단추는 쓰임이 없다")
    void readsButtonUses() {
        LoginJudgment judged = read("""
            {"login": true, "stage": "approval", "buttons": [{"n": 3, "use": "resend"}, {"n": 4, "use": "Other_Method"},
              {"n": 5, "use": "외워 둔 글"}, 7]}
            """).orElseThrow();

        assertThat(judged.buttons()).containsExactly(new LoginJudgment.Button(3, ButtonUse.RESEND), new LoginJudgment.Button(4, ButtonUse.OTHER_METHOD),
            new LoginJudgment.Button(5, null), new LoginJudgment.Button(7, null));
        assertThat(read("{\"login\": true, \"stage\": \"approval\", \"buttons\": [{\"n\": 1, \"use\": \"resend\"}]}")).as("입력 칸을 단추로").isEmpty();
    }


    @Test
    @DisplayName("동의 화면의 항목 글과 허용 단추도 번호와 종류를 본다")
    void checksConsentNumbers() {
        LoginJudgment judged = read("{\"login\": true, \"stage\": \"consent\", \"consent\": {\"items\": [0, 1], \"allow\": 3}}").orElseThrow();

        assertThat(judged.consent()).isEqualTo(new LoginJudgment.Consent(List.of(0, 1), 3));
        assertThat(read("{\"login\": true, \"stage\": \"consent\", \"consent\": {\"items\": [0], \"allow\": 2}}")).isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"consent\", \"consent\": [0]}")).isEmpty();
    }


    /** 아이디 칸 1, 비밀번호 칸 2, 로그인 단추 3, 체크 상자 4, 스위치 5, 쓸 수 없는 체크 상자 6, 유지 질문의 확인 단추 7. */
    private static final LoginScreenDigest KEEP_SCREEN = new LoginScreenDigest(List.of(new LoginScreenDigest.Text(0, "로그인 상태 유지")),
        List.of(
            new LoginScreenDigest.Element(1, "input", "text", "", "아이디"),
            new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"),
            new LoginScreenDigest.Element(3, "button", "submit", "", "로그인"),
            new LoginScreenDigest.Element(4, "input", "checkbox", "", "로그인 상태 유지"),
            new LoginScreenDigest.Element(5, "div", "", "switch", "자동 로그인"),
            new LoginScreenDigest.Element(6, "input", "checkbox", "", "로그인 상태 유지", "", "", "", -1, "", true),
            new LoginScreenDigest.Element(7, "button", "button", "", "확인")));


    @Test
    @DisplayName("로그인 칸 화면의 keep 은 체크 상자나 스위치 번호로 받고, 유지 질문 화면의 keep 은 단추 번호로 받는다")
    void readsKeepByStage() {
        assertThat(readKeep("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"password\": 2, \"submit\": 3, \"keep\": 4}").keep())
            .isEqualTo(4);
        assertThat(readKeep("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"password\": 2, \"submit\": 3, \"keep\": 5}").keep())
            .isEqualTo(5);
        LoginJudgment ask = readKeep("{\"login\": true, \"stage\": \"keep_ask\", \"keep\": 7}");
        assertThat(ask.stage()).isEqualTo(JudgeStage.KEEP_ASK);
        assertThat(ask.keep()).isEqualTo(7);
    }


    @Test
    @DisplayName("keep 이 단계에 맞지 않는 요소이거나 쓸 수 없거나 숫자가 아니면 keep 만 비우고 나머지 판단은 그대로 받는다")
    void dropsOnlyKeepWhenItDoesNotFit() {
        List<String> wrong = List.of("3", "6", "77", "\"4\"", "[4]");
        for (String keep : wrong) {
            LoginJudgment judged = readKeep("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"password\": 2, \"submit\": 3, \"keep\": "
                + keep + "}");
            assertThat(judged.keep()).as("keep=%s", keep).isNull();
            assertThat(List.of(judged.username(), judged.password(), judged.submit())).containsExactly(1, 2, 3);
        }
        assertThat(readKeep("{\"login\": true, \"stage\": \"keep_ask\", \"keep\": 4}").keep()).isNull();
        assertThat(readKeep("{\"login\": true, \"stage\": \"done\", \"keep\": 4}").keep()).isNull();
        assertThat(readKeep("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"password\": 2, \"submit\": 3}").keep()).isNull();
    }


    private static LoginJudgment readKeep(String answer) {
        return LoginJudgmentReader.read(answer, KEEP_SCREEN).orElseThrow();
    }


    private static Optional<LoginJudgment> read(String answer) {
        return LoginJudgmentReader.read(answer, SCREEN);
    }
}
