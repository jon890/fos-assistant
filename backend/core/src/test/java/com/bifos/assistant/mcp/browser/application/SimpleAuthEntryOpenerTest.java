package com.bifos.assistant.mcp.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserEntryPress;
import com.bifos.assistant.browser.application.dto.EntryPress;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActTarget;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthEntry;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthEntryChecked;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 확인을 지난 간편인증 여는 항목을 한 문서에서 한 번만 누르고, 누르지 못한 길에서는 기억을 남기지 않는지 본다
 * (docs/features/connectors/chat-service-connection/design.md 의 「PR8c 여는 항목 대신 누르기」). 누르기와 화면 읽기는 대역이다.
 */
@DisplayName("간편인증 여는 항목 한 번 누르기")
class SimpleAuthEntryOpenerTest {

    private static final Long OWNER = 7L;
    private static final String TAB = "T1";
    private static final String URL = "https://www.example.com/login";
    private static final SimpleAuthPlan.Target SIGNED = new SimpleAuthPlan.Target("a\n\n\n\n\n간편인증\n1", "간편인증");
    private static final ActTarget TARGET = new ActTarget("e2", "link", "간편인증", true, "", null);

    private final SimpleAuthScreens screens = mock(SimpleAuthScreens.class);
    private final SimpleAuthEntries entries = new SimpleAuthEntries(Clock.systemUTC());
    private final BrowserEntryPress press = mock(BrowserEntryPress.class);
    private final SimpleAuthEntryOpener opener = new SimpleAuthEntryOpener(screens, entries, press);
    private final SimpleAuthEntryChecked checked = new SimpleAuthEntryChecked(null,
        new ScreenRead(TAB, PageRead.failed(PageReadStatus.OK), null, URL, "1"), "e2", TARGET, "example.com", List.of(), url -> true);


    @BeforeEach
    void setUp() {
        when(screens.entry(browser(OWNER), TAB, "e2")).thenReturn(Optional.of(new SimpleAuthEntry(URL, SIGNED)));
    }


    private void pressed(EntryPress result) {
        when(press.press(any(), any(), any(), any(), any(), any())).thenReturn(result);
    }


    @Test
    @DisplayName("확인한 화면과 대상 줄, 사이트를 그대로 넘겨 누르고, 누른 항목을 기억해 같은 주소의 인증 탭에서 다시 쓸 수 있게 한다")
    void pressesAndRemembers() {
        pressed(EntryPress.OPENED);

        assertThat(opener.open(browser(OWNER), checked)).isEqualTo(EntryPress.OPENED);

        verify(press).press(browser(OWNER), checked.seen(), TARGET, "example.com", List.of(), checked.inside());
        assertThat(entries.opener(browser(OWNER), TAB, URL)).contains(SIGNED);
    }


    @Test
    @DisplayName("같은 문서의 두 번째 요청은 누르지 않는다")
    void secondCallOnSameTabIsNotPressed() {
        pressed(EntryPress.OPENED);
        opener.open(browser(OWNER), checked);

        assertThat(opener.open(browser(OWNER), checked)).isEqualTo(EntryPress.NOT_PRESSED);

        verify(press, times(1)).press(any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("같은 탭에서 화면을 새로 열어 다시 시작하면 여는 항목을 다시 누른다")
    void reopenedDocumentIsPressedAgain() {
        pressed(EntryPress.OPENED);
        opener.open(browser(OWNER), checked);
        SimpleAuthEntryChecked reopened = new SimpleAuthEntryChecked(null,
            new ScreenRead(TAB, PageRead.failed(PageReadStatus.OK), null, URL, "2"), "e2", TARGET, "example.com", List.of(), url -> true);

        assertThat(opener.open(browser(OWNER), reopened)).isEqualTo(EntryPress.OPENED);

        verify(press, times(2)).press(any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("동시에 온 두 요청 가운데 하나만 누른다")
    void concurrentCallsPressOnce() throws Exception {
        CountDownLatch pressing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(press.press(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            pressing.countDown();
            release.await(5, TimeUnit.SECONDS);
            return EntryPress.OPENED;
        });
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<EntryPress> first = pool.submit(() -> opener.open(browser(OWNER), checked));
            assertThat(pressing.await(5, TimeUnit.SECONDS)).isTrue();

            // 첫 요청이 누르는 동안 온 두 번째 요청이다
            assertThat(pool.submit(() -> opener.open(browser(OWNER), checked)).get(5, TimeUnit.SECONDS)).isEqualTo(EntryPress.NOT_PRESSED);
            release.countDown();

            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(EntryPress.OPENED);
        }
        verify(press, times(1)).press(any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("사람이 브라우저를 쥐어 누르지 못했거나 서비스가 누르지 않았으면 기억을 남기지 않아 그 탭에서 다시 누를 수 있다")
    void notPressedLeavesNoRecord() {
        for (EntryPress result : List.of(EntryPress.TAKEN, EntryPress.NOT_PRESSED)) {
            pressed(result);

            assertThat(opener.open(browser(OWNER), checked)).isEqualTo(result);

            assertThat(entries.opener(browser(OWNER), TAB, URL)).as(result.name()).isEmpty();
        }
        pressed(EntryPress.OPENED);
        assertThat(opener.open(browser(OWNER), checked)).isEqualTo(EntryPress.OPENED);
    }


    @Test
    @DisplayName("눌렸을 수 있으면(경계 밖으로 감, 답을 받지 못함, 누른 뒤 사람이 가져감) 기억을 두어 그 탭에서 다시 누르지 않는다")
    void mayHavePressedKeepsRecord() {
        for (EntryPress result : List.of(EntryPress.LEFT, EntryPress.UNSURE, EntryPress.TAKEN_AFTER)) {
            entries.release(browser(OWNER), TAB);
            pressed(result);

            assertThat(opener.open(browser(OWNER), checked)).isEqualTo(result);

            assertThat(opener.open(browser(OWNER), checked)).as(result.name()).isEqualTo(EntryPress.NOT_PRESSED);
            assertThat(entries.opener(browser(OWNER), TAB, URL)).as("경계를 벗어났거나 결과를 모르는 항목은 인증 탭에서 다시 누르지 않는다: " + result.name()).isEmpty();
        }
    }


    @Test
    @DisplayName("그 항목을 인증 탭에서 다시 찾을 서명을 읽지 못하면 누르지 않는다")
    void unreadableEntryIsNotPressed() {
        when(screens.entry(browser(OWNER), TAB, "e2")).thenReturn(Optional.empty());

        assertThat(opener.open(browser(OWNER), checked)).isEqualTo(EntryPress.NOT_PRESSED);

        verify(press, never()).press(any(), any(), any(), any(), any(), any());
    }
}
