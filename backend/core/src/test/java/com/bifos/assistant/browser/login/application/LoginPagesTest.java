package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 에이전트 도구가 쓰는 탭이 로그인 화면인지 정하는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR1 에이전트 도구의 로그인 신호」, 「PR9 비서의
 * 로그인 알림」, 「PR9 비서 도구 거절」).
 */
class LoginPagesTest {

    private static final Long USER = 7L;
    private static final Long ORIGIN = 31L;
    private static final Long ROOT = 30L;
    private final JudgeDoubles judge = new JudgeDoubles();
    private final LoginElements elements = mock(LoginElements.class);
    private final TestClock clock = new TestClock();
    private final LoginPages pages = new LoginPages(mock(BrowserLoginDriver.class), elements, new LoginJudge(judge.port), clock);


    @Test
    @DisplayName("비밀번호 칸이 하나인 로그인 화면은 신호를 내고, 이메일 칸 하나뿐인 보통 화면과 비밀번호 칸 둘인 화면은 내지 않는다")
    void credentialsOnly() {
        assertThat(LoginPages.asks(form("https://www.linkedin.com/login", "username", "password"))).isTrue();
        assertThat(LoginPages.asks(form("https://www.linkedin.com/login", "password"))).isTrue();
        assertThat(LoginPages.asks(form("https://news.example.com/", "username"))).isFalse();
        assertThat(LoginPages.asks(form("https://www.example.com/join", "username", "password", "password"))).isFalse();
    }


    @Test
    @DisplayName("계정 로그인 호스트는 아이디만 받는 단계도 신호를 내고, 같은 호스트의 계정 관리 화면은 내지 않는다")
    void accountLoginHosts() {
        assertThat(LoginPages.asks(form("https://accounts.google.com/signin", "username"))).isTrue();
        assertThat(LoginPages.asks(form("https://nid.naver.com/nidlogin.login", "username", "password"))).isTrue();
        assertThat(LoginPages.asks(form("https://nid.naver.com/user2/help/myInfo", "password", "password"))).isFalse();
        assertThat(LoginPages.accountLogin("ACCOUNTS.KAKAO.COM")).isTrue();
        assertThat(LoginPages.accountLogin("kakao.com")).isFalse();
    }


    @Test
    @DisplayName("판단이 로그인 화면이라 하면 LOGIN 과 주소, https, 등록 도메인을 주고, 판단은 도구를 부른 실행 아래 첫 화면 물음으로 쥔 값 없이 간다")
    void loginScreen() {
        when(elements.digest(USER, "T1")).thenReturn(Optional.of(screen("https://nid.naver.com/nidlogin.login", "로그인")));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\"}");

        LoginScreenCheck check = pages.screen(USER, ORIGIN, ROOT, "T1");

        assertThat(check).isEqualTo(new LoginScreenCheck(ScreenVerdict.LOGIN, "https://nid.naver.com/nidlogin.login", true, "naver.com"));
        assertThat(judge.runs).singleElement().satisfies(run -> {
            assertThat(run.originExecutionId()).isEqualTo(ORIGIN);
            assertThat(run.child()).isTrue();
            assertThat(run.input()).contains("\"question\":\"" + JudgeQuestion.FIRST.name().toLowerCase() + "\"", "\"site\":\"naver.com\"");
        });
    }


    @Test
    @DisplayName("같은 화면은 10분 동안 판단을 다시 부르지 않고, 10분이 지나거나 화면 글이 바뀌면 다시 부른다")
    void sameScreenJudgedOnceForTenMinutes() {
        when(elements.digest(USER, "T1")).thenReturn(Optional.of(screen("https://news.example.com/", "기사")));
        judge.answer.set("{\"login\": false}");

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1").verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1").verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(judge.runs).hasSize(1);

        clock.advance(LoginPages.JUDGED_FOR);
        pages.screen(USER, ORIGIN, ROOT, "T1");
        assertThat(judge.runs).hasSize(2);

        when(elements.digest(USER, "T1")).thenReturn(Optional.of(screen("https://news.example.com/", "다른 기사")));
        pages.screen(USER, ORIGIN, ROOT, "T1");
        assertThat(judge.runs).hasSize(3);
    }


    @Test
    @DisplayName("판단 실패는 FAILED 이고 기억하지 않아 다음 호출이 다시 판단한다")
    void failureNotRemembered() {
        when(elements.digest(USER, "T1")).thenReturn(Optional.of(screen("https://news.example.com/", "기사")));

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1").verdict()).isEqualTo(ScreenVerdict.FAILED);
        judge.answer.set("{\"login\": false}");
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1").verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(judge.runs).hasSize(2);
    }


    @Test
    @DisplayName("한 루트 실행의 판단은 30번까지이고 넘으면 부르지 않고 LIMIT 이며, 다른 루트 실행은 따로 센다")
    void limitPerRootExecution() {
        judge.answer.set("{\"login\": false}");
        for (int i = 0; i < LoginPages.MAX_JUDGES_PER_RUN; i++) {
            when(elements.digest(USER, "T1")).thenReturn(Optional.of(screen("https://news.example.com/" + i, "기사")));
            assertThat(pages.screen(USER, ORIGIN, ROOT, "T1").verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        }
        when(elements.digest(USER, "T1")).thenReturn(Optional.of(screen("https://news.example.com/last", "기사")));

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1").verdict()).isEqualTo(ScreenVerdict.LIMIT);
        assertThat(judge.runs).hasSize(LoginPages.MAX_JUDGES_PER_RUN);
        assertThat(pages.screen(USER, 41L, 40L, "T1").verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
    }


    @Test
    @DisplayName("화면 요약을 읽지 못하면 판단 없이 UNREADABLE 이고, 사람이 브라우저를 쥐었으면 그대로 던진다")
    void unreadableAndHumanHeld() {
        when(elements.digest(USER, "T1")).thenReturn(Optional.empty());
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1")).isEqualTo(LoginScreenCheck.UNREADABLE);

        when(elements.digest(USER, "T2")).thenThrow(new IllegalStateException("cdp"));
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T2").verdict()).isEqualTo(ScreenVerdict.UNREADABLE);

        when(elements.digest(anyLong(), anyString())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));
        assertThatThrownBy(() -> pages.screen(USER, ORIGIN, ROOT, "T3")).isInstanceOf(ApiException.class);
        assertThat(judge.runs).isEmpty();
    }


    private static LoginScreenDigest screen(String url, String text) {
        return new LoginScreenDigest(url, "제목", 1, List.of(new LoginScreenDigest.Text(0, text)),
            List.of(new LoginScreenDigest.Element(1, "button", "", "", "확인")), List.of());
    }


    private static LoginForm form(String url, String... kinds) {
        List<LoginForm.Field> fields = new ArrayList<>();
        for (String kind : kinds) {
            fields.add(new LoginForm.Field(fields.size(), kind, true, false));
        }
        return new LoginForm(url, 1.0, false, fields);
    }
}
