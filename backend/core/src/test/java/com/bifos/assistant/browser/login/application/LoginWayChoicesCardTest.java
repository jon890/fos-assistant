package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginWays;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 판단이 고른 로그인 방법으로 만드는 카드를 본다(docs/features/browser/in-chat-login/flow.md 의 "로그인 방법 고르기"). */
@DisplayName("로그인 방법 고르기 카드")
class LoginWayChoicesCardTest {

    private static final String WAYS = "\"ways\": [{\"kind\": \"code\", \"n\": null, \"text\": 0}, {\"kind\": \"qr\", \"n\": 4, \"text\": 3}, "
        + "{\"kind\": \"id\", \"n\": null, \"text\": 4}], \"whyEasy\": \"비밀번호 없이 숫자만 넣으면 돼요\"";
    private static final String THREE = "{\"login\": true, \"paymentScreen\": false, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3, "
        + "\"guide\": [2], \"remainingSeconds\": 180, \"appCode\": {\"texts\": [1], \"refresh\": 5}, " + WAYS + "}";

    private final TestClock clock = new TestClock();
    private final LoginScreens elements = JudgeDoubles.screens();
    private final LoginCards cards = mock(LoginCards.class);
    private final LoginEntry entry = new LoginEntry(browser(7L), clock.instant());
    private int calls;


    @BeforeEach
    void stopClock() {
        clock.set(Instant.parse("2026-12-26T00:00:00Z"));
    }


    /** 코드, QR 탭, 아이디 칸이 있는 로그인 화면이다. */
    private static LoginScreenDigest screen(String code) {
        return new LoginScreenDigest("https://login.example.com/login", "로그인", 5,
            List.of(new LoginScreenDigest.Text(0, "앱으로 로그인"), new LoginScreenDigest.Text(1, code),
                new LoginScreenDigest.Text(2, "앱의 전체 메뉴에서 PC 로그인을 누르세요"), new LoginScreenDigest.Text(3, "QR 로그인"),
                new LoginScreenDigest.Text(4, "아이디 로그인")),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"),
                new LoginScreenDigest.Element(3, "button", "", "", "로그인"), new LoginScreenDigest.Element(4, "a", "", "tab", "QR 로그인"),
                new LoginScreenDigest.Element(5, "button", "", "", "새 코드 받기"), new LoginScreenDigest.Element(6, "img", "", "", "QR")),
            List.of());
    }


    private LoginCardState card(String answer, LoginScreenDigest screen) {
        when(cards.offer(any(), anyString(), any(), anyString(), anyList(), anyBoolean())).thenAnswer(call -> call.getArgument(2));
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen));
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        when(driver.progress(any(), any(), any(), anyDouble(), any())).thenReturn(LoginForm.Progress.FRESH);
        entry.judgeOrigin = 11L;
        entry.site = "example.com";
        entry.tab = new LoginTab("T1", "login.example.com", null);
        LoginJudging judging = new LoginJudging(elements, JudgeDoubles.judge(run -> {
            calls++;
            return Optional.of(answer);
        }), cards, JudgeDoubles.NOW, JudgeDoubles.accountPicks(), driver, clock);
        return judging.card(entry, "T1", new LoginCardState("example.com", "example.com", LoginStep.CREDENTIALS, List.of(), null, "T1"), true);
    }


    @Test
    @DisplayName("코드, QR, 아이디 세 방법이 있는 화면은 칸보다 방법을 먼저 묻고, 쉬운 차례와 권하는 까닭, 화면의 이름을 보인다")
    void asksWayFirst() {
        LoginCardState shown = card(THREE, screen("482 913"));

        assertThat(shown.step()).isEqualTo(LoginStep.METHOD);
        assertThat(shown.fields()).isEmpty();
        assertThat(shown.approval()).as("고르기 전에는 코드를 보이지 않는다").isNull();
        assertThat(shown.ways().options()).extracting(LoginWays.Option::kind).containsExactly(WayKind.CODE, WayKind.QR, WayKind.ID);
        assertThat(shown.ways().options()).extracting(LoginWays.Option::name).containsExactly("앱으로 로그인", "QR 로그인", "아이디 로그인");
        assertThat(shown.ways().why()).isEqualTo("비밀번호 없이 숫자만 넣으면 돼요");
    }


    @Test
    @DisplayName("코드를 고르면 코드와 넣는 자리, 남은 시간, 새 코드 단추, 다른 방법을 보인다")
    void showsCode() {
        entry.ways.choose(WayKind.CODE);

        LoginCardState shown = card(THREE, screen("482 913"));

        assertThat(shown.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(shown.approval().code()).isEqualTo("482 913");
        assertThat(shown.approval().guide()).containsExactly("앱의 전체 메뉴에서 PC 로그인을 누르세요");
        assertThat(shown.approval().remaining()).isEqualTo(180);
        assertThat(shown.approval().refresh()).isEqualTo(LoginWayChoices.REFRESH);
        assertThat(shown.ways().back()).isEqualTo(LoginWayChoices.BACK);
        assertThat(shown.approval().toString()).as("기록에 코드가 나가지 않는다").doesNotContain("482");
    }


    @Test
    @DisplayName("화면의 코드가 바뀌면 카드도 새 코드를 보이고, 옛 코드의 남은 시간은 보이지 않는다")
    void followsChangedCode() {
        entry.ways.choose(WayKind.CODE);
        card(THREE, screen("482 913"));
        clock.advance(Duration.ofSeconds(5));

        LoginCardState changed = card(THREE, screen("771 204"));

        assertThat(changed.approval().code()).isEqualTo("771 204");
    }


    @Test
    @DisplayName("아이디를 고르면 지금의 아이디와 비밀번호 칸 카드이고, 다른 방법으로 돌아갈 수 있다")
    void showsFields() {
        entry.ways.choose(WayKind.ID);

        LoginCardState shown = card(THREE, screen("482 913"));

        assertThat(shown.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(shown.fields()).containsExactly("username", "password");
        assertThat(shown.ways().back()).isEqualTo(LoginWayChoices.BACK);
    }


    @Test
    @DisplayName("전에 코드로 로그인한 사이트는 묻지 않고 바로 코드를 보이고, 다른 방법을 누른 뒤에는 목록에서 코드를 맨 앞에 둔다")
    void remembersWay() {
        when(cards.rememberedWay(any(), any())).thenReturn(Optional.of(LoginMethod.way(WayKind.CODE)));
        assertThat(card(THREE, screen("482 913")).approval().code()).isEqualTo("482 913");

        entry.ways.back();

        assertThat(card(THREE, screen("482 913")).step()).isEqualTo(LoginStep.METHOD);
    }


    @Test
    @DisplayName("방법이 앱에 넣는 코드 하나뿐이면 묻지 않고 바로 코드를 보이고 다른 방법 단추는 없다")
    void singleCodeSkipsQuestion() {
        LoginCardState shown = card("{\"login\": true, \"paymentScreen\": false, \"stage\": \"approval\", \"appCode\": {\"texts\": [1], \"refresh\": null}}", screen("482 913"));

        assertThat(shown.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(shown.approval().code()).isEqualTo("482 913");
        assertThat(shown.ways()).isNull();
    }


    private static final String CONFIRM = "{\"login\": true, \"paymentScreen\": false, \"stage\": \"approval\", \"appCode\": {\"texts\": [1], \"refresh\": null}, "
        + "\"confirm\": {\"n\": 3, \"ready\": %s}}";


    /** 사이트가 앱 결제 창의 읽기 전용 칸에 코드를 띄운 화면이다. 코드는 그 칸(1)에 든 글(1)이다. */
    private static LoginScreenDigest lockedCode() {
        return new LoginScreenDigest("https://login.example.com/login", "로그인", 5,
            List.of(new LoginScreenDigest.Text(0, "7자리 인증코드", -1, 0, true), new LoginScreenDigest.Text(1, "1364319", 1, 0, true),
                new LoginScreenDigest.Text(2, "남은 시간 4분 52초", -1, 0, true), new LoginScreenDigest.Text(3, "결제비밀번호 6자리 입력", -1, 0, true)),
            List.of(new LoginScreenDigest.Element(1, "input", "tel", "", "", "", "", "", -1, "", false, 0, null, true),
                new LoginScreenDigest.Element(2, "button", "", "", "취소"), new LoginScreenDigest.Element(3, "button", "", "", "확인")),
            List.of());
    }


    /** 같은 창에 앱 승인이 끝났다는 글이 더 뜬 화면이다. */
    private static LoginScreenDigest approved() {
        LoginScreenDigest before = lockedCode();
        List<LoginScreenDigest.Text> texts = new ArrayList<>(before.texts());
        texts.add(new LoginScreenDigest.Text(4, "앱 인증이 완료되었습니다", -1, 0, true));
        return new LoginScreenDigest(before.url(), "로그인", 5, texts, before.elements(), List.of());
    }


    @Test
    @DisplayName("사이트가 읽기 전용 칸에 띄운 코드는, 판단이 인증번호를 넣는 화면이라고 답해도 입력 칸 대신 앱에 넣을 코드로 보인다")
    void readOnlyCodeIsShownNotAsked() {
        LoginCardState shown = card("{\"login\": true, \"paymentScreen\": false, \"stage\": \"code\", \"code\": 1, \"remainingSeconds\": 292, "
            + "\"appCode\": {\"texts\": [1], \"refresh\": null}}", lockedCode());

        assertThat(shown.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(shown.fields()).isEmpty();
        assertThat(shown.approval().code()).isEqualTo("1364319");
        assertThat(shown.approval().remaining()).isEqualTo(292);
    }


    @Test
    @DisplayName("확인을 눌러야 끝나는 창에서 승인이 끝났는지 알 수 없으면, 서버가 누르지 않고 \"앱에서 승인했어요\" 단추를 코드와 함께 보인다")
    void offersConfirmWhenUnknown() {
        LoginCardState shown = card(CONFIRM.formatted(false), lockedCode());

        assertThat(shown.approval().code()).isEqualTo("1364319");
        assertThat(shown.approval().confirm()).isEqualTo(LoginWayChoices.CONFIRM);
        verify(elements, never()).confirm(any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("카드에 코드를 보인 뒤 화면이 앱 승인이 끝났다고 알리면 서버가 확인을 누르고 바뀐 화면을 다시 판단한다. 화면이 그대로여도 같은 문서에서 두 번 누르지 않는다")
    void pressesConfirmOnceWhenReady() {
        when(elements.confirm(any(), anyString(), any(), any())).thenReturn(PressOutcome.PRESSED);

        card(CONFIRM.formatted(true), lockedCode());
        verify(elements, never()).confirm(any(), anyString(), any(), any());

        clock.advance(Duration.ofSeconds(5));
        LoginCardState pressed = card(CONFIRM.formatted(true), approved());
        LoginCardState again = card(CONFIRM.formatted(true), approved());

        assertThat(pressed.step()).isEqualTo(LoginStep.JUDGING);
        assertThat(again.approval().confirm()).as("서버가 다시 누르지 않고 사람이 누를 수 있게 둔다").isEqualTo(LoginWayChoices.CONFIRM);
        verify(elements, times(1)).confirm(eq(browser(7L)), eq("T1"), any(), argThat(element -> element.n() == 3));
    }


    @Test
    @DisplayName("카드에 코드를 보인 뒤 코드가 사라지고 확인만 남은 화면에서도 서버가 확인을 누른다. 코드를 보인 적이 없으면 무엇의 승인인지 모르므로 누르지 않는다")
    void pressesConfirmAfterCodeGone() {
        String gone = "{\"login\": true, \"paymentScreen\": false, \"stage\": \"approval\", \"confirm\": {\"n\": 3, \"ready\": true}}";
        when(elements.confirm(any(), anyString(), any(), any())).thenReturn(PressOutcome.PRESSED);

        card(gone, lockedCode());
        verify(elements, never()).confirm(any(), anyString(), any(), any());

        entry.ways.onPhone = WayKind.CODE;
        entry.ways.host = "login.example.com";
        LoginCardState shown = card(gone, lockedCode());

        assertThat(shown.step()).isEqualTo(LoginStep.JUDGING);
        verify(elements).confirm(any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("코드를 보인 뒤 화면이 바뀌면 그 방법만 묻는다. 방법이 사라져 목록을 다시 물은 뒤에는 되풀이하지 않고, 다른 방법을 고르면 다시 좁힐 수 있다")
    void narrowsOnceAfterCodeShown() {
        assertThat(LoginWayChoices.narrow(entry)).as("보인 방법이 없다").isFalse();

        entry.ways.onPhone = WayKind.CODE;
        entry.ways.host = "login.example.com";
        assertThat(LoginWayChoices.narrow(entry)).isTrue();
        assertThat(entry.ways.opened).isEqualTo(WayKind.CODE);

        entry.ways.opened = null;
        assertThat(LoginWayChoices.narrow(entry)).as("같은 판단을 되풀이하지 않는다").isFalse();

        entry.ways.choose(WayKind.QR);
        entry.ways.onPhone = WayKind.QR;
        assertThat(LoginWayChoices.narrow(entry)).isTrue();
        assertThat(entry.ways.opened).isEqualTo(WayKind.QR);
    }


    @Test
    @DisplayName("승인 글이 떠 글의 자리가 바뀌었으면 새 판단을 기다린다. 코드를 찾지 못한다고 고른 방법을 버리면 로그인이 끝나도 카드가 닫히지 않는다")
    void keepsWayWhileScreenChanges() {
        entry.ways.choose(WayKind.CODE);
        card(CONFIRM.formatted(false), lockedCode());
        JudgeSlot.Result before = entry.shown;
        LoginScreenDigest old = before.digest();
        List<LoginScreenDigest.Text> moved = new ArrayList<>(List.of(new LoginScreenDigest.Text(0, "앱 인증이 완료되었습니다", -1, 0, true)));
        old.texts().forEach(text -> moved.add(new LoginScreenDigest.Text(text.n() + 1, text.text(), text.within(), 0, true)));
        entry.ways.live = new LoginScreenDigest(old.url(), "로그인", 5, moved, old.elements(), List.of());

        for (int i = 0; i < 3; i++) {
            LoginCardState shown = LoginWayChoices.card(entry, "T1", before,
                new LoginCardState("example.com", "example.com", LoginStep.CREDENTIALS, List.of(), null, "T1"), elements, cards, clock.instant()).orElseThrow();

            assertThat(shown.step()).isEqualTo(LoginStep.JUDGING);
        }
        assertThat(entry.ways.onPhone).isEqualTo(WayKind.CODE);
        assertThat(entry.ways.chosen).isEqualTo(WayKind.CODE);
        assertThat(entry.unpressed).isNull();
    }


    @Test
    @DisplayName("로그인 탭이 없어 사이트를 아직 모르는 카드는 코드를 보인 사이트의 화면에서만 확인을 누른다. 다른 사이트나 코드를 보인 곳을 모르는 카드에서는 누르지 않는다")
    void confirmsOnlyWhereCodeWasShown() {
        String gone = "{\"login\": true, \"paymentScreen\": false, \"stage\": \"approval\", \"confirm\": {\"n\": 3, \"ready\": true}}";
        JudgeSlot.Result judged = new JudgeSlot.Result(LoginJudgmentReader.read(gone, lockedCode()).orElseThrow(), lockedCode(), clock.instant());

        assertThat(LoginWayChoices.confirmer(entry, judged)).as("코드를 보인 적이 없다").isEmpty();
        entry.ways.onPhone = WayKind.CODE;
        assertThat(LoginWayChoices.confirmer(entry, judged)).as("보인 곳을 모른다").isEmpty();
        entry.ways.host = "www.shop.example";
        assertThat(LoginWayChoices.confirmer(entry, judged)).as("다른 사이트").isEmpty();
        entry.ways.host = "www.example.com";
        assertThat(LoginWayChoices.confirmer(entry, judged)).isPresent();
    }


    @Test
    @DisplayName("결제 승인 화면이라는 답이거나 그 답이 빠졌으면, 결제 단추를 적지 않은 답이라도 코드를 보이지 않고 확인을 누르지도 권하지도 않는다")
    void paymentScreenShowsAndPressesNothing() {
        entry.ways.onPhone = WayKind.CODE;
        entry.ways.host = "login.example.com";
        for (String payment : List.of("\"paymentScreen\": true", "\"buttons\": []")) {
            clock.advance(Duration.ofSeconds(5));
            LoginCardState shown = card(CONFIRM.formatted(true).replace("\"paymentScreen\": false", payment), lockedCode());

            assertThat(shown.approval() == null ? null : shown.approval().code()).as(payment).isNull();
            assertThat(shown.approval() == null ? null : shown.approval().confirm()).as(payment).isNull();
        }
        verify(elements, never()).confirm(any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("앱에 넣을 코드와 결제비밀번호 칸이 함께 있는 창은 비밀번호 칸 없이 코드만 카드에 보인다")
    void secondPasswordWindowShowsOnlyCode() {
        LoginCardState shown = card("{\"login\": true, \"paymentScreen\": false, \"stage\": \"approval\", \"passwordField\": 2, "
            + "\"secondPasswordScreen\": true, \"appCode\": {\"texts\": [1], \"refresh\": null}}", screen("482 913"));

        assertThat(shown.fields()).isEmpty();
        assertThat(shown.approval().code()).isEqualTo("482 913");
    }


    @Test
    @DisplayName("아이디를 고른 뒤 코드와 2차 비밀번호 칸이 함께 있는 화면이 오면, 아이디 칸만 있는 카드가 아니라 고를 수 있는 방법을 다시 보인다")
    void secondPasswordAfterChoosingId() {
        entry.ways.choose(WayKind.ID);
        String second = THREE.replace("\"stage\"", "\"secondPasswordScreen\": true, \"stage\"");
        LoginCardState shown = null;
        for (int i = 0; i < 3; i++) {
            shown = card(second, screen("482 913"));
            clock.advance(Duration.ofSeconds(5));
            assertThat(shown.fields()).isEmpty();
        }

        assertThat(shown.step()).isEqualTo(LoginStep.METHOD);
        assertThat(shown.ways().options()).extracting(LoginWays.Option::kind).containsExactly(WayKind.CODE, WayKind.QR);
    }


    @Test
    @DisplayName("사람이 원격 화면을 쥔 동안에는 승인이 끝났다고 알려도 서버가 확인을 누르지 않는다")
    void leavesConfirmWhileHeld() {
        entry.screenHeld = true;
        entry.ways.onPhone = WayKind.CODE;
        entry.ways.host = "login.example.com";

        card(CONFIRM.formatted(true), lockedCode());

        verify(elements, never()).confirm(any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("결제 단추가 있는 화면과 동의를 함께 묻는 화면의 확인은 서버가 누르지 않고 카드 단추로도 보이지 않는다")
    void neverConfirmsPaymentOrConsent() {
        String ready = CONFIRM.formatted(true);
        entry.ways.onPhone = WayKind.CODE;
        entry.ways.host = "login.example.com";
        card(ready.replace("\"stage\"", "\"buttons\": [{\"n\": 2, \"use\": \"payment\"}], \"stage\""), lockedCode());
        card(ready.replace("\"stage\"", "\"consent\": {\"items\": [0], \"allow\": 3}, \"stage\""), lockedCode());

        verify(elements, never()).confirm(any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("넣을 수 있는 칸이 없으면, 판단이 읽기 전용 칸만 고르고 코드를 고르지 않았어도 인증번호 입력 카드로 바뀌지 않는다")
    void readOnlyFieldNeverBecomesInputCard() {
        LoginCardState shown = card("{\"login\": true, \"paymentScreen\": false, \"stage\": \"code\", \"code\": 1}", lockedCode());

        assertThat(shown.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(shown.fields()).isEmpty();
    }


    @Test
    @DisplayName("QR 이 나온 화면에서 QR 을 고르면 그림을 보이고, 함께 있는 코드도 준다")
    void showsQrWithCode() {
        when(elements.capture(any(), anyString(), anyDouble(), any())).thenReturn(Optional.of("그림"));
        entry.ways.choose(WayKind.QR);

        LoginCardState shown = card(THREE.replace("\"n\": 4, \"text\": 3", "\"n\": null, \"text\": 3").replace("\"login\": true", "\"login\": true, \"qr\": 6"),
            screen("482 913"));

        assertThat(shown.approval().qr()).isEqualTo("그림");
        assertThat(shown.approval().code()).isEqualTo("482 913");
    }


    @Test
    @DisplayName("결제 단추가 있는 화면은 코드와 QR 을 카드에 보이지 않고 방법으로도 묻지 않는다")
    void hidesCodeOnPayment() {
        LoginCardState shown = card(THREE.replace("\"guide\": [2]", "\"guide\": [2], \"buttons\": [{\"n\": 3, \"use\": \"payment\"}]"), screen("482 913"));

        assertThat(shown.step()).isNotEqualTo(LoginStep.METHOD);
        assertThat(shown.approval() == null ? null : shown.approval().code()).isNull();
    }


    @Test
    @DisplayName("코드 탭을 연 뒤 시간이 지나 코드가 화면에서 사라지고 새 코드 단추만 남아도, 목록으로 돌아가지 않고 시간 지남과 새 코드 단추를 보인다")
    void expiredCodeGoneFromScreen() {
        entry.ways.choose(WayKind.CODE);
        entry.ways.opened = WayKind.CODE;

        LoginCardState shown = card("{\"login\": true, \"paymentScreen\": false, \"stage\": \"approval\", \"expired\": true, \"ways\": [], "
            + "\"appCode\": {\"texts\": [], \"refresh\": 5}}", screen("시간이 지났어요"));

        assertThat(shown.approval().expired()).isTrue();
        assertThat(shown.approval().code()).isNull();
        assertThat(shown.approval().refresh()).isEqualTo(LoginWayChoices.REFRESH);
        assertThat(entry.unpressed).isNull();
    }


    @Test
    @DisplayName("연 자리에 고른 방법의 코드가 보이지 않으면 방법 목록까지 다시 판단한다")
    void judgesListAgainWhenOpenedWayIsMissing() {
        entry.ways.choose(WayKind.CODE);
        entry.ways.opened = WayKind.CODE;

        LoginCardState shown = card("{\"login\": true, \"paymentScreen\": false, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"ways\": []}", screen("안내"));

        assertThat(shown.step()).isEqualTo(LoginStep.JUDGING);
        assertThat(entry.ways.opened).isNull();
    }


    @Test
    @DisplayName("시간이 지난 코드면 코드 없이 시간 지남과 새 코드 단추만 보인다")
    void expiredCode() {
        entry.ways.choose(WayKind.CODE);

        LoginCardState shown = card(THREE.replace("\"remainingSeconds\": 180", "\"expired\": true"), screen("482 913"));

        assertThat(shown.approval().expired()).isTrue();
        assertThat(shown.approval().code()).isNull();
        assertThat(shown.approval().refresh()).isEqualTo(LoginWayChoices.REFRESH);
    }


    @Test
    @DisplayName("값을 이미 낸 뒤의 화면은 방법을 다시 묻지 않는다")
    void doesNotAskAfterSubmit() {
        entry.submits = 1;
        entry.progress = new LoginForm.Progress("login.example.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);

        assertThat(card(THREE, screen("482 913")).step()).isNotEqualTo(LoginStep.METHOD);
    }


    @Test
    @DisplayName("같은 화면을 다시 읽어도 판단은 한 번만 부른다")
    void judgesOnce() {
        card(THREE, screen("482 913"));
        card(THREE, screen("482 913"));

        assertThat(calls).isEqualTo(1);
    }
}
