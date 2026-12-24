package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.JudgeKeys;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 사이트 거부 판단과 사이트 문구, 누르기 앞뒤의 판단 나누기, 브라우저 확인 창 글을 본다(docs/features/browser/in-chat-login/design.md 의 「PR11 사이트
 * 거부의 판단」, 「사이트 문구에서 넣은 값을 뺀다」, 「오류 창의 글을 모은다」).
 */
@DisplayName("사이트 거부의 판단")
class LoginJudgingRejectedTest {

    private static final Instant NOW = Instant.parse("2026-12-12T00:00:00Z");
    private static final String REJECTED = "{\"login\": true, \"stage\": \"rejected\", \"error\": 0}";


    private static LoginScreenDigest screen(String message) {
        return new LoginScreenDigest("https://login.example.com/login", "로그인", 1, List.of(new LoginScreenDigest.Text(0, message)),
            List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")), List.of());
    }


    /** 판단 답을 차례로 돌려주고 받은 판단 입력을 모으는 판단 연결이다. */
    private static LoginJudging judging(LoginScreens elements, List<String> inputs, String... answers) {
        return judging(mock(LoginCards.class), elements, inputs, answers);
    }


    private static LoginJudging judging(LoginCards cards, LoginScreens elements, List<String> inputs, String... answers) {
        when(cards.offer(any(), anyString(), any(), anyString(), anyList(), anyBoolean())).thenAnswer(call -> call.getArgument(2));
        int[] at = {0};
        return new LoginJudging(elements, new LoginJudge(run -> {
            inputs.add(run.input());
            return Optional.of(answers[Math.min(at[0]++, answers.length - 1)]);
        }), cards, JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), Clock.fixed(NOW, ZoneOffset.UTC));
    }


    private static LoginEntry entry(boolean submitted) {
        LoginEntry entry = new LoginEntry(browser(7L), NOW);
        entry.judgeOrigin = 11L;
        entry.tab = new LoginTab("T1", "login.example.com", null);
        entry.site = "example.com";
        if (submitted) {
            entry.progress = new LoginForm.Progress("login.example.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
            entry.submits = 1;
            entry.presses = 1;
            entry.username = "fos-test-user@example.com".getBytes(StandardCharsets.UTF_8);
        }
        return entry;
    }


    private static final LoginCardState FORM = new LoginCardState("example.com", "example.com", LoginStep.CREDENTIALS, List.of("password"), null, "T1");


    @Test
    @DisplayName("제출 뒤 판단이 rejected 면 REJECTED 와 오류 글 번호의 문구이고 큰 화면 단추다")
    void rejectedAfterSubmitShowsSiteMessage() {
        LoginScreens elements = mock(LoginScreens.class);
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen("데이터 요청에 실패\n하였습니다")));

        LoginCardState card = judging(elements, new ArrayList<>(), REJECTED).card(entry(true), "T1", FORM, true);

        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.siteMessage()).isEqualTo("데이터 요청에 실패 하였습니다");
        assertThat(card.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    @Test
    @DisplayName("첫 화면이든 값을 넣은 뒤든 모델이 사이트가 로그인을 막았다고 보면 카드에 막힘을 남긴다")
    void blockedScreenMarksCard() {
        for (boolean submitted : List.of(false, true)) {
            LoginScreens elements = mock(LoginScreens.class);
            when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen("비정상적인 접근이 감지되어 로그인할 수 없습니다")));
            LoginCards cards = mock(LoginCards.class);
            LoginEntry entry = entry(submitted);

            judging(cards, elements, new ArrayList<>(), "{\"login\": true, \"stage\": \"human\", \"blocked\": true}").card(entry, "T1", FORM, true);

            verify(cards).siteBlocked(entry);
        }
    }


    @Test
    @DisplayName("거부 화면이라도 막힘이 아니거나 로그인 화면이 아니라는 답이면 카드에 막힘을 남기지 않는다")
    void otherAnswersDoNotMarkCard() {
        for (String answer : List.of(REJECTED, "{\"login\": true, \"stage\": \"human\", \"blocked\": false}", "{\"login\": false, \"blocked\": true}")) {
            LoginScreens elements = mock(LoginScreens.class);
            when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen("잠시 후 다시 시도해 주세요")));
            LoginCards cards = mock(LoginCards.class);

            judging(cards, elements, new ArrayList<>(), answer).card(entry(true), "T1", FORM, true);

            verify(cards, never()).siteBlocked(any(LoginEntry.class));
        }
    }


    @Test
    @DisplayName("오류 글 번호가 없으면 문구 없이 REJECTED 다")
    void rejectedWithoutErrorHasNoMessage() {
        LoginScreens elements = mock(LoginScreens.class);
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen("잠시 후 다시 시도해 주세요")));

        LoginCardState card = judging(elements, new ArrayList<>(), "{\"login\": true, \"stage\": \"rejected\"}").card(entry(true), "T1", FORM, true);

        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.siteMessage()).isNull();
    }


    @Test
    @DisplayName("사이트 문구에 넣은 아이디가 대문자로 되풀이돼 있으면 문구를 내지 않는다")
    void messageWithHeldValueIsDropped() {
        LoginScreens elements = mock(LoginScreens.class);
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen("FOS-TEST-USER@EXAMPLE.COM 계정을 찾을 수 없습니다")));

        LoginCardState card = judging(elements, new ArrayList<>(), REJECTED).card(entry(true), "T1", FORM, true);

        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.siteMessage()).isNull();
    }


    @Test
    @DisplayName("제출 전 물음의 rejected 는 넣은 값이 없어 거부가 아니라 큰 화면 단추의 UNKNOWN 이다")
    void rejectedBeforeSubmitIsUnknown() {
        LoginScreens elements = mock(LoginScreens.class);
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen("접근이 제한되었습니다")));

        LoginCardState card = judging(elements, new ArrayList<>(), REJECTED).card(entry(false), "T1", FORM, true);

        assertThat(card.step()).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("같은 문서에 머무는 화면은 지문이 같아도 누른 뒤에는 누르기 전 판단을 쓰지 않고 새로 판단한다")
    void pressSplitsJudgmentsOfSameFingerprint() {
        LoginScreens elements = mock(LoginScreens.class);
        LoginScreenDigest same = screen("로그인");
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(same));
        List<String> inputs = new ArrayList<>();
        LoginJudging judging = judging(elements, inputs, "{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}", REJECTED);
        LoginEntry entry = entry(false);

        assertThat(judging.card(entry, "T1", FORM, true).step()).isEqualTo(LoginStep.CREDENTIALS);
        entry.progress = new LoginForm.Progress("login.example.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("password"), false);
        entry.presses = 1;
        LoginCardState after = judging.card(entry, "T1", FORM, true);

        assertThat(inputs).hasSize(2);
        assertThat(after.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(entry.judges.result(JudgeKeys.of(same, 0))).isPresent();
        assertThat(entry.judges.result(JudgeKeys.of(same, 1, JudgeQuestion.AFTER_SUBMIT))).isPresent();
    }


    @Test
    @DisplayName("브라우저 확인 창 글은 같은 누르기 차례의 요약 맨 앞에 창 글로 들고, 문서가 바뀌면 빠진다")
    void browserDialogTextLeadsTheDigest() {
        LoginEntry entry = entry(true);
        entry.dialogText = "데이터 요청에 실패 하였습니다";
        entry.dialogPresses = 1;

        LoginScreenDigest withDialog = entry.withDialog(screen("로그인"));

        assertThat(withDialog.texts()).extracting(LoginScreenDigest.Text::text).containsExactly("데이터 요청에 실패 하였습니다", "로그인");
        assertThat(withDialog.texts().getFirst().dialog()).isTrue();
        assertThat(withDialog.fingerprint()).isNotEqualTo(screen("로그인").fingerprint());
        LoginScreenDigest moved = new LoginScreenDigest("https://login.example.com/next", "다음", 2, List.of(), List.of(), List.of());
        assertThat(entry.withDialog(moved).texts()).isEmpty();
        assertThat(entry.dialogText).isNull();
    }


    @Test
    @DisplayName("창 글이 있는 판단은 그 글을 맨 앞 dialog 글로 판단 입력에 넣는다")
    void dialogTextReachesTheJudge() {
        LoginScreens elements = mock(LoginScreens.class);
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen("로그인")));
        LoginEntry entry = entry(true);
        entry.dialogText = "데이터 요청에 실패 하였습니다";
        entry.dialogPresses = 1;
        List<String> inputs = new ArrayList<>();

        LoginCardState card = judging(elements, inputs, REJECTED).card(entry, "T1", FORM, true);

        assertThat(card.siteMessage()).isEqualTo("데이터 요청에 실패 하였습니다");
        assertThat(inputs.getFirst()).contains("\"dialog\":true");
    }
}
