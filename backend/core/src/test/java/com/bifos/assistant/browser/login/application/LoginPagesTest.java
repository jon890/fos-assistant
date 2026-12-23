package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 에이전트 도구가 쓰는 탭이 로그인 화면인지 정하는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서의
 * 로그인 알림」, 「PR9 비서 도구 거절」).
 */
class LoginPagesTest {

    private static final Long USER = 7L;
    private static final Long ORIGIN = 31L;
    private static final Long ROOT = 30L;
    private final JudgeDoubles judge = new JudgeDoubles();
    private final LoginScreens elements = mock(LoginScreens.class);
    private final TestClock clock = new TestClock();
    private final LoginPages pages = new LoginPages(mock(BrowserLoginDriver.class), elements, new LoginJudge(judge.port), clock);


    @Test
    @DisplayName("판단이 로그인 화면이라 하면 LOGIN 과 주소, https, 등록 도메인을 주고, 판단은 도구를 부른 실행 아래 첫 화면 물음으로 쥔 값 없이 간다")
    void loginScreen() {
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(screen("https://nid.naver.com/nidlogin.login", "로그인")));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\"}");

        LoginScreenCheck check = pages.screen(USER, ORIGIN, ROOT, "T1", false);

        assertThat(check).isEqualTo(new LoginScreenCheck(ScreenVerdict.LOGIN, "https://nid.naver.com/nidlogin.login", true, "naver.com"));
        assertThat(judge.runs).singleElement().satisfies(run -> {
            assertThat(run.originExecutionId()).isEqualTo(ORIGIN);
            assertThat(run.child()).isTrue();
            assertThat(run.input()).contains("\"question\":\"" + JudgeQuestion.FIRST.name().toLowerCase() + "\"", "\"site\":\"naver.com\"");
        });
    }


    @Test
    @DisplayName("조작 대상이 기본 요약에 이미 들어 있어 요약이 같으면 대상이 달라도 같은 화면의 판단을 다시 쓰고, 대상을 넣어 요약이 달라지면 새로 판단한다")
    void refsReuseSameScreen() {
        LoginScreenDigest base = screen("https://news.example.com/", "기사");
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(base));
        when(elements.digest(USER, "T1", List.of("e5"))).thenReturn(Optional.of(base));
        when(elements.digest(USER, "T1", List.of("e900"))).thenReturn(Optional.of(screen("https://news.example.com/", "카카오로 로그인")));
        judge.answer.set("{\"login\": false}");

        pages.screen(USER, ORIGIN, ROOT, "T1", false);
        pages.screen(USER, ORIGIN, ROOT, "T1", false, List.of("e5"));
        assertThat(judge.runs).hasSize(1);

        pages.screen(USER, ORIGIN, ROOT, "T1", false, List.of("e900"));
        assertThat(judge.runs).hasSize(2);
    }


    @Test
    @DisplayName("같은 화면은 10분 동안 판단을 다시 부르지 않고, 10분이 지나거나 화면 글이 바뀌면 다시 부른다")
    void sameScreenJudgedOnceForTenMinutes() {
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(screen("https://news.example.com/", "기사")));
        judge.answer.set("{\"login\": false}");

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(judge.runs).hasSize(1);

        clock.advance(LoginPages.JUDGED_FOR);
        pages.screen(USER, ORIGIN, ROOT, "T1", false);
        assertThat(judge.runs).hasSize(2);

        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(screen("https://news.example.com/", "다른 기사")));
        pages.screen(USER, ORIGIN, ROOT, "T1", false);
        assertThat(judge.runs).hasSize(3);
    }


    @Test
    @DisplayName("같은 화면도 로그인 카드 요청 맥락이 다르면 별도로 판단해 공개 홈을 로그인 완료로 재사용하지 않는다")
    void separatesExplicitLoginRequestFromScreenGuard() {
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(screen("https://www.example.com/", "회원가입/로그인")));
        judge.answer.set("{\"login\": false}");

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);

        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"method\": \"로그인 화면 열기\", \"message\": \"로그인 단추를 눌러 주세요\"}");
        assertThat(pages.screenForLoginRequest(USER, ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.LOGIN);

        assertThat(judge.runs).hasSize(2);
        assertThat(judge.runs.getLast().input()).contains("\"loginRequested\":true");
    }


    @Test
    @DisplayName("판단 실패는 FAILED 이고 기억하지 않아 다음 호출이 다시 판단한다")
    void failureNotRemembered() {
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(screen("https://news.example.com/", "기사")));

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.FAILED);
        judge.answer.set("{\"login\": false}");
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(judge.runs).hasSize(2);
    }


    @Test
    @DisplayName("한 루트 실행의 판단은 30번까지이고 넘으면 부르지 않고 LIMIT 이며, 다른 루트 실행은 따로 센다")
    void limitPerRootExecution() {
        judge.answer.set("{\"login\": false}");
        for (int i = 0; i < LoginPages.MAX_JUDGES_PER_RUN; i++) {
            when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(screen("https://news.example.com/" + i, "기사")));
            assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        }
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(screen("https://news.example.com/last", "기사")));

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.LIMIT);
        assertThat(judge.runs).hasSize(LoginPages.MAX_JUDGES_PER_RUN);
        assertThat(pages.screen(USER, 41L, 40L, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
    }


    @Test
    @DisplayName("공개 웹이 아닌 화면은 판단에 보내지 않고 주소 없이 BLOCKED 다")
    void nonPublicAddressNeverJudged() {
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\"}");
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(screen("https://office.internal/login", "로그인")));
        when(elements.digest(USER, "T2", List.of())).thenReturn(Optional.of(screen("http://127.0.0.1/login", "로그인")));

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false)).isEqualTo(new LoginScreenCheck(ScreenVerdict.BLOCKED, "", false, ""));
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T2", false).verdict()).isEqualTo(ScreenVerdict.BLOCKED);
        assertThat(judge.runs).isEmpty();
    }


    @Test
    @DisplayName("화면 요약을 읽지 못하면 판단 없이 UNREADABLE 이고, 사람이 브라우저를 쥐었으면 그대로 던진다")
    void unreadableAndHumanHeld() {
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.empty());
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false)).isEqualTo(LoginScreenCheck.UNREADABLE);

        when(elements.digest(USER, "T2", List.of())).thenThrow(new IllegalStateException("cdp"));
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T2", false).verdict()).isEqualTo(ScreenVerdict.UNREADABLE);

        when(elements.digest(anyLong(), anyString(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));
        assertThatThrownBy(() -> pages.screen(USER, ORIGIN, ROOT, "T3", false)).isInstanceOf(ApiException.class);
        assertThat(judge.runs).isEmpty();
    }


    @Test
    @DisplayName("앞 이미지에서 주소만 받은 HTTP 화면은 HTTPS 전용 호출에서 NOT_HTTPS, 그 밖의 호출에서 UNREADABLE 이다")
    void httpScreenIsNotJudged() {
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(new LoginScreenDigest("http://old.example.com/login", "", 0, List.of(),
            List.of(), List.of())));
        judge.answer.set("{\"login\": false}");

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.NOT_HTTPS);
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false)).isEqualTo(LoginScreenCheck.UNREADABLE);
        assertThat(judge.runs).as("주소만 남은 요약은 판단에 보내지 않는다").isEmpty();
    }


    @Test
    @DisplayName("공개 HTTP 화면을 읽었으면 HTTPS 전용 호출을 제외하고 화면 판단을 돌린다")
    void judgesReadableHttpScreen() {
        String url = "http://shop.example.com/login";
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(screen(url, "로그인")));
        judge.answer.set("{\"login\":true,\"stage\":\"credentials\"}");

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.NOT_HTTPS);
        assertThat(judge.runs).isEmpty();
        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false)).isEqualTo(new LoginScreenCheck(ScreenVerdict.LOGIN, url, false, "example.com"));
        assertThat(judge.runs).hasSize(1);
    }


    @Test
    @DisplayName("요소가 200개인 큰 보통 화면도 요소를 덜어 판단 입력 상한 안에 넣어 판단하고, 글자 칸과 단추는 남긴다")
    void largeScreenFitsByDroppingElements() {
        List<LoginScreenDigest.Element> many = new ArrayList<>();
        many.add(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호"));
        many.add(new LoginScreenDigest.Element(2, "button", "", "", "카카오로 시작하기"));
        for (int i = 3; i <= 200; i++) {
            many.add(new LoginScreenDigest.Element(i, "a", "", "", "상품 " + i + " " + "가".repeat(60), "", "", "", 0,
                "https://shop.example.com/products/" + i + "?ref=" + "x".repeat(40), false));
        }
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(new LoginScreenDigest("https://shop.example.com/", "쇼핑", 1,
            List.of(new LoginScreenDigest.Text(0, "오늘의 특가")), many, List.of())));
        judge.answer.set("{\"login\": false}");

        assertThat(pages.screen(USER, ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(judge.runs).singleElement().satisfies(run -> {
            assertThat(run.input().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(LoginJudge.MAX_INPUT);
            assertThat(run.input()).contains("비밀번호", "카카오로 시작하기");
        });
    }


    @Test
    @DisplayName("같은 화면의 판단이 돌고 있으면 두 번째 호출은 판단을 새로 부르지 않고 그 결과를 기다린다")
    void concurrentSameScreenWaits() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        LoginPages slow = new LoginPages(mock(BrowserLoginDriver.class), elements, new LoginJudge(run -> {
            calls.incrementAndGet();
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return Optional.of("{\"login\": true, \"stage\": \"credentials\"}");
        }), clock);
        when(elements.digest(USER, "T1", List.of())).thenReturn(Optional.of(screen("https://login.example.com/", "로그인")));

        var first = CompletableFuture.supplyAsync(() -> slow.screen(USER, ORIGIN, ROOT, "T1", false).verdict());
        entered.await();
        CompletableFuture<ScreenVerdict> second = new CompletableFuture<>();
        Thread waiter = Thread.ofPlatform().start(() -> second.complete(slow.screen(USER, ORIGIN, ROOT, "T1", false).verdict()));
        // 두 번째 호출이 앞 판단의 결과를 기다리는 상태(시간 상한이 있는 기다림)에 들어간 뒤에 앞 판단을 끝낸다
        while (waiter.getState() != Thread.State.TIMED_WAITING) {
            assertThat(waiter.isAlive()).isTrue();
            Thread.onSpinWait();
        }
        release.countDown();

        assertThat(first.get()).isEqualTo(ScreenVerdict.LOGIN);
        assertThat(second.get()).isEqualTo(ScreenVerdict.LOGIN);
        assertThat(calls).hasValue(1);
    }


    private static LoginScreenDigest screen(String url, String text) {
        return new LoginScreenDigest(url, "제목", 1, List.of(new LoginScreenDigest.Text(0, text)),
            List.of(new LoginScreenDigest.Element(1, "button", "", "", "확인")), List.of());
    }


    @Test
    @DisplayName("방금 카드 로그인의 끝을 본 화면은 탭을 새로 열어도 다시 판단하지 않고, 글이 바뀌었거나 다른 사이트거나 2분이 지나면 판단한다")
    void justEndedScreenIsNotJudgedAgain() {
        LoginScreens real = spy(new LoginScreens(mock(BrowserLoginDriver.class), mock(LoginReads.class), mock(BrowserLoginLink.class), mock(BrowserLoginHold.class)));
        LoginPages after = new LoginPages(mock(BrowserLoginDriver.class), real, new LoginJudge(judge.port), clock);
        LoginScreenDigest ended = screen("https://www.example.com/", "내 정보");
        LoginScreenDigest reopened = new LoginScreenDigest(ended.url(), ended.title(), ended.timeOrigin() + 5000, ended.texts(), ended.elements(), ended.frames(),
            ended.inner());
        judge.answer.set("{\"login\": false}");
        real.ended(USER, ended, clock.instant());

        doReturn(Optional.of(reopened)).when(real).digest(USER, "T1", List.of());
        assertThat(after.screenForLoginRequest(USER, ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(judge.runs).as("같은 화면").isEmpty();

        doReturn(Optional.of(screen("https://www.example.com/", "로그인"))).when(real).digest(USER, "T1", List.of());
        after.screen(USER, ORIGIN, ROOT, "T1", true);
        assertThat(judge.runs).as("글이 바뀐 화면").hasSize(1);

        doReturn(Optional.of(screen("https://shop.example.org/", "내 정보"))).when(real).digest(USER, "T1", List.of());
        after.screen(USER, ORIGIN, ROOT, "T1", true);
        assertThat(judge.runs).as("다른 사이트").hasSize(2);

        clock.advance(LoginScreens.ENDED_FOR);
        doReturn(Optional.of(reopened)).when(real).digest(USER, "T1", List.of());
        after.screen(USER, ORIGIN, ROOT, "T1", true);
        assertThat(judge.runs).as("2분이 지난 화면").hasSize(3);
    }
}
