package com.bifos.assistant.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserFileLink.ReceivedFile;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 화면 동작마다 Docker 프록시에 컨테이너를 묻는 횟수와 그 자리를 고정한다. 저장한 로그인 넣기는 {@code LoginFillRequestCountTest} 가 본다. */
@BackendIntegrationTest
@Timeout(20)
@ExtendWith(OutputCaptureExtension.class)
class BrowserScreenRequestCountTest {

    private static final long USER = 101L;
    private static final long CONVERSATION = 77L;
    private static final BrowserKey KEY = browser(USER);
    private static final String URL = "https://booking.example.com/apply";
    private static final PageActLog LOG = new PageActLog(new WorkLogContext(USER, null, null, null, null), "browser-card:test");
    private static final List<PageStep> CLICK = List.of(PageStep.click("e2"));
    private static final ReceivedFile FILE = new ReceivedFile("f1", "example.txt", 4, 1, false);

    @Autowired
    UserBrowserRepository repository;

    @TempDir
    Path root;

    private BrowserHostServers servers;
    private BrowserHostAssembly host;


    @BeforeEach
    void setUp() {
        servers = new BrowserHostServers(root, UserBrowserService.profileKey(USER));
        host = new BrowserHostAssembly(servers, root, repository, null);
        servers.answer("screen.read", ignored -> """
            {"tabId":"A","openerTabIds":[],"beforeUrl":"%1$s","documentUrl":"%1$s","afterUrl":"%1$s","page":{"url":"%1$s","document":"1",
            "text":"신청서","elements":[{"ref":"e2","kind":"button","effect":"blocked","label":"다음"}]}}""".formatted(URL));
        servers.answer("screen.act", ignored -> """
            {"tabId":"A","done":1,"steps":[{"beforeUrl":"%s","document":"1",
            "target":{"ref":"e2","kind":"button","label":"다음","human":false,"state":""}}]}""".formatted(URL));
        servers.answer("screen.windows", ignored -> """
            {"tabs":[{"id":"A","url":"%1$s","openerTabId":""},{"id":"B","url":"%1$s","openerTabId":"A"}]}""".formatted(URL));
        servers.answer("screen.close", ignored -> "{\"closed\":1}");
        servers.answer("cookies.clear", ignored -> "{\"cleared\":true}");
        servers.answer("file.latest", ignored -> """
            {"conversation":"77","file":{"id":"f1","name":"example.txt","size":4,"secondsAgo":1,"earlier":false},"downloading":false,"remaining":0,"others":0}""");
        // 네 글자를 두 글자씩 나눠 준다
        servers.answer("file.read", asked -> "{\"size\":4,\"dataBase64\":\"" + (asked.path("offset").asInt() == 0 ? "YWI=" : "Y2Q=") + "\"}");
        host.browsers.create(USER);
        host.browsers.start(USER);
        servers.forget();
    }


    @AfterEach
    void tearDown() {
        servers.close();
    }


    @Test
    @DisplayName("도구 호출 하나가 읽기와 조작을 거듭하면 읽기마다, 조작마다 한 번씩 묻는다")
    void asksBeforeEachReadAndAct() {
        for (int i = 0; i < 2; i++) {
            ScreenRead seen = host.tabs.read(KEY, null, List.of());
            assertThat(host.acts.act(KEY, PageActScreen.seen(seen, List.of()), seen.read().screen(List.of("e2")), CLICK, false, LOG).status())
                .isEqualTo(PageActStatus.DONE);
        }

        assertThat(servers.events()).containsExactly("inspect c1", "c1 screen.read", "inspect c1", "c1 screen.act",
            "inspect c1", "c1 screen.read", "inspect c1", "c1 screen.act");
    }


    @Test
    @DisplayName("읽은 화면 없이 조작하면 조작과 그 안의 읽기가 한 번씩, 보내기 전에 두 번 묻는다")
    void asksTwiceWhenActReadsFirst() {
        String screen = host.tabs.read(KEY, null, List.of()).read().screen(List.of("e2"));
        servers.forget();

        assertThat(host.acts.act(KEY, PageActScreen.unread("A", List.of()), screen, CLICK, false, LOG).status()).isEqualTo(PageActStatus.DONE);

        assertThat(servers.events()).containsExactly("inspect c1", "inspect c1", "c1 screen.read", "c1 screen.act");
    }


    @Test
    @DisplayName("원격 화면은 쓸 수 있는지 볼 때와 열기 직전에 한 번씩 묻고 화면 연결을 연다")
    void asksAgainBeforeOpeningScreen() {
        BrowserEndpoint endpoint = host.revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.HUMAN_SCREEN).endpoint();

        // 대역 서비스는 웹소켓을 받지 않아 열기는 실패로 끝난다. 그때까지 나간 요청만 본다
        assertThatThrownBy(() -> host.browsers.openScreen(BrowserKeys.browser(USER), UUID.randomUUID(), endpoint, new RecordingScreenSink()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));

        assertThat(servers.events()).containsExactly("inspect c1", "c1 ready", "inspect c1", "c1 screen.stream");
    }


    @Test
    @DisplayName("원격 화면을 여는 사이 같은 브라우저의 주소만 바뀌면 거절하지 않고 새 주소로 잇고, 잇지 못한 까닭은 종류만 경고에 남긴다")
    void opensScreenAtMovedAddress(CapturedOutput output) {
        BrowserEndpoint endpoint = host.revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.HUMAN_SCREEN).endpoint();
        assertThat(servers.called("ready")).isEqualTo("127.0.0.1:" + servers.servicePort());
        servers.container("c1").host = "localhost";

        // 대역 서비스는 웹소켓을 받지 않아 열기는 실패로 끝난다. 어느 주소로 이으려 했는지 본다
        assertThatThrownBy(() -> host.browsers.openScreen(BrowserKeys.browser(USER), UUID.randomUUID(), endpoint, new RecordingScreenSink()))
            .isInstanceOf(ApiException.class).hasMessage("browser screen could not open");

        assertThat(servers.events()).containsExactly("inspect c1", "c1 ready", "inspect c1", "c1 screen.stream");
        assertThat(servers.called("screen.stream")).isEqualTo("localhost:" + servers.servicePort());
        assertThat(output.getAll().lines().filter(line -> line.contains("browser screen could not open"))).singleElement().asString()
            .contains("browser screen unreachable kind=WebSocketHandshakeException").doesNotContain("localhost", "127.0.0.1", String.valueOf(servers.servicePort()));
    }


    @Test
    @DisplayName("남은 탭 닫기는 한 번 묻고 창 목록과 닫기를 보낸다")
    void asksOnceToCloseLeftTab() {
        host.leftTabs.close(KEY, "B", host.clock.instant());

        assertThat(servers.events()).containsExactly("inspect c1", "c1 screen.windows", "c1 screen.close");
    }


    @Test
    @DisplayName("창 수 맞추기는 차례가 끝날 때도 일하는 동안에도 한 번씩 묻는다")
    void asksOnceToTrimWindows() {
        host.enforceWindowLimit(USER);
        host.trimWindows(USER);

        assertThat(servers.events()).containsExactly("inspect c1", "c1 screen.trim", "inspect c1", "c1 screen.trim");
    }


    @Test
    @DisplayName("켜진 브라우저의 쿠키 지우기는 한 번 묻는다")
    void asksOnceToClearCookies() {
        host.clearSiteCookies(repository.findByUserIdAndSeatNo(USER, 1).orElseThrow());

        assertThat(servers.events()).containsExactly("inspect c1", "c1 cookies.clear");
    }


    @Test
    @DisplayName("파일 받기는 찾기, 읽기, 지우기마다 한 번씩 묻고 조각을 나눠 읽어도 더 묻지 않는다")
    void asksOncePerFileOperation() {
        ReceivedFile file = host.files.latest(KEY, CONVERSATION).file().orElseThrow();
        assertThat(host.files.read(KEY, CONVERSATION, file)).asString().isEqualTo("abcd");
        host.files.remove(KEY, CONVERSATION, file);

        assertThat(servers.events()).containsExactly("inspect c1", "c1 file.latest", "inspect c1", "c1 file.read", "c1 file.read",
            "inspect c1", "c1 file.remove");
    }


    @Test
    @DisplayName("일하는 도중 프록시가 답하지 않으면 주소를 받은 일은 끝내고, 다음 일은 서비스에 보내지 않고 실패한다")
    void finishesHeldWorkWhenProxyStops() {
        servers.when("c1 file.read", servers::proxyDown);

        assertThat(host.files.read(KEY, CONVERSATION, FILE)).asString().isEqualTo("abcd");
        assertThatThrownBy(() -> host.tabs.read(KEY, null, List.of()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_UNAVAILABLE));

        assertThat(servers.events()).containsExactly("inspect c1", "c1 file.read", "c1 file.read");
    }


    @Test
    @DisplayName("읽기와 조작 사이에 프록시가 답하지 않으면 조작을 보내지 않는다")
    void sendsNoActWhenProxyStopsAfterRead() {
        servers.when("c1 screen.read", servers::proxyDown);
        ScreenRead seen = host.tabs.read(KEY, null, List.of());

        assertThatThrownBy(() -> host.acts.act(KEY, PageActScreen.seen(seen, List.of()), seen.read().screen(List.of("e2")), CLICK, false, LOG))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_UNAVAILABLE));

        assertThat(servers.events()).containsExactly("inspect c1", "c1 screen.read");
    }
}
