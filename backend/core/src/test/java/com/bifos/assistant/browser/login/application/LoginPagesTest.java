package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.login.application.dto.AimedScreen;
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
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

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
    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final LoginPages pages = new LoginPages(driver, elements, new LoginJudge(judge.port), clock);


    @Test
    @DisplayName("판단이 로그인 화면이라 하면 LOGIN 과 주소, https, 등록 도메인을 주고, 판단은 도구를 부른 실행 아래 첫 화면 물음으로 쥔 값 없이 간다")
    void loginScreen() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://nid.naver.com/nidlogin.login", "로그인")).map(AimedScreen::new));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\"}");

        LoginScreenCheck check = pages.screen(browser(USER), ORIGIN, ROOT, "T1", false);

        assertThat(check).isEqualTo(new LoginScreenCheck(ScreenVerdict.LOGIN, "https://nid.naver.com/nidlogin.login", true, "naver.com"));
        assertThat(judge.runs).singleElement().satisfies(run -> {
            assertThat(run.originExecutionId()).isEqualTo(ORIGIN);
            assertThat(run.child()).isTrue();
            assertThat(run.input()).contains("\"question\":\"" + JudgeQuestion.FIRST.name().toLowerCase() + "\"", "\"site\":\"naver.com\"");
        });
    }


    @Test
    @DisplayName("입력 칸이 없어도 판단이 로그인 화면으로 본 https 문서면 카드 전에 공개 표시 읽기를 시작하고, 로그인 화면이 아니면 시작하지 않는다")
    void readsPublicDisplayFromJudgedLoginScreen() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://id.example.com/login", "이메일로 계속")).map(AimedScreen::new));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\"}");

        pages.screen(browser(USER), ORIGIN, ROOT, "T1", false);

        verify(driver).noteJudgedScreen(eq(browser(USER)), eq("T1"), eq("example.com"), eq("id.example.com"), any());

        when(elements.aimed(browser(USER), "T2", List.of())).thenReturn(Optional.of(screen("https://id.example.com/home", "홈")).map(AimedScreen::new));
        judge.answer.set("{\"login\": false}");
        pages.screen(browser(USER), ORIGIN, ROOT, "T2", false);

        verify(driver, never()).noteJudgedScreen(eq(browser(USER)), eq("T2"), any(), any(), any());
    }


    @Test
    @DisplayName("같은 순간에 읽은 요약으로 일반 화면을 확인하고, 로그인 화면이나 판단할 요약이 없는 경우 글 칸의 값을 가린다")
    void judgesFieldValuesAgainstTheirOwnScreen() {
        PageRead read = PageRead.failed(PageReadStatus.UNKNOWN_TAB);
        String url = "https://example.com:8443/form?draft=yes";
        JsonMapper json = JsonMapper.builder().build();
        var editing = json.readTree("""
            {"top":true,"url":"https://example.com:8443/form","timeOrigin":100.5,"title":"편집",
             "texts":[],"elements":[{"n":0,"tag":"textarea","label":"소개"}],"fields":[{"ref":"e1","label":"소개"},{"ref":"e2","label":"","context":[]}]}
            """);
        var login = json.readTree("""
            {"top":true,"url":"https://example.com:8443/form","timeOrigin":100.5,"title":"로그인",
             "texts":[],"elements":[{"n":0,"tag":"textarea","label":"소개"}],"fields":[{"ref":"e1","label":"소개"},{"ref":"e2","label":"","context":[]}]}
            """);
        judge.answer.set("{\"screen\":\"ordinary\",\"readable_refs\":[\"e1\"]}");
        assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT, new ScreenRead("T1", read, null, url, "100.5", editing, PageDialogs.NONE))).containsExactly("e1");
        assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT, new ScreenRead("T1", read, null, url, "101", editing, PageDialogs.NONE))).isEmpty();
        assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT, new ScreenRead("T1", read, null, url, "100.5"))).isEmpty();

        judge.answer.set("{\"screen\":\"protected\",\"readable_refs\":[]}");
        assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT, new ScreenRead("T1", read, null, url, "100.5", login, PageDialogs.NONE))).isEmpty();
        judge.answer.set("{\"screen\":\"ordinary\",\"readable_refs\":[\"e2\"]}");
        assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT, new ScreenRead("T2", read, null, url, "100.5", editing, PageDialogs.NONE))).isEmpty();
        verifyNoInteractions(elements);
    }


    @Test
    @DisplayName("주소의 쿼리나 경로에 | 와 {} 가 있어도 같은 문서로 보고 일반 글을 읽고, 경로나 포트가 다르면 가린다")
    void comparesDocumentAddressesAsWritten() {
        PageRead read = PageRead.failed(PageReadStatus.UNKNOWN_TAB);
        judge.answer.set("{\"screen\":\"ordinary\",\"readable_refs\":[\"e1\"]}");
        String raw = """
            {"top":true,"url":"%s","timeOrigin":100.5,"title":"편집","texts":[],
             "elements":[{"n":0,"tag":"textarea","label":"소개"}],"fields":[{"ref":"e1","label":"소개"}]}
            """;
        var json = JsonMapper.builder().build();
        var edit = json.readTree(raw.formatted("https://example.com/edit"));
        for (String url : List.of("https://example.com/edit?tab=a|b", "https://example.com/edit?q={x}#y|z", "https://example.com/edit#a|b")) {
            assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT, new ScreenRead("T1", read, null, url, "100.5", edit, PageDialogs.NONE))).as(url)
                .containsExactly("e1");
        }
        var piped = json.readTree(raw.formatted("https://example.com/a|b"));
        assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT,
            new ScreenRead("T1", read, null, "https://example.com/a|b?x=1", "100.5", piped, PageDialogs.NONE))).containsExactly("e1");
        for (String url : List.of("https://example.com/c|d", "https://example.com:8443/a|b", "https://example.com/")) {
            assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT, new ScreenRead("T1", read, null, url, "100.5", piped, PageDialogs.NONE))).as(url)
                .isEmpty();
        }
    }


    @Test
    @DisplayName("큰 화면에서 링크와 화면 글을 줄여도 모든 칸의 판단 정보는 보존한다")
    void fitsLargeScreenWithoutLosingFieldMetadata() {
        var links = new ArrayList<LoginScreenDigest.Element>();
        var texts = new ArrayList<LoginScreenDigest.Text>();
        for (int index = 0; index < 100; index++) {
            links.add(new LoginScreenDigest.Element(index, "a", "", "link", "긴 목록 ".repeat(20)));
            texts.add(new LoginScreenDigest.Text(index, "화면 설명 ".repeat(50)));
        }
        links.add(new LoginScreenDigest.Element(200, "input", "text", "", "소개"));
        var digest = new LoginScreenDigest("https://example.com/", "편집", 100.5, texts, links, List.of());
        var fields = JsonMapper.builder().build().readTree("""
            [{"ref":"e1","label":"소개"},{"ref":"e2","label":"전화번호"}]
            """);
        String input = new LoginJudge(judge.port).fieldInput(digest, fields).orElseThrow();

        assertThat(input.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(LoginJudge.MAX_INPUT);
        assertThat(input).contains("\"ref\":\"e1\"", "\"ref\":\"e2\"", "전화번호", "\"tag\":\"input\"");
    }


    @Test
    @DisplayName("링크가 많은 큰 화면에서는 링크와 링크 안의 글부터 덜어 칸 위의 제목이 남는다")
    void keepsHeadingsByDroppingLinksFirst() {
        var elements = new ArrayList<LoginScreenDigest.Element>();
        var texts = new ArrayList<LoginScreenDigest.Text>();
        for (int index = 0; index < 110; index++) {
            elements.add(new LoginScreenDigest.Element(index, "a", "", "link", "메뉴 " + "긴 이름 ".repeat(15)));
            texts.add(new LoginScreenDigest.Text(index, "메뉴 " + "긴 이름 ".repeat(15), index));
        }
        elements.add(new LoginScreenDigest.Element(200, "input", "text", "", "뒤 7자리"));
        texts.add(new LoginScreenDigest.Text(110, "이력서 편집", -1));
        texts.add(new LoginScreenDigest.Text(111, "주민등록번호", -1));
        var digest = new LoginScreenDigest("https://example.com/", "편집", 100.5, texts, elements, List.of());
        var fields = JsonMapper.builder().build().readTree("[{\"ref\":\"e1\",\"label\":\"뒤 7자리\"}]");
        String input = new LoginJudge(judge.port).fieldInput(digest, fields).orElseThrow();

        assertThat(input.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(LoginJudge.MAX_INPUT);
        assertThat(input).contains("이력서 편집", "주민등록번호", "\"tag\":\"input\"").doesNotContain("긴 이름");
    }


    @Test
    @DisplayName("지금 적힌 글자 수는 모델에 보내지 않고, 7자리와 2자녀처럼 글자 수가 아닌 말은 그대로 보낸다")
    void hidesOnlyCharacterCounts() {
        var digest = new LoginScreenDigest("https://example.com/", "편집", 100.5, List.of(
            new LoginScreenDigest.Text(0, "37/500자"), new LoginScreenDigest.Text(1, "현재 41자입니다"), new LoginScreenDigest.Text(2, "1,234 / 2,000"),
            new LoginScreenDigest.Text(3, "2자녀 이상")), List.of(new LoginScreenDigest.Element(0, "input", "text", "", "뒤 7자리")), List.of());
        var fields = JsonMapper.builder().build().readTree("[{\"ref\":\"e1\",\"label\":\"앞 6 자리\"}]");
        String input = new LoginJudge(judge.port).fieldInput(digest, fields).orElseThrow();

        assertThat(input).contains("뒤 7자리", "앞 6 자리", "2자녀 이상", "현재 [글자 수]입니다").doesNotContain("37", "41", "1,234");
    }


    @Test
    @DisplayName("판단할 칸 정보만으로 상한을 넘으면 모델을 호출하지 않고 뒤의 읽기와 조작 판정을 막지 않는다")
    void skipsOversizedMetadataWithoutSpendingJudgmentBudget() {
        var read = PageRead.failed(PageReadStatus.UNKNOWN_TAB);
        String url = "https://example.com/";
        var json = JsonMapper.builder().build();
        String raw = """
            {"top":true,"url":"https://example.com/","timeOrigin":100.5,"title":"편집","texts":[],
             "elements":[{"n":0,"tag":"textarea","label":"소개"}],"fields":[{"ref":"e1","label":"%s"}]}
            """;
        var oversized = json.readTree(raw.formatted("가".repeat(LoginJudge.MAX_INPUT)));
        for (int index = 0; index <= LoginPages.MAX_JUDGES_PER_RUN; index++) {
            assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT, new ScreenRead("T1", read, null, url, "100.5", oversized, PageDialogs.NONE))).isEmpty();
        }
        assertThat(judge.runs).isEmpty();
        judge.answer.set("잘못된 답");
        var invalid = new ScreenRead("T1", read, null, url, "100.5", json.readTree(raw.formatted("소개")), PageDialogs.NONE);
        assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT, invalid)).isEmpty();

        judge.answer.set("{\"screen\":\"ordinary\",\"readable_refs\":[\"e1\"]}");
        for (int index = 1; index < LoginPages.MAX_JUDGES_PER_RUN; index++) {
            assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT,
                new ScreenRead("T" + index, read, null, url, "100.5", json.readTree(raw.formatted("소개")), PageDialogs.NONE))).containsExactly("e1");
        }
        assertThat(pages.readableFields(browser(USER), ORIGIN, ROOT,
            new ScreenRead("T다음", read, null, url, "100.5", json.readTree(raw.formatted("소개")), PageDialogs.NONE))).isEmpty();
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen(url, "편집")).map(AimedScreen::new));
        judge.answer.set("{\"login\": false}");
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
    }


    @Test
    @DisplayName("조작 대상이 기본 요약에 이미 들어 있어 요약이 같으면 대상이 달라도 같은 화면의 판단을 다시 쓰고, 대상을 넣어 요약이 달라지면 새로 판단한다")
    void refsReuseSameScreen() {
        LoginScreenDigest base = screen("https://news.example.com/", "기사");
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(base).map(AimedScreen::new));
        when(elements.aimed(browser(USER), "T1", List.of("e5"))).thenReturn(Optional.of(base).map(AimedScreen::new));
        when(elements.aimed(browser(USER), "T1", List.of("e900"))).thenReturn(Optional.of(screen("https://news.example.com/", "카카오로 로그인")).map(AimedScreen::new));
        judge.answer.set("{\"login\": false}");

        pages.screen(browser(USER), ORIGIN, ROOT, "T1", false);
        pages.screen(browser(USER), ORIGIN, ROOT, "T1", false, List.of("e5"));
        assertThat(judge.runs).hasSize(1);

        pages.screen(browser(USER), ORIGIN, ROOT, "T1", false, List.of("e900"));
        assertThat(judge.runs).hasSize(2);
    }


    @Test
    @DisplayName("같은 화면은 10분 동안 판단을 다시 부르지 않고, 10분이 지나거나 화면 글이 바뀌면 다시 부른다")
    void sameScreenJudgedOnceForTenMinutes() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://news.example.com/", "기사")).map(AimedScreen::new));
        judge.answer.set("{\"login\": false}");

        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(judge.runs).hasSize(1);

        clock.advance(LoginPages.JUDGED_FOR);
        pages.screen(browser(USER), ORIGIN, ROOT, "T1", false);
        assertThat(judge.runs).hasSize(2);

        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://news.example.com/", "다른 기사")).map(AimedScreen::new));
        pages.screen(browser(USER), ORIGIN, ROOT, "T1", false);
        assertThat(judge.runs).hasSize(3);
    }


    @Test
    @DisplayName("같은 화면도 로그인 카드 요청 맥락이 다르면 별도로 판단해 공개 홈을 로그인 완료로 재사용하지 않는다")
    void separatesExplicitLoginRequestFromScreenGuard() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://www.example.com/", "회원가입/로그인")).map(AimedScreen::new));
        judge.answer.set("{\"login\": false}");

        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);

        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"method\": \"로그인 화면 열기\", \"message\": \"로그인 단추를 눌러 주세요\"}");
        assertThat(pages.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.LOGIN);

        assertThat(judge.runs).hasSize(2);
        assertThat(judge.runs.getLast().input()).contains("\"loginRequested\":true");
    }


    @Test
    @DisplayName("비서가 로그인을 요청한 화면이 사이트의 오류 페이지면 PAGE_ERROR 이고 카드에 쓸 표시를 읽지 않으며, 요청이 아닌 화면 판단은 그 칸을 보지 않는다")
    void errorPageOfLoginRequest() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://www.example.com/my/orders", "페이지를 찾을 수 없습니다")).map(AimedScreen::new));
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"pageError\": true}");

        assertThat(pages.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.PAGE_ERROR);
        verifyNoInteractions(driver);
        assertThat(judge.runs.getLast().instructions()).contains("`pageError`");
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.LOGIN);
        assertThat(judge.runs.getLast().instructions()).doesNotContain("`pageError`");
    }


    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"login\": false, \"done\": true, \"pageError\": true} | NOT_LOGIN",
        "{\"login\": true, \"stage\": \"done\", \"done\": true, \"pageError\": true} | LOGIN",
        "{\"login\": true, \"stage\": \"human\", \"blocked\": true, \"pageError\": true} | LOGIN",
        "{\"login\": true, \"stage\": \"human\"} | LOGIN",
        "{\"login\": true, \"stage\": \"human\", \"pageError\": \"true\"} | LOGIN"})
    @DisplayName("로그인했다는 답이거나 사이트가 로그인을 막은 화면이면 오류 페이지로 읽지 않고, 오류 페이지 칸이 없거나 참거짓이 아니면 전처럼 로그인 화면이다")
    void loggedInWinsOverErrorPage(String answer, ScreenVerdict verdict) {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://www.example.com/my/orders", "페이지를 찾을 수 없습니다")).map(AimedScreen::new));
        judge.answer.set(answer);

        assertThat(pages.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(verdict);
    }


    @Test
    @DisplayName("판단 실패는 FAILED 이고 기억하지 않아 다음 호출이 다시 판단한다")
    void failureNotRemembered() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://news.example.com/", "기사")).map(AimedScreen::new));

        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.FAILED);
        judge.answer.set("{\"login\": false}");
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(judge.runs).hasSize(2);
    }


    @Test
    @DisplayName("한 루트 실행의 판단은 30번까지이고 넘으면 부르지 않고 LIMIT 이며, 다른 루트 실행은 따로 센다")
    void limitPerRootExecution() {
        judge.answer.set("{\"login\": false}");
        for (int i = 0; i < LoginPages.MAX_JUDGES_PER_RUN; i++) {
            when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://news.example.com/" + i, "기사")).map(AimedScreen::new));
            assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        }
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://news.example.com/last", "기사")).map(AimedScreen::new));

        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.LIMIT);
        assertThat(judge.runs).hasSize(LoginPages.MAX_JUDGES_PER_RUN);
        assertThat(pages.screen(browser(USER), 41L, 40L, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
    }


    @Test
    @DisplayName("공개 웹이 아닌 화면은 판단에 보내지 않고 주소 없이 BLOCKED 다")
    void nonPublicAddressNeverJudged() {
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\"}");
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://office.internal/login", "로그인")).map(AimedScreen::new));
        when(elements.aimed(browser(USER), "T2", List.of())).thenReturn(Optional.of(screen("http://127.0.0.1/login", "로그인")).map(AimedScreen::new));

        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false)).isEqualTo(new LoginScreenCheck(ScreenVerdict.BLOCKED, "", false, ""));
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T2", false).verdict()).isEqualTo(ScreenVerdict.BLOCKED);
        assertThat(judge.runs).isEmpty();
    }


    @Test
    @DisplayName("화면 요약을 읽지 못하면 판단 없이 UNREADABLE 이고, 사람이 브라우저를 쥐었으면 그대로 던진다")
    void unreadableAndHumanHeld() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.empty());
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false)).isEqualTo(LoginScreenCheck.UNREADABLE);

        when(elements.aimed(browser(USER), "T2", List.of())).thenThrow(new IllegalStateException("cdp"));
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T2", false).verdict()).isEqualTo(ScreenVerdict.UNREADABLE);

        when(elements.aimed(any(), anyString(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));
        assertThatThrownBy(() -> pages.screen(browser(USER), ORIGIN, ROOT, "T3", false)).isInstanceOf(ApiException.class);
        assertThat(judge.runs).isEmpty();
    }


    @Test
    @DisplayName("앞 이미지에서 주소만 받은 HTTP 화면은 HTTPS 전용 호출에서 NOT_HTTPS, 그 밖의 호출에서 UNREADABLE 이다")
    void httpScreenIsNotJudged() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(new LoginScreenDigest("http://old.example.com/login", "", 0, List.of(),
            List.of(), List.of())).map(AimedScreen::new));
        judge.answer.set("{\"login\": false}");

        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.NOT_HTTPS);
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false)).isEqualTo(LoginScreenCheck.UNREADABLE);
        assertThat(judge.runs).as("주소만 남은 요약은 판단에 보내지 않는다").isEmpty();
    }


    @Test
    @DisplayName("공개 HTTP 화면을 읽었으면 HTTPS 전용 호출을 제외하고 화면 판단을 돌린다")
    void judgesReadableHttpScreen() {
        String url = "http://shop.example.com/login";
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen(url, "로그인")).map(AimedScreen::new));
        judge.answer.set("{\"login\":true,\"stage\":\"credentials\"}");

        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.NOT_HTTPS);
        assertThat(judge.runs).isEmpty();
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false)).isEqualTo(new LoginScreenCheck(ScreenVerdict.LOGIN, url, false, "example.com"));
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
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(new LoginScreenDigest("https://shop.example.com/", "쇼핑", 1,
            List.of(new LoginScreenDigest.Text(0, "오늘의 특가")), many, List.of())).map(AimedScreen::new));
        judge.answer.set("{\"login\": false}");

        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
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
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://login.example.com/", "로그인")).map(AimedScreen::new));

        var first = CompletableFuture.supplyAsync(() -> slow.screen(browser(USER), ORIGIN, ROOT, "T1", false).verdict());
        entered.await();
        CompletableFuture<ScreenVerdict> second = new CompletableFuture<>();
        Thread waiter = Thread.ofPlatform().start(() -> second.complete(slow.screen(browser(USER), ORIGIN, ROOT, "T1", false).verdict()));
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


    @Test
    @DisplayName("카드를 내기 전에 모델이 막힌 화면이라 했으면 같은 화면일 때만 막힘으로 답하고, 이때 모델을 다시 부르지 않는다")
    void remembersBlockedScreen() {
        String url = "https://login.example.com/";
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen(url, "비정상적인 접근입니다")).map(AimedScreen::new));
        assertThat(pages.siteBlocked(browser(USER), "T1", "example.com")).as("판단한 적이 없다").isFalse();
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"blocked\": true}");
        assertThat(pages.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true).siteBlocked()).as("판단 결과가 막힘을 함께 준다").isTrue();
        assertThat(pages.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true).siteBlocked()).as("기억한 판단도 막힘을 준다").isTrue();

        assertThat(pages.siteBlocked(browser(USER), "T1", "example.com")).isTrue();
        assertThat(pages.siteBlocked(browser(USER), "T1", null)).isTrue();
        assertThat(pages.siteBlocked(browser(USER), "T1", "other.com")).as("카드의 사이트가 아니다").isFalse();
        assertThat(judge.runs).hasSize(1);

        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen(url, "로그인")).map(AimedScreen::new));
        assertThat(pages.siteBlocked(browser(USER), "T1", "example.com")).as("화면이 바뀌었다").isFalse();
        when(elements.aimed(browser(USER), "T1", List.of())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));
        assertThat(pages.siteBlocked(browser(USER), "T1", "example.com")).as("읽지 못해도 카드 요청을 막지 않는다").isFalse();
    }


    @Test
    @DisplayName("막히지 않은 로그인 화면은 막힘으로 기억하지 않는다")
    void ordinaryLoginIsNotBlocked() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://login.example.com/", "로그인")).map(AimedScreen::new));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\"}");
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", false).siteBlocked()).isFalse();

        assertThat(pages.siteBlocked(browser(USER), "T1", null)).isFalse();
    }


    @Test
    @DisplayName("비서가 노린 단추가 판단이 고른 방법 탭이나 안내 창 닫기일 때만 눌러도 된다고 하고, 판단이 고르지 않은 단추를 함께 노리거나 찾지 못한 번호면 아니다")
    void pressAllowedOnlyOnJudgedTabs() {
        LoginScreenDigest login = tabs(1);
        Map<String, Integer> refs = Map.of("e1", 1, "e2", 2, "e3", 3);
        when(elements.aimed(eq(browser(USER)), eq("T1"), any())).thenReturn(Optional.of(new AimedScreen(login, refs)));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"paymentScreen\": false, \"ways\": [{\"kind\": \"code\", \"n\": 1}, "
            + "{\"kind\": \"id\", \"n\": null}], \"dismiss\": [2]}");

        assertThat(aim("e1").wayPress()).as("방법 탭").isTrue();
        assertThat(aim("e2").wayPress()).as("안내 창 닫기").isTrue();
        assertThat(aim("e3").wayPress()).as("고르지 않은 단추").isFalse();
        assertThat(aim("e1", "e3").wayPress()).as("고르지 않은 단추를 함께 노림").isFalse();
        assertThat(aim("e9").wayPress()).as("찾지 못한 번호").isFalse();
        assertThat(aim().wayPress()).as("노린 것이 없음").isFalse();
        assertThat(judge.runs).as("같은 화면은 한 번만 판단한다").hasSize(1);
        assertThat(judge.runs.getFirst().instructions()).contains("`dismiss`");
    }


    @Test
    @DisplayName("판단한 뒤 광고가 끼어들어 요소 번호가 밀려도 허용은 그 탭을 따라가고, 밀린 번호 자리에 온 다른 단추는 누르지 못한다")
    void pressFollowsTheTabWhenNumbersShift() {
        when(elements.aimed(eq(browser(USER)), eq("T1"), any())).thenReturn(Optional.of(new AimedScreen(tabs(1), Map.of("e1", 1))));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"paymentScreen\": false, \"ways\": [{\"kind\": \"code\", \"n\": 2}, "
            + "{\"kind\": \"id\", \"n\": null}]}");
        aim("e1");

        when(elements.aimed(eq(browser(USER)), eq("T1"), any())).thenReturn(Optional.of(new AimedScreen(tabs(2), Map.of("tab", 3, "other", 2))));

        assertThat(aim("tab").wayPress()).as("번호가 밀린 탭").isTrue();
        assertThat(aim("other").wayPress()).as("그 번호 자리에 온 다른 단추").isFalse();
        assertThat(judge.runs).hasSize(1);
    }


    @Test
    @DisplayName("새 코드 받기 단추에 적힌 남은 시간이 바뀌어도 앞서 허용한 같은 단추로 보고, 다른 숫자가 다르면 다른 단추로 본다")
    void pressSurvivesTheCountdown() {
        judge.answer.set("{\"login\": true, \"stage\": \"approval\", \"paymentScreen\": false, \"codeButtons\": [1]}");
        when(elements.aimed(eq(browser(USER)), eq("T1"), any())).thenReturn(Optional.of(new AimedScreen(renew("새 코드 받기 (02:59)"), Map.of("e1", 1))));
        assertThat(aim("e1").wayPress()).isTrue();

        when(elements.aimed(eq(browser(USER)), eq("T1"), any())).thenReturn(Optional.of(new AimedScreen(renew("새 코드 받기 (01:07)"), Map.of("e1", 1))));
        assertThat(aim("e1").wayPress()).as("남은 시간만 바뀜").isTrue();
        assertThat(judge.runs).hasSize(1);
        assertThat(AimedScreen.steady("카드 1")).isNotEqualTo(AimedScreen.steady("카드 2"));
    }


    private static LoginScreenDigest renew(String label) {
        return new LoginScreenDigest("https://login.example.com/", "로그인", 1, List.of(), List.of(new LoginScreenDigest.Element(1, "button", "", "", label)), List.of());
    }


    private LoginScreenCheck aim(String... refs) {
        return pages.screen(browser(USER), ORIGIN, ROOT, "T1", false, List.of(refs));
    }


    /** 첫 요소 번호만 다른 같은 로그인 화면이다. */
    private static LoginScreenDigest tabs(int first) {
        return new LoginScreenDigest("https://login.example.com/", "로그인", 1, List.of(), List.of(new LoginScreenDigest.Element(first, "button", "", "", "일회용 번호"),
            new LoginScreenDigest.Element(first + 1, "button", "", "", "닫기"), new LoginScreenDigest.Element(first + 2, "button", "", "", "로그인")), List.of());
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

        doReturn(Optional.of(reopened).map(AimedScreen::new)).when(real).aimed(browser(USER), "T1", List.of());
        assertThat(after.screen(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(judge.runs).as("같은 화면").isEmpty();

        doReturn(Optional.of(screen("https://www.example.com/", "로그인")).map(AimedScreen::new)).when(real).aimed(browser(USER), "T1", List.of());
        after.screen(browser(USER), ORIGIN, ROOT, "T1", true);
        assertThat(judge.runs).as("글이 바뀐 화면").hasSize(1);

        doReturn(Optional.of(screen("https://shop.example.org/", "내 정보")).map(AimedScreen::new)).when(real).aimed(browser(USER), "T1", List.of());
        after.screen(browser(USER), ORIGIN, ROOT, "T1", true);
        assertThat(judge.runs).as("다른 사이트").hasSize(2);

        clock.advance(LoginScreens.ENDED_FOR);
        doReturn(Optional.of(reopened).map(AimedScreen::new)).when(real).aimed(browser(USER), "T1", List.of());
        after.screen(browser(USER), ORIGIN, ROOT, "T1", true);
        assertThat(judge.runs).as("2분이 지난 화면").hasSize(3);
    }


    @Test
    @DisplayName("방금 끝을 봤다고 한 화면이라도 비서가 로그인이 필요하다고 직접 알리면 끝 판단이 틀렸을 수 있어 다시 판단한다")
    void requestedLoginIsJudgedEvenRightAfterTheEnd() {
        LoginScreens real = spy(new LoginScreens(mock(BrowserLoginDriver.class), mock(LoginReads.class), mock(BrowserLoginLink.class), mock(BrowserLoginHold.class)));
        LoginPages after = new LoginPages(mock(BrowserLoginDriver.class), real, new LoginJudge(judge.port), clock);
        LoginScreenDigest ended = screen("https://www.example.com/", "로그인");
        judge.answer.set("{\"login\": true, \"stage\": \"human\"}");
        real.ended(USER, ended, clock.instant());
        doReturn(Optional.of(ended).map(AimedScreen::new)).when(real).aimed(browser(USER), "T1", List.of());

        assertThat(after.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.LOGIN);
        assertThat(judge.runs).hasSize(1);
    }


    @Test
    @DisplayName("비서가 로그인을 요청한 화면이 로그인됐다는 근거도 누를 입구도 없으면 NOT_OPENED 이고, 요청이 아닌 화면 판단에서는 NOT_LOGIN 이다")
    void unopenedScreenOfLoginRequest() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://www.example.com/", "이벤트")).map(AimedScreen::new));
        judge.answer.set("{\"login\": false, \"done\": false}");

        assertThat(pages.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.NOT_OPENED);
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", true).verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
    }


    @Test
    @DisplayName("비서가 로그인을 요청한 화면이 이미 로그인됐으면 결과에 적고, 넘어가는 중인 화면에는 적지 않는다")
    void signedInOnlyWhenJudgeSaysDone() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://www.example.com/", "내 정보")).map(AimedScreen::new));
        judge.answer.set("{\"login\": false, \"done\": true}");
        LoginScreenCheck done = pages.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true);
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://www.example.com/", "불러오는 중")).map(AimedScreen::new));
        judge.answer.set("{\"login\": false, \"moving\": true}");
        LoginScreenCheck moving = pages.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true);

        assertThat(done.verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(done.signedIn()).isTrue();
        assertThat(moving.verdict()).isEqualTo(ScreenVerdict.NOT_LOGIN);
        assertThat(moving.signedIn()).isFalse();
    }


    @Test
    @DisplayName("비서가 로그인을 요청한 화면에 로그인 입구만 있으면 결과에 입구라고 적고, 같은 화면은 모델을 다시 부르지 않으며, 요청이 아닌 화면 판단에는 적지 않는다")
    void remembersEntrance() {
        when(elements.aimed(browser(USER), "T1", List.of())).thenReturn(Optional.of(screen("https://www.example.com/", "로그인")).map(AimedScreen::new));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"buttons\": [{\"n\": 1, \"use\": \"continue\"}], \"auto\": 1}");

        LoginScreenCheck first = pages.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true);
        LoginScreenCheck again = pages.screenForLoginRequest(browser(USER), ORIGIN, ROOT, "T1", true);

        assertThat(first.verdict()).isEqualTo(ScreenVerdict.LOGIN);
        assertThat(first.entrance()).isTrue();
        assertThat(again.entrance()).isTrue();
        assertThat(judge.runs).hasSize(1);
        assertThat(pages.screen(browser(USER), ORIGIN, ROOT, "T1", true).entrance()).isFalse();
    }
}
