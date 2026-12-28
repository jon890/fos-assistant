package com.bifos.assistant.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.application.dto.EntryPress;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActTarget;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Done;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Entered;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Entry;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Refused;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Rules;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 간편인증 여는 항목을 브라우저 서비스에 시켜 한 번 누르고 서명된 응답을 다시 판정하는지 본다(docs/features/connectors/chat-service-connection/design.md 의
 * 「PR8c 여는 항목 대신 누르기」). 실제로 누르고 이동을 끊는 일은 이미지의 서비스 테스트가 본다.
 */
@DisplayName("간편인증 여는 항목 대신 누르기")
class BrowserEntryPressTest {

    private static final Long OWNER = 7L;
    private static final String TAB = "T1";
    private static final String URL = "https://www.example.com/login";
    private static final String DOCUMENT = "1764374400000.5";
    private static final ActTarget TARGET = new ActTarget("e2", "link", "간편인증", true, "", null);
    private static final Predicate<String> INSIDE = url -> url.startsWith("https://www.example.com/") && !url.contains("client_id");
    private static final BackgroundTasks INLINE = new BackgroundTasks() {
        @Override
        public Thread start(String name, Runnable task) {
            task.run();
            return Thread.currentThread();
        }


        @Override
        public Thread unstarted(String name, Runnable task) {
            return new Thread(task, name);
        }
    };

    private final FakeBrowserScreens service = FakeBrowserScreens.over(new FakeCdp());
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserHumanStops stops = mock(BrowserHumanStops.class);
    private final BrowserOwnership owners = mock(BrowserOwnership.class);
    private final AtomicReference<Runnable> takeOver = new AtomicReference<>();
    private final ScreenRead seen = new ScreenRead(TAB,
        new PageRead(PageReadStatus.OK, "www.example.com", "로그인", "", false, List.of(Map.of("ref", "e2", "kind", "link", "label", "간편인증")), false, ""),
        null, URL, DOCUMENT);
    private BrowserEntryPress press;


    @BeforeEach
    void setUp() {
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-12T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", 11L);
        RunningBrowser running = new RunningBrowser(browser);
        when(tabs.running(browser(OWNER))).thenReturn(Optional.of(running));
        when(tabs.acting(browser(OWNER), running)).thenReturn(running.target().of(77L));
        when(tabs.rules(eq(browser(OWNER)), any(), any(), any())).thenReturn(Optional.of(new Rules(List.of(), Set.of(), Set.of())));
        when(stops.watch(anyLong(), any())).thenAnswer(call -> {
            takeOver.set(call.getArgument(1));
            return (BrowserUsageHandle)() -> {
            };
        });
        press = new BrowserEntryPress(tabs, service, new BrowserAgentTabs(), stops, owners, new BrowserUsage(),
            mock(UserBrowserService.class), INLINE);
    }


    private EntryPress press() {
        return press.press(browser(OWNER), seen, TARGET, "example.com", List.of(), INSIDE);
    }


    private void answer(boolean clicked, String stopped, int cut, int closed, String afterUrl) {
        service.entering = entry -> new Done<>(FakeBrowserScreens.entered(entry, clicked, stopped, cut, closed, afterUrl));
    }


    @Test
    @DisplayName("확인 때 읽은 창 번호와 문서, 대상 줄, 사이트를 그대로 한 번 보내고, 눌러서 같은 사이트에 머물렀으면 열렸다고 답한다")
    void sendsWhatWasCheckedAndOpens() {
        answer(true, null, 0, 0, "https://www.example.com/login/simple");

        assertThat(press()).isEqualTo(EntryPress.OPENED);

        assertThat(service.entries).hasSize(1);
        Entry sent = service.entries.getFirst();
        assertThat(sent.tabId()).isEqualTo(TAB);
        assertThat(sent.documentUrl()).isEqualTo(URL);
        assertThat(sent.document()).isEqualTo(DOCUMENT);
        assertThat(sent.target()).isEqualTo(TARGET);
        assertThat(sent.site()).isEqualTo("example.com");
    }


    @Test
    @DisplayName("눌렀어도 끊은 이동이나 닫은 새 창이 있거나, 누른 뒤의 주소가 다른 사이트나 승인 주소면 열렸다고 하지 않고 눌렀다는 것만 알린다")
    void pressedButLeftTheBoundary() {
        answer(true, null, 1, 0, URL);
        assertThat(press()).as("끊은 이동").isEqualTo(EntryPress.LEFT);

        answer(true, null, 0, 1, URL);
        assertThat(press()).as("닫은 새 창").isEqualTo(EntryPress.LEFT);

        answer(true, null, 0, 0, "https://accounts.example.net/login");
        assertThat(press()).as("다른 사이트").isEqualTo(EntryPress.LEFT);

        answer(true, null, 0, 0, "https://www.example.com/oauth/authorize?client_id=a&response_type=code");
        assertThat(press()).as("승인 주소").isEqualTo(EntryPress.LEFT);

        assertThat(EntryPress.LEFT.mayHavePressed()).isTrue();
    }


    @Test
    @DisplayName("서비스가 누르지 않았다고 답하면(화면이 달라짐, 경계 밖, 장치를 켜지 못함) 누르지 않은 것이고, 누르다 실패했으면 눌렸을 수 있는 것으로 본다")
    void readsStoppedReasons() {
        for (String stopped : List.of(BrowserScreenLink.CHANGED, BrowserScreenLink.REFUSED, BrowserScreenLink.UNGUARDED)) {
            answer(false, stopped, 0, 0, URL);
            assertThat(press()).as(stopped).isEqualTo(EntryPress.NOT_PRESSED);
        }

        answer(false, BrowserScreenLink.FAILED, 0, 0, URL);
        assertThat(press()).isEqualTo(EntryPress.UNSURE);
        assertThat(EntryPress.NOT_PRESSED.mayHavePressed()).isFalse();
        assertThat(EntryPress.UNSURE.mayHavePressed()).isTrue();
    }


    @Test
    @DisplayName("이 동작이 없는 옛 이미지의 브라우저가 모르는 동작이라고 답하거나 서비스가 아무것도 하지 않고 거절하면 누르지 않은 것으로 답한다")
    void oldImageOrRefusalIsNotPressed() {
        for (String code : List.of("unknown_operation", "page_changed", "tab_in_use", "owned_site", "blocked_site", "page_unreachable", "page_waiting")) {
            service.entering = entry -> new Refused<>(code, "", "", "");
            assertThat(press()).as(code).isEqualTo(EntryPress.NOT_PRESSED);
        }
    }


    @Test
    @DisplayName("서비스에 닿지 못했거나 마감을 넘겼으면 눌렸는지 몰라 눌렸을 수 있는 것으로 답한다")
    void unreachableOrTimeoutIsUnsure() {
        service.entering = entry -> new Refused<>("timeout", "", "", "");
        assertThat(press()).isEqualTo(EntryPress.UNSURE);

        service.entering = entry -> new BrowserScreenLink.Unreachable<>();
        assertThat(press()).isEqualTo(EntryPress.UNSURE);
    }


    @Test
    @DisplayName("답의 창이나 문서, 대상 줄이 보낸 것과 다르면 무엇을 눌렀는지 믿지 않고 열렸다고 하지 않는다")
    void mismatchedReplyIsNotTrusted() {
        service.entering = entry -> new Done<>(new Entered(TAB, true, null, 0, 0, URL, DOCUMENT, new ActTarget("e2", "button", "결제하기", false, "", null), URL));
        assertThat(press()).isEqualTo(EntryPress.UNSURE);

        service.entering = entry -> new Done<>(new Entered(TAB, true, null, 0, 0, URL, "다른 문서", TARGET, URL));
        assertThat(press()).isEqualTo(EntryPress.UNSURE);
    }


    @Test
    @DisplayName("사람이 카드로 브라우저를 쓰고 있으면 서비스에 보내지 않는다")
    void heldBrowserIsNotPressed() {
        when(owners.human(BrowserKeys.browser(OWNER))).thenReturn(true);

        assertThat(press()).isEqualTo(EntryPress.TAKEN);

        assertThat(service.entries).isEmpty();
        assertThat(EntryPress.TAKEN.mayHavePressed()).isFalse();
    }


    @Test
    @DisplayName("누르는 동안 사람이 가져가면 이 누르기의 번호로 멈춤을 보내고, 서비스가 누르기 전에 멈췄다고 답하면 누르지 않은 것이다")
    void takeOverSendsStop() {
        service.entering = entry -> {
            takeOver.get().run();
            return new Done<>(FakeBrowserScreens.entered(entry, false, BrowserScreenLink.TAKEN, 0, 0, URL));
        };

        assertThat(press()).isEqualTo(EntryPress.TAKEN);

        assertThat(service.stops).containsExactly(service.entries.getFirst().actId());
    }


    @Test
    @DisplayName("누르는 동안 사람이 가져갔는데 이미 눌린 뒤였으면 열렸다고 하지 않고 눌렸을 수 있다고 알린다")
    void takeOverAfterClick() {
        service.entering = entry -> {
            takeOver.get().run();
            return new Done<>(FakeBrowserScreens.entered(entry, true, null, 0, 0, URL));
        };

        assertThat(press()).isEqualTo(EntryPress.TAKEN_AFTER);
        assertThat(EntryPress.TAKEN_AFTER.mayHavePressed()).isTrue();
    }


    @Test
    @DisplayName("지킬 창을 알 수 없거나 그 창을 로그인이나 넘기기 카드가 지키고 있으면 서비스에 보내지 않는다")
    void guardedTabIsNotPressed() {
        when(tabs.rules(eq(browser(OWNER)), any(), any(), any())).thenReturn(Optional.empty());
        assertThat(press()).isEqualTo(EntryPress.NOT_PRESSED);

        when(tabs.rules(eq(browser(OWNER)), any(), any(), any())).thenReturn(Optional.of(new Rules(List.of(), Set.of(TAB), Set.of())));
        assertThat(press()).isEqualTo(EntryPress.NOT_PRESSED);

        assertThat(service.entries).isEmpty();
    }
}
