package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.stream.Stream;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
        assertThat(captcha.captcha()).isEqualTo(new LoginJudgment.Captcha(100_000, 6, 3));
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


    @ParameterizedTest
    @ValueSource(strings = {"credentials", "wrong", "rejected", "human", "approval"})
    @DisplayName("2차 비밀번호를 묻는다는 답이면 단계와 칸을 어떻게 골랐든 비밀번호 칸 없이 사람이 할 화면으로 읽는다")
    void secondPasswordIsHuman(String stage) {
        LoginJudgment judged = read("{\"login\": true, \"stage\": \"" + stage + "\", \"passwordField\": 2, \"secondPasswordScreen\": true}").orElseThrow();

        assertThat(judged.stage()).isEqualTo(JudgeStage.HUMAN);
        assertThat(judged.password()).isNull();
        assertThat(judged.flow().secondPassword()).isTrue();
    }


    @Test
    @DisplayName("2차 비밀번호가 아니라고 했거나 답하지 않았으면 고른 로그인 비밀번호 칸을 그대로 받고, 인증번호 단계는 바꾸지 않는다")
    void loginPasswordStays() {
        for (String second : List.of("", ", \"secondPasswordScreen\": false", ", \"secondPasswordScreen\": \"true\"")) {
            LoginJudgment judged = read("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 2" + second + "}").orElseThrow();
            assertThat(judged.stage()).as(second).isEqualTo(JudgeStage.CREDENTIALS);
            assertThat(judged.password()).as(second).isEqualTo(2);
        }
        assertThat(read("{\"login\": true, \"stage\": \"code\", \"code\": 6, \"secondPasswordScreen\": true}").orElseThrow().stage()).isEqualTo(JudgeStage.CODE);
    }


    @Test
    @DisplayName("고른 칸과 단추, 간편 로그인 제공자를 번호로 받는다")
    void readsCredentialsScreen() {
        LoginJudgment judged = read("""
            {"login": true, "stage": "credentials", "username": 1, "passwordField": 2, "submit": 3,
             "providers": [{"n": 4, "site": "google.com"}, {"n": 7, "site": "kakao.com"}], "code": null, "codeRequests": [],
             "guide": [], "remainingSeconds": null, "expired": false, "buttons": [], "resend": null, "error": null,
             "consent": null, "accounts": [], "blocked": false}
            """).orElseThrow();

        assertThat(judged.stage()).isEqualTo(JudgeStage.CREDENTIALS);
        assertThat(List.of(judged.username(), judged.password(), judged.submit())).containsExactly(1, 2, 3);
        assertThat(judged.providers()).containsExactly(new LoginJudgment.Provider(4, "google.com"), new LoginJudgment.Provider(7, "kakao.com"));
    }


    @Test
    @DisplayName("고리의 답(넘어가는 중, 서비스, 끝)과 화면 제목, 물음 한 줄을 받고, 로그인 화면이 아니라는 답에도 끝과 제목을 남긴다")
    void readsLoopAnswer() {
        LoginJudgment moving = read("{\"login\": false, \"moving\": true, \"service\": \"provider\"}").orElseThrow();
        LoginJudgment done = read("{\"login\": false, \"done\": true, \"service\": \"site\", \"title\": 2}").orElseThrow();
        LoginJudgment ask = read("""
            {"login": true, "stage": "human", "service": "site", "done": false, "title": 1, "message": "기존 계정으로 로그인할까요?",
             "buttons": [{"n": 3, "use": "continue"}, {"n": 4, "use": "cancel"}]}
            """).orElseThrow();

        assertThat(moving.flow()).isEqualTo(new LoginJudgment.Flow(true, LoginJudgment.Service.PROVIDER, false, null));
        assertThat(done.flow().done()).isTrue();
        assertThat(done.title()).isEqualTo(2);
        assertThat(ask.title()).isEqualTo(1);
        assertThat(ask.message()).isEqualTo("기존 계정으로 로그인할까요?");
        assertThat(ask.flow().service()).isEqualTo(LoginJudgment.Service.SITE);
    }


    @Test
    @DisplayName("모델이 제목이나 물음을 빼면 생략으로 남고 잘못된 번호와 형식은 글 없이 원인만 남는다")
    void missingCardCopy() {
        assertThat(LoginJudgmentReader.reading("""
            {"login":true,"stage":"human","title":77,"message":false}
            """, SCREEN).dropped()).containsExactly("title.missing", "message.type");
        assertThat(LoginJudgmentReader.reading("""
            {"login":true,"stage":"human"}
            """, SCREEN).dropped()).isEmpty();
    }


    @Test
    @DisplayName("화면 제목 번호가 글이 아니거나 서비스 글이 목록 밖이면 판단을 버리지 않고 그 칸만 비운다")
    void dropsOnlyWrongLoopFields() {
        LoginJudgment judged = read("{\"login\": true, \"stage\": \"human\", \"title\": 77, \"service\": \"elsewhere\", \"moving\": \"yes\"}")
            .orElseThrow();

        assertThat(judged.title()).isNull();
        assertThat(judged.flow()).isEqualTo(LoginJudgment.Flow.NONE);
    }


    /** 단추 3 을 이어 가기와 스스로 누를 단추로 고르고, 간편 로그인 줄은 따로 받는 답이다. */
    private static LoginJudgment autoWithProviders(String providers) {
        return read("{\"login\": true, \"stage\": \"credentials\", \"providers\": [" + providers
            + "], \"buttons\": [{\"n\": 3, \"use\": \"continue\"}], \"auto\": 3}").orElseThrow();
    }


    @Test
    @DisplayName("간편 로그인 단추로도 고른 번호는, 제공자 도메인이 등록 도메인이 아니라 그 줄을 버려도 스스로 누를 단추로 받지 않는다")
    void autoRefusesProviderWithWrongSite() {
        for (String row : List.of("{\"n\": 3, \"site\": \"accounts.kakao.com\"}", "{\"n\": 3, \"site\": null}", "{\"n\": 3}", "3",
            "{\"n\": \"3\", \"site\": \"kakao.com\"}")) {
            LoginJudgment judged = autoWithProviders(row);

            assertThat(judged.providers()).as(row).isEmpty();
            assertThat(judged.flow().auto()).as(row).isNull();
            assertThat(judged.flow().autoDropped()).as(row).isTrue();
        }
        assertThat(autoWithProviders("{\"n\": 4, \"site\": \"accounts.kakao.com\"}").flow().auto()).as("다른 번호의 줄이면 그대로 받는다").isEqualTo(3);
    }


    @Test
    @DisplayName("간편 로그인 단추가 상한을 넘어 잘린 여섯째 줄의 번호도 스스로 누를 단추로 받지 않는다")
    void autoRefusesSixthProvider() {
        String five = String.join(", ", Collections.nCopies(5, "{\"n\": 4, \"site\": \"google.com\"}"));

        LoginJudgment judged = autoWithProviders(five + ", {\"n\": 3, \"site\": \"kakao.com\"}");

        assertThat(judged.providers()).as("여섯째 줄은 잘린다").extracting(LoginJudgment.Provider::n).doesNotContain(3);
        assertThat(judged.flow().auto()).isNull();
        assertThat(judged.flow().autoDropped()).isTrue();
    }


    @Test
    @DisplayName("스스로 누를 단추는 판단이 고른 단추 가운데 금지 아닌 쓰임일 때만 받고, 금지 쓰임 단추는 카드에 올릴 단추에서 빠진다")
    void autoPressOnlyAllowedButtons() {
        String buttons = "\"buttons\": [{\"n\": 3, \"use\": \"continue\"}, {\"n\": 4, \"use\": \"payment\"}, {\"n\": 7, \"use\": \"consent\"}]";
        LoginJudgment allowed = read("{\"login\": true, \"stage\": \"human\", " + buttons + ", \"auto\": 3}").orElseThrow();
        LoginJudgment forbidden = read("{\"login\": true, \"stage\": \"human\", " + buttons + ", \"auto\": 4}").orElseThrow();
        LoginJudgment outside = read("{\"login\": true, \"stage\": \"human\", " + buttons + ", \"auto\": 5}").orElseThrow();

        assertThat(allowed.flow().auto()).isEqualTo(3);
        assertThat(forbidden.flow().auto()).as("결제 단추는 스스로 누르지 않는다").isNull();
        assertThat(outside.flow().auto()).as("고른 단추에 없는 번호는 누르지 않는다").isNull();
        assertThat(allowed.pressable()).extracting(LoginJudgment.Button::n).as("결제와 동의 단추는 카드에 올리지 않는다").containsExactly(3);
    }


    @Test
    @DisplayName("하나뿐인 인증번호 요청은 buttons 에 없거나 쓰임이 null 이면 스스로 누를 단추로 받는다")
    void autoPressLoneCodeRequest() {
        String answer = "{\"login\": true, \"stage\": \"code\", \"codeRequests\": [3], %s\"auto\": 3}";

        assertThat(read(answer.formatted("")).orElseThrow().flow().auto()).isEqualTo(3);
        assertThat(read(answer.formatted("\"buttons\": [], ")).orElseThrow().flow().auto()).isEqualTo(3);
        assertThat(read(answer.formatted("\"buttons\": [{\"n\": 3, \"use\": null}], ")).orElseThrow().flow().auto()).isEqualTo(3);
        assertThat(read(answer.formatted("\"resend\": 4, \"buttons\": [{\"n\": 4, \"use\": \"resend\"}], ")).orElseThrow().flow().auto()).isEqualTo(3);
    }


    @Test
    @DisplayName("다시 보내기, 여러 요청 방법, 금지하거나 모르는 쓰임, 인증번호 단계가 아닌 화면의 요청 단추는 스스로 누르지 않는다")
    void autoPressRefusesOtherCodeRequests() {
        String code = "{\"login\": true, \"stage\": \"code\", \"codeRequests\": [3], %s\"auto\": 3}";
        List<String> refused = new ArrayList<>();
        for (String use : List.of("resend", "consent", "secret", "payment", "withdraw", "other_method", "cancel", "unknown_use")) {
            refused.add(code.formatted("\"buttons\": [{\"n\": 3, \"use\": \"" + use + "\"}], "));
        }
        for (String number : List.of("3", "3.0", "[3]", "\"3\"")) {
            refused.add(code.formatted("\"resend\": " + number + ", "));
            refused.add(code.formatted("\"buttons\": [{\"n\": " + number + ", \"use\": \"resend\"}], "));
        }
        refused.add(code.formatted("\"buttons\": [{\"n\": 1, \"use\": null}, {\"n\": 4, \"use\": null}, {\"n\": 5, \"use\": null}, "
            + "{\"n\": 7, \"use\": null}, {\"n\": 3, \"use\": \"payment\"}], "));
        refused.add("{\"login\": true, \"stage\": \"code\", \"codeRequests\": [3, 4], \"auto\": 3}");
        refused.add("{\"login\": true, \"stage\": \"credentials\", \"codeRequests\": [3], \"auto\": 3}");

        for (String answer : refused) {
            LoginJudgment judged = read(answer).orElseThrow();
            assertThat(judged.flow().auto()).as(answer).isNull();
            assertThat(judged.flow().autoDropped()).as(answer).isTrue();
        }
    }


    @Test
    @DisplayName("상태는 넘어가는 중이면 MOVING, 끝은 판단의 done 이나 로그인을 마친 단계만 정하고 로그인 화면이 아니라는 답은 끝이 아니다")
    void statusFollowsLoopAnswer() {
        assertThat(LoginJudgment.statusOf(read("{\"login\": false, \"moving\": true, \"done\": true}").orElseThrow(), true))
            .isEqualTo(JudgeStatus.MOVING);
        assertThat(LoginJudgment.statusOf(read("{\"login\": false, \"done\": true}").orElseThrow(), true)).isEqualTo(JudgeStatus.DONE);
        assertThat(LoginJudgment.statusOf(read("{\"login\": false}").orElseThrow(), true))
            .as("로그인 화면이 아니라는 답만으로는 끝이 아니다(#2030)").isEqualTo(JudgeStatus.NOT_LOGIN);
        assertThat(LoginJudgment.statusOf(read("{\"login\": true, \"stage\": \"done\"}").orElseThrow(), true)).isEqualTo(JudgeStatus.DONE);
        assertThat(LoginJudgment.statusOf(read("{\"login\": false, \"done\": true}").orElseThrow(), false))
            .as("아무것도 하지 않았는데 이미 로그인된 화면은 비서가 잘못 알린 화면이다").isEqualTo(JudgeStatus.NOT_LOGIN);
    }


    @Test
    @DisplayName("판단 열쇠는 같은 화면이라도 물음 종류가 다르면 다르고, 처음 물음은 물음 없는 열쇠와 같다")
    void judgeKeySplitsByQuestion() {
        assertThat(JudgeKeys.of(SCREEN, 1, JudgeQuestion.AFTER_SUBMIT)).isNotEqualTo(JudgeKeys.of(SCREEN, 1, JudgeQuestion.PROVIDER_RETURN));
        assertThat(JudgeKeys.of(SCREEN, 0, JudgeQuestion.FIRST)).isEqualTo(JudgeKeys.of(SCREEN, 0));
    }


    @Test
    @DisplayName("JSON 앞뒤에 글이 붙어도 그 객체만 읽고, 로그인 화면이 아니면 다른 칸을 보지 않는다")
    void readsNotLoginWithSurroundingText() {
        LoginJudgment judged = read("답:\n```json\n{\"login\": false, \"stage\": \"아무거나\", \"passwordField\": 99}\n```").orElseThrow();

        assertThat(judged.login()).isFalse();
        assertThat(judged.stage()).isNull();
        assertThat(judged.password()).isNull();
    }


    @Test
    @DisplayName("요약에 없는 번호, 종류가 맞지 않는 요소, 모르는 단계, 모양이 틀린 답은 판단 실패다")
    void rejectsWrongNumbersKindsAndShapes() {
        assertThat(read("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 42}")).as("요약에 없는 번호").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}")).as("비밀번호가 아닌 칸").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"credentials\", \"username\": 2}")).as("비밀번호 칸을 아이디로").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"credentials\", \"submit\": 1}")).as("입력 칸을 단추로").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"code\", \"code\": 2}")).as("비밀번호 칸을 인증번호로").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"wrong\", \"error\": 12}")).as("요약에 없는 글 번호").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"approve\"}")).as("모르는 단계").isEmpty();
        assertThat(read("{\"login\": \"yes\", \"stage\": \"done\"}")).as("login 이 참거짓이 아님").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"done\", \"buttons\": 3}")).as("목록 자리에 숫자").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"done\", \"expired\": \"no\"}")).as("참거짓 자리에 글").isEmpty();
        assertThat(read("로그인 화면입니다")).as("JSON 없음").isEmpty();
        assertThat(read("{\"login\": true, \"stage\": \"done\"}" + " ".repeat(LoginJudgmentReader.MAX_ANSWER))).as("너무 긴 답").isEmpty();
    }


    /** 계정 이름이 단추이고 "비밀번호 표시" 가 체크 상자인 제공자의 비밀번호 화면이다. Google 비밀번호 화면의 모양이다. */
    private static final LoginScreenDigest PROVIDER_PASSWORD = new LoginScreenDigest(
        List.of(new LoginScreenDigest.Text(0, "비밀번호 입력")),
        List.of(
            new LoginScreenDigest.Element(0, "div", "", "link", "user@example.com 선택함. 계정 전환"),
            new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호 입력"),
            new LoginScreenDigest.Element(2, "input", "checkbox", "", "비밀번호 표시"),
            new LoginScreenDigest.Element(3, "button", "button", "", "다른 방법 시도"),
            new LoginScreenDigest.Element(4, "button", "button", "", "다음")));


    @Test
    @DisplayName("비밀번호 표시 체크 상자가 비밀 값 단추로 섞여 와도 그 줄만 빼고 비밀번호 칸과 다음 단추의 판단은 살린다")
    void keepsPasswordWhenCheckboxIsListedAsButton() {
        LoginJudgment judged = LoginJudgmentReader.read("""
            {"login": true, "stage": "credentials", "username": null, "passwordField": 1, "submit": 4, "service": "provider",
             "buttons": [{"n": 3, "use": "other_method"}, {"n": 2, "use": "secret"}], "message": "비밀번호를 입력해 주세요"}
            """, PROVIDER_PASSWORD).orElseThrow();

        assertThat(judged.stage()).isEqualTo(JudgeStage.CREDENTIALS);
        assertThat(List.of(judged.password(), judged.submit())).containsExactly(1, 4);
        assertThat(judged.buttons()).containsExactly(new LoginJudgment.Button(3, ButtonUse.OTHER_METHOD));
    }


    @Test
    @DisplayName("누를 후보 목록과 안내 글은 맞지 않는 번호만 빼고, 빠진 단추는 스스로 누를 단추로도 받지 않는다")
    void dropsOnlyUnfitCandidates() {
        LoginJudgment judged = LoginJudgmentReader.read("""
            {"login": true, "stage": "account", "accounts": [0, 2, 77], "codeRequests": [1, 3], "guide": [0, 9], "resend": 2,
             "providers": [{"n": 2, "site": "google.com"}, {"n": 3, "site": "kakao.com"}],
             "buttons": [{"n": 2, "use": "continue"}, "글", 4], "auto": 2}
            """, PROVIDER_PASSWORD).orElseThrow();

        assertThat(judged.accounts()).containsExactly(0);
        assertThat(judged.codeRequests()).containsExactly(3);
        assertThat(judged.guide()).containsExactly(0);
        assertThat(judged.resend()).isNull();
        assertThat(judged.providers()).containsExactly(new LoginJudgment.Provider(3, "kakao.com"));
        assertThat(judged.buttons()).containsExactly(new LoginJudgment.Button(4, null));
        assertThat(judged.flow().auto()).isNull();
    }


    @Test
    @DisplayName("인증번호 단계이거나 아이디와 비밀번호 칸이 모두 없으면 잘못된 제출 번호에 판단 전체를 버린다")
    void rejectsInvalidSubmitWithoutCredentialFields() {
        assertThat(read("""
            {"login":true,"stage":"code","code":6,"submit":42}
            """)).isEmpty();
        assertThat(read("""
            {"login":true,"stage":"credentials","username":null,"passwordField":null,"submit":42}
            """)).isEmpty();
    }


    @Test
    @DisplayName("로그인 입력칸이 맞으면 요약에 없는 제출 단추나 입력칸을 가리킨 제출 번호만 빼고 판단을 받는다")
    void dropsInvalidSubmitForValidCredentials() {
        for (int n : List.of(42, 1)) {
            LoginJudgmentReader.Reading answer = LoginJudgmentReader.reading("""
                {"login":true,"stage":"credentials","username":1,"passwordField":2,"submit":%d}
                """.formatted(n), SCREEN);

            assertThat(answer.dropped()).containsExactly("submit");
            assertThat(answer.judgment().username()).isEqualTo(1);
            assertThat(answer.judgment().password()).isEqualTo(2);
            assertThat(answer.judgment().submit()).isNull();
        }
    }


    @Test
    @DisplayName("비밀번호나 아이디로 고른 칸이 틀리면 단추가 맞아도 판단 전체를 버리고, 어느 칸인지 이름만 알린다")
    void rejectsWholeJudgmentWhenFillFieldIsWrong() {
        String wrongPassword = "{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 2, \"submit\": 4, \"buttons\": [3]}";
        String wrongUsername = "{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"passwordField\": 1, \"submit\": 4}";

        assertThat(LoginJudgmentReader.reading(wrongPassword, PROVIDER_PASSWORD)).isEqualTo(new LoginJudgmentReader.Reading(null, "passwordField", List.of()));
        assertThat(LoginJudgmentReader.reading(wrongUsername, PROVIDER_PASSWORD)).isEqualTo(new LoginJudgmentReader.Reading(null, "username", List.of()));
        assertThat(LoginJudgmentReader.reading("로그인 화면입니다", PROVIDER_PASSWORD).rejected()).isEqualTo("json");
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
        assertThat(readKeep("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3, \"keep\": 4}").keep())
            .isEqualTo(4);
        assertThat(readKeep("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3, \"keep\": 5}").keep())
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
            LoginJudgment judged = readKeep("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3, \"keep\": "
                + keep + "}");
            assertThat(judged.keep()).as("keep=%s", keep).isNull();
            assertThat(List.of(judged.username(), judged.password(), judged.submit())).containsExactly(1, 2, 3);
        }
        assertThat(readKeep("{\"login\": true, \"stage\": \"keep_ask\", \"keep\": 4}").keep()).isNull();
        assertThat(readKeep("{\"login\": true, \"stage\": \"done\", \"keep\": 4}").keep()).isNull();
        assertThat(readKeep("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3}").keep()).isNull();
    }


    private static LoginJudgment readKeep(String answer) {
        return LoginJudgmentReader.read(answer, KEEP_SCREEN).orElseThrow();
    }


    private static Optional<LoginJudgment> read(String answer) {
        return LoginJudgmentReader.read(answer, SCREEN);
    }


    @Test
    @DisplayName("제공자 화면의 유지 질문과 끝 단계는 원래 사이트의 끝이 아니라 사람이 할 일이고, 원래 사이트 화면이면 끝이다")
    void providerEndIsNotSiteEnd() {
        LoginScreenDigest digest = new LoginScreenDigest(List.of(), List.of(new LoginScreenDigest.Element(1, "button", "", "", "유지")));
        for (String stage : List.of("keep_ask", "done")) {
            LoginJudgment provider = LoginJudgmentReader.read("{\"login\":true,\"stage\":\"" + stage + "\",\"service\":\"provider\",\"keep\":null}", digest)
                .orElseThrow();
            LoginJudgment site = LoginJudgmentReader.read("{\"login\":true,\"stage\":\"" + stage + "\",\"service\":\"site\"}", digest).orElseThrow();

            assertThat(LoginJudgment.statusOf(provider, true)).as(stage).isEqualTo(JudgeStatus.HUMAN);
            assertThat(LoginJudgment.statusOf(site, true)).as(stage).isEqualTo(JudgeStatus.DONE);
        }
    }


    @Test
    @DisplayName("스스로 누를 단추는 쓰임이 이어 가기일 때만 받고, 다시 보내기나 취소 같은 다른 쓰임이면 비운다")
    void autoNeedsContinueUse() {
        LoginScreenDigest digest = new LoginScreenDigest(List.of(), List.of(new LoginScreenDigest.Element(1, "button", "", "", "단추")));
        for (String use : List.of("continue", "resend", "other_method", "code_login", "cancel", "consent")) {
            LoginJudgment judgment = LoginJudgmentReader
                .read("{\"login\":true,\"stage\":\"human\",\"buttons\":[{\"n\":1,\"use\":\"" + use + "\"}],\"auto\":1}", digest).orElseThrow();

            assertThat(judgment.flow().auto()).as(use).isEqualTo(use.equals("continue") ? 1 : null);
        }
    }


    @Test
    @DisplayName("단추 줄이나 인증번호 요청에 정수가 아닌 번호가 섞이면 쓰임이 이어 가기여도 스스로 누르지 않는다")
    void autoRefusesUnreadableNumbers() {
        String continued = "{\"n\": 3, \"use\": \"continue\"}";
        List<String> answers = new ArrayList<>();
        for (String row : List.of("[3, \"resend\"]", "\"3:resend\"", "\"3\"", "3.0", "{\"n\": \"3\", \"use\": \"resend\"}", "{\"use\": \"resend\"}", "null")) {
            answers.add("{\"login\": true, \"stage\": \"human\", \"buttons\": [" + continued + ", " + row + "], \"auto\": 3}");
            answers.add("{\"login\": true, \"stage\": \"code\", \"codeRequests\": [3], \"buttons\": [" + row + "], \"auto\": 3}");
        }
        for (String number : List.of("\"3\"", "3.0", "[3]", "{\"n\": 3}")) {
            answers.add("{\"login\": true, \"stage\": \"human\", \"codeRequests\": [" + number + "], \"buttons\": [" + continued + "], \"auto\": 3}");
            answers.add("{\"login\": true, \"stage\": \"code\", \"codeRequests\": [3, " + number + "], \"buttons\": [" + continued + "], \"auto\": 3}");
        }

        for (String answer : answers) {
            LoginJudgment judged = read(answer).orElseThrow();
            assertThat(judged.flow().auto()).as(answer).isNull();
            assertThat(judged.flow().autoDropped()).as(answer).isTrue();
        }
    }


    @Test
    @DisplayName("이어 가기로 적은 단추가 다시 보내기이기도 하면 스스로 누르지 않고, 다시 보내기가 다른 번호면 누른다")
    void autoRefusesContinueThatIsResend() {
        String answer = "{\"login\": true, \"stage\": \"code\", \"codeRequests\": [3], %s\"auto\": 3}";
        String continued = "\"buttons\": [{\"n\": 3, \"use\": \"continue\"}], ";
        String twice = "\"buttons\": [{\"n\": 3, \"use\": \"continue\"}, {\"n\": 3, \"use\": \"resend\"}], ";
        String others = "\"resend\": 4, \"buttons\": [{\"n\": 3, \"use\": \"continue\"}, {\"n\": 4, \"use\": \"resend\"}, 5], ";

        for (String resend : List.of("3", "3.0", "\"3\"", "[3]")) {
            assertThat(read(answer.formatted("\"resend\": " + resend + ", " + continued)).orElseThrow().flow().auto()).as(resend).isNull();
        }
        assertThat(read(answer.formatted(twice)).orElseThrow().flow().auto()).isNull();
        assertThat(read(answer.formatted(continued)).orElseThrow().flow().auto()).isEqualTo(3);
        assertThat(read(answer.formatted("\"resend\": null, " + continued)).orElseThrow().flow().auto()).isEqualTo(3);
        assertThat(read(answer.formatted(others)).orElseThrow().flow().auto()).isEqualTo(3);
    }


    @Test
    @DisplayName("같은 단추를 이어 가기와 탈퇴, 결제처럼 다른 쓰임으로 함께 답하면 적은 순서와 상관없이 스스로 누르지 않고, 다른 단추의 쓰임이면 누른다")
    void autoRefusesContinueWithConflictingUse() {
        String continued = "{\"n\": 3, \"use\": \"continue\"}";
        String human = "{\"login\": true, \"stage\": \"human\", \"buttons\": [%s, %s], \"auto\": 3}";
        for (String use : List.of("\"withdraw\"", "\"payment\"", "\"consent\"", "\"secret\"", "\"cancel\"", "\"other_method\"", "\"unknown_use\"", "7")) {
            String row = "{\"n\": 3, \"use\": " + use + "}";
            for (String answer : List.of(human.formatted(continued, row), human.formatted(row, continued))) {
                LoginJudgment judged = read(answer).orElseThrow();
                assertThat(judged.flow().auto()).as(answer).isNull();
                assertThat(judged.flow().autoDropped()).as(answer).isTrue();
            }
            String other = human.formatted(continued, "{\"n\": 4, \"use\": " + use + "}");
            assertThat(read(other).orElseThrow().flow().auto()).as(other).isEqualTo(3);
        }
        for (String same : List.of(continued, "3", "{\"n\": 3, \"use\": null}")) {
            assertThat(read(human.formatted(continued, same)).orElseThrow().flow().auto()).as(same).isEqualTo(3);
        }
    }


    @Test
    @DisplayName("로그인 방법은 판단이 적은 쉬운 차례로 읽고, 화면에 있는데 빠뜨린 방법은 뒤에 채운다")
    void readsWaysInOrder() {
        JudgedWays ways = read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, "
            + "\"providers\": [{\"n\": 4, \"site\": \"kakao.com\"}], \"ways\": [{\"kind\": \"code\", \"n\": null, \"text\": 3}, "
            + "{\"kind\": \"qr\", \"n\": 5, \"text\": 4}], \"whyEasy\": \"숫자만 넣으면 돼요\", \"appCode\": {\"texts\": [7], \"refresh\": 3}}")
                .orElseThrow().ways();

        assertThat(ways.options()).extracting(JudgedWays.Option::kind).containsExactly(WayKind.CODE, WayKind.QR, WayKind.ID, WayKind.PROVIDER);
        assertThat(ways.option(WayKind.QR).orElseThrow().press()).isEqualTo(5);
        assertThat(ways.why()).isEqualTo("숫자만 넣으면 돼요");
        assertThat(ways.code()).containsExactly(7);
        assertThat(ways.refresh()).isEqualTo(3);
        assertThat(ways.asks()).isTrue();
        assertThat(ways.shows(WayKind.CODE)).isTrue();
        assertThat(ways.shows(WayKind.QR)).as("탭을 눌러야 나오는 QR").isFalse();
    }


    @Test
    @DisplayName("로그인 칸 없이 스스로 누를 이어 가기 단추만 고른 답은 로그인 입구이고, 로그인 칸이나 간편 로그인 단추가 있거나 사이트가 막았으면 입구가 아니다")
    void readsEntrance() {
        String press = "\"buttons\": [{\"n\": 3, \"use\": \"continue\"}], \"auto\": 3";

        assertThat(read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"credentials\", " + press + "}").orElseThrow().entrance()).isTrue();
        for (String other : List.of("\"stage\": \"credentials\", \"username\": 1", "\"stage\": \"credentials\", \"blocked\": true",
            "\"stage\": \"credentials\", \"providers\": [{\"n\": 4, \"site\": \"kakao.com\"}]", "\"stage\": \"human\"")) {
            assertThat(read("{\"login\": true, \"paymentScreen\": false, " + other + ", " + press + "}").orElseThrow().entrance()).as(other).isFalse();
        }
        assertThat(read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"credentials\"}").orElseThrow().entrance()).as("누를 단추를 고르지 않았다").isFalse();
    }


    @Test
    @DisplayName("방법도 코드도 QR 도 고르지 않은 답은 간편 로그인 단추가 있어도 방법을 묻지 않는다")
    void noWaysKeepsOldCard() {
        String providers = "\"providers\": [{\"n\": 4, \"site\": \"kakao.com\"}, {\"n\": 7, \"site\": \"google.com\"}]";

        assertThat(read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"credentials\", " + providers + "}").orElseThrow().ways()).isEqualTo(JudgedWays.NONE);
        assertThat(read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"credentials\", " + providers
            + ", \"ways\": [{\"kind\": \"provider\", \"n\": 4}, {\"kind\": \"provider\", \"n\": 7}]}").orElseThrow().ways().asks())
                .as("간편 로그인만 여럿이면 지금의 선택지 카드가 맡는다").isFalse();
    }


    @Test
    @DisplayName("모르는 종류, 화면에 없는 번호, 그림이 아닌 QR 은 그 칸만 버리고 나머지 판단은 남긴다")
    void dropsWrongWays() {
        LoginJudgment judged = read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"ways\": ["
            + "{\"kind\": \"sms\"}, {\"kind\": \"code\", \"n\": 99}, {\"kind\": \"provider\", \"n\": 4}, {\"kind\": \"id\", \"n\": null}], "
            + "\"appCode\": {\"texts\": [55], \"refresh\": 1}, \"qr\": 3}").orElseThrow();

        assertThat(judged.username()).isEqualTo(1);
        assertThat(judged.ways().options()).extracting(JudgedWays.Option::kind).containsExactly(WayKind.ID);
        assertThat(judged.ways().shows(WayKind.CODE)).isFalse();
        assertThat(judged.ways().shows(WayKind.QR)).isFalse();
        assertThat(judged.ways().refresh()).isNull();
    }


    @Test
    @DisplayName("판단이 안내 한 줄에 코드를 옮겨 쓰면 그 줄을 비운다. 코드는 카드의 코드 자리에만 보인다")
    void removesCodeFromLines() {
        LoginJudgment judged = read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"approval\", \"message\": \"앱에 글7 을 넣어 주세요\", \"method\": \"앱에 코드 넣기\", "
            + "\"appCode\": {\"texts\": [7]}}").orElseThrow();

        assertThat(judged.message()).isNull();
        assertThat(judged.method()).isEqualTo("앱에 코드 넣기");
    }


    @Test
    @DisplayName("로그인 화면도 아니고 로그인됐다고도 하지 않은 답만 로그인 화면을 열지 못한 것으로 본다")
    void readsUnopened() {
        assertThat(read("{\"login\": false, \"done\": false}").orElseThrow().unopened()).isTrue();
        assertThat(read("{\"login\": false, \"done\": true}").orElseThrow().unopened()).isFalse();
        assertThat(read("{\"login\": false, \"moving\": true}").orElseThrow().unopened()).isFalse();
        assertThat(read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"credentials\"}").orElseThrow().unopened()).isFalse();
    }


    @Test
    @DisplayName("앱에서 마친 뒤 누를 단추는 누를 수 있는 요소만 받고, 다시 보내기나 결제로도 적은 단추는 버린다. 끝났다는 답이 참이 아니면 끝나지 않은 것으로 본다")
    void readsConfirm() {
        String confirm = "{\"login\": true, \"paymentScreen\": false, \"stage\": \"approval\", \"confirm\": {\"n\": %s, \"ready\": %s}%s}";
        LoginScreenDigest digest = new LoginScreenDigest(List.of(new LoginScreenDigest.Text(1, "482 913")),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(3, "button", "", "", "확인")));

        assertThat(LoginJudgmentReader.read(confirm.formatted(3, true, ""), digest).orElseThrow().ways().confirm())
            .isEqualTo(new JudgedWays.Confirm(3, true));
        assertThat(LoginJudgmentReader.read(confirm.formatted(3, "\"yes\"", ""), digest).orElseThrow().ways().confirm())
            .isEqualTo(new JudgedWays.Confirm(3, false));
        for (String wrong : List.of(confirm.formatted(1, true, ""), confirm.formatted(9, true, ""), confirm.formatted(3, true, ", \"resend\": 3"),
            confirm.formatted(3, true, ", \"buttons\": [{\"n\": 3, \"use\": \"payment\"}]"))) {
            assertThat(LoginJudgmentReader.read(wrong, digest).orElseThrow().ways().confirm()).as(wrong).isNull();
        }
    }


    @Test
    @DisplayName("결제 승인 화면이라고 했거나 그 칸에 참거짓으로 답하지 않았으면, 단추의 쓰임이 비어 있어도 방법, 코드, QR, 확인 단추를 모두 버린다")
    void dropsWaysOnPaymentScreen() {
        String answer = "{\"login\": true, %s\"stage\": \"approval\", \"username\": 1, \"passwordField\": 2, \"buttons\": [], "
            + "\"ways\": [{\"kind\": \"code\", \"n\": null}, {\"kind\": \"id\", \"n\": null}], "
            + "\"appCode\": {\"texts\": [7], \"refresh\": 3}, \"confirm\": {\"n\": 3, \"ready\": true}}";

        assertThat(read(answer.formatted("\"paymentScreen\": false, ")).orElseThrow().ways().shows(WayKind.CODE)).isTrue();
        for (String payment : List.of("", "\"paymentScreen\": true, ", "\"paymentScreen\": null, ", "\"paymentScreen\": \"false\", ")) {
            assertThat(read(answer.formatted(payment)).orElseThrow().ways()).as(payment).isEqualTo(JudgedWays.NONE);
        }
    }


    @Test
    @DisplayName("앱에 넣을 코드와 2차 비밀번호 칸이 한 창에 있으면, 그 칸은 비밀번호로 받지 않고 코드는 남긴다")
    void keepsCodeBesideSecondPassword() {
        LoginJudgment judged = read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"approval\", \"passwordField\": 2, "
            + "\"secondPasswordScreen\": true, \"appCode\": {\"texts\": [7], \"refresh\": null}}").orElseThrow();

        assertThat(judged.stage()).isEqualTo(JudgeStage.HUMAN);
        assertThat(judged.password()).isNull();
        assertThat(judged.ways().shows(WayKind.CODE)).isTrue();
    }


    @Test
    @DisplayName("2차 비밀번호를 묻는 화면이면 판단이 아이디 방법이나 아이디 칸을 골랐어도 아이디로 하는 방법은 권하지 않는다. 따로 눌러 여는 아이디 탭은 남긴다")
    void dropsIdWayBesideSecondPassword() {
        String answer = "{\"login\": true, \"paymentScreen\": false, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, "
            + "\"secondPasswordScreen\": %s, \"ways\": [{\"kind\": \"code\", \"n\": null}, {\"kind\": \"id\", \"n\": null}], "
            + "\"appCode\": {\"texts\": [7], \"refresh\": null}}";

        assertThat(read(answer.formatted(true)).orElseThrow().ways().options()).extracting(JudgedWays.Option::kind).containsExactly(WayKind.CODE);
        assertThat(read(answer.formatted(false)).orElseThrow().ways().options()).extracting(JudgedWays.Option::kind)
            .containsExactly(WayKind.CODE, WayKind.ID);
        assertThat(read(answer.formatted(true).replace("\"id\", \"n\": null", "\"id\", \"n\": 3")).orElseThrow().ways().options())
            .as("따로 누르는 아이디 탭은 남긴다").extracting(JudgedWays.Option::kind).containsExactly(WayKind.CODE, WayKind.ID);
    }


    @Test
    @DisplayName("인증번호 칸이 읽기 전용이면 고르지 않는다. 번호를 보내 달라는 단추가 있으면 인증번호 단계 그대로이고, 없으면 앱에서 이어 가는 단계다")
    void dropsReadOnlyCodeField() {
        LoginScreenDigest digest = new LoginScreenDigest(List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "tel", "", "인증번호", "", "", "", -1, "", false, 0, null, true),
                new LoginScreenDigest.Element(2, "input", "tel", "", "인증번호"), new LoginScreenDigest.Element(3, "button", "", "", "인증번호 받기")));

        LoginJudgment locked = LoginJudgmentReader.read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"code\", \"code\": 1}", digest).orElseThrow();
        LoginJudgment requestable = LoginJudgmentReader
            .read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"code\", \"code\": 1, \"codeRequests\": [3]}", digest).orElseThrow();
        LoginJudgment open = LoginJudgmentReader.read("{\"login\": true, \"paymentScreen\": false, \"stage\": \"code\", \"code\": 2}", digest).orElseThrow();

        assertThat(locked.code()).isNull();
        assertThat(locked.stage()).isEqualTo(JudgeStage.APPROVAL);
        assertThat(requestable.code()).isNull();
        assertThat(requestable.stage()).isEqualTo(JudgeStage.CODE);
        assertThat(open.code()).isEqualTo(2);
        assertThat(open.stage()).isEqualTo(JudgeStage.CODE);
    }


    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("pressCases")
    @DisplayName("비서가 눌러도 되는 것은 코드와 QR 을 여는 탭, 안내 창 닫기, 코드 화면의 확인과 새 코드 받기뿐이다. 간편 로그인, 제출, 동의, 계정 고르기, 결제 화면, 다른 사이트 링크가 섞이면 누르지 못한다")
    void readsPresses(String name, String answer, List<Integer> expected) {
        LoginScreenDigest digest = new LoginScreenDigest("https://login.example.com/", "로그인", 1, List.of(new LoginScreenDigest.Text(1, "안내")),
            List.of(new LoginScreenDigest.Element(1, "button", "submit", "", "일회용 번호"), new LoginScreenDigest.Element(2, "button", "", "", "QR"),
                new LoginScreenDigest.Element(3, "button", "", "", "닫기"), new LoginScreenDigest.Element(4, "button", "", "", "카카오로 로그인"),
                new LoginScreenDigest.Element(5, "a", "", "", "앱 로그인", "", "", "", -1, "app.example.org", false),
                new LoginScreenDigest.Element(6, "a", "", "", "앱 로그인", "", "", "", -1, "www.example.com", false)),
            List.of());

        assertThat(LoginJudgmentReader.read("{\"login\": true, \"stage\": \"credentials\", " + answer + "}", digest).orElseThrow().presses())
            .containsExactlyElementsOf(expected);
    }


    private static Stream<Arguments> pressCases() {
        String site = "\"paymentScreen\": false, ";
        String code = "\"ways\": [{\"kind\": \"code\", \"n\": 1}, {\"kind\": \"id\", \"n\": null}]";
        return Stream.of(
            Arguments.of("코드 탭, QR 탭, 닫기", site + "\"ways\": [{\"kind\": \"code\", \"n\": 1}, {\"kind\": \"qr\", \"n\": 2}], \"dismiss\": [3]", List.of(1, 2, 3)),
            Arguments.of("방법이 하나뿐인 화면의 닫기", site + "\"dismiss\": [3]", List.of(3)),
            Arguments.of("코드가 보이는 화면의 확인과 새 코드 받기", site + "\"codeButtons\": [2, 3]", List.of(2, 3)),
            Arguments.of("간편 로그인과 제출을 코드 화면의 단추로도 적은 답", site + "\"submit\": 1, \"providers\": [{\"n\": 4, \"site\": \"kakao.com\"}], \"codeButtons\": [1, 4]", List.of()),
            Arguments.of("아이디 탭과 간편 로그인은 받지 않는다", site + "\"providers\": [{\"n\": 4, \"site\": \"kakao.com\"}], \"ways\": [{\"kind\": \"id\", \"n\": 1}, "
                + "{\"kind\": \"provider\", \"n\": 4}]", List.of()),
            Arguments.of("간편 로그인 단추를 코드 탭으로도 적은 답", site + "\"providers\": [{\"n\": 1, \"site\": \"kakao.com\"}], " + code, List.of()),
            Arguments.of("제출 단추를 코드 탭으로도 적은 답", site + "\"submit\": 1, " + code, List.of()),
            Arguments.of("동의 단추를 닫기로 적은 답", site + "\"buttons\": [{\"n\": 3, \"use\": \"consent\"}], \"dismiss\": [3]", List.of()),
            Arguments.of("동의를 묻는 화면", site + "\"consent\": {\"items\": [1], \"allow\": 2}, \"dismiss\": [3]", List.of()),
            Arguments.of("계정을 고르는 화면", site + "\"accounts\": [2], \"dismiss\": [3]", List.of()),
            Arguments.of("제공자의 화면", site + "\"service\": \"provider\", " + code, List.of()),
            Arguments.of("로그인을 막은 화면", site + "\"blocked\": true, " + code, List.of()),
            Arguments.of("결제 화면", "\"paymentScreen\": true, \"dismiss\": [3], " + code, List.of()),
            Arguments.of("결제 화면인지 답하지 않음", "\"dismiss\": [3], " + code, List.of()),
            Arguments.of("다른 사이트로 가는 링크", site + "\"ways\": [{\"kind\": \"code\", \"n\": 5}, {\"kind\": \"id\", \"n\": null}]", List.of()),
            Arguments.of("같은 사이트로 가는 링크", site + "\"ways\": [{\"kind\": \"code\", \"n\": 6}, {\"kind\": \"id\", \"n\": null}]", List.of(6)),
            Arguments.of("화면에 없는 번호", site + "\"dismiss\": [99, \"3\"]", List.of()));
    }
}
