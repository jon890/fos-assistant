package com.bifos.assistant.mcp.tool.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.payment.application.dto.OpenedPaymentWindow;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("결제 창의 요청 단추를 누른 뒤 새로 뜬 창")
class PaymentOpenedWindowsTest {
    private static final CdpTarget SHEET = new CdpTarget("T1", "", "https://shop.example.com/order");
    private static final CdpTarget PAY = new CdpTarget("PAY", "", "https://pay.example.org/start", "T1");
    private static final CdpTarget AUTH = new CdpTarget("AUTH", "", "https://auth.example.org/verify", "PAY");
    private static final CdpTarget AD = new CdpTarget("AD", "", "https://ads.example.net/event", "PAY");

    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final McpCaller caller = mock(McpCaller.class);
    private final PaymentOpenedWindows windows = new PaymentOpenedWindows(tabs);


    @BeforeEach
    void setUp() {
        when(tabs.withScreenAccess(any(), any())).thenAnswer(call -> call.<Supplier<Object>>getArgument(1).get());
        shows("AD", false, false);
    }


    private void shows(String tab, boolean payment, boolean authentication) {
        when(tabs.readLeavingAlerts(any(), any(), any())).thenReturn(new ScreenRead(tab,
            new PageRead(PageReadStatus.OK, "", "", "", false, List.of(), false, "D", "", payment, authentication), null));
    }


    /** 요청 앞의 창을 기억한 뒤, 볼 때마다 다음 목록을 보인다. 마지막 목록은 되풀이한다. */
    @SafeVarargs
    private OpenedPaymentWindow after(List<CdpTarget> first, List<CdpTarget>... next) {
        when(tabs.windows(any())).thenReturn(Optional.of(List.of(SHEET, PAY)));
        var before = windows.before(caller).orElseThrow();
        var stub = when(tabs.windows(any())).thenReturn(Optional.of(first));
        for (var each : next) {
            stub = stub.thenReturn(Optional.of(each));
        }
        // 다음 목록이 있을 때만 기다린다. 장비가 느려도 마지막 목록까지 보도록 넉넉히 둔다
        return windows.find(caller, "PAY", before, next.length == 0 ? Duration.ZERO : Duration.ofSeconds(30));
    }


    @Test
    @DisplayName("결제 창이 같은 회사의 인증 창을 열면 그 창을 이어 갈 창으로 고른다")
    void picksWindowOfSameSite() {
        assertThat(after(List.of(SHEET, PAY, AUTH))).isEqualTo(new OpenedPaymentWindow("AUTH", "example.org", false, true));
        verify(tabs, never()).readLeavingAlerts(any(), any(), any());
    }


    @Test
    @DisplayName("창이 조금 늦게 뜨거나 빈 주소로 먼저 떠도 주소가 정해질 때까지 기다려 고른다")
    void waitsForLateWindow() {
        var blank = new CdpTarget("AUTH", "", "about:blank", "PAY");
        assertThat(after(List.of(SHEET, PAY), List.of(SHEET, PAY), List.of(SHEET, PAY, blank), List.of(SHEET, PAY, AUTH)).tab()).isEqualTo("AUTH");
    }


    @Test
    @DisplayName("창 목록을 읽다 오류가 나도 도구를 오류로 끝내지 않는다. 누르기 전이면 읽지 못한 것으로 보고, 누른 뒤면 다음 번에 다시 읽어 새 창을 찾는다")
    void lookupErrorIsUnread() {
        when(tabs.windows(any())).thenThrow(new IllegalStateException("proxy"));
        assertThat(windows.before(caller)).isEmpty();

        doReturn(Optional.of(List.of(SHEET, PAY))).when(tabs).windows(any());
        var before = windows.before(caller).orElseThrow();
        when(tabs.windows(any())).thenThrow(new IllegalStateException("proxy")).thenReturn(Optional.of(List.of(SHEET, PAY, AUTH)));
        assertThat(windows.find(caller, "PAY", before, Duration.ofSeconds(30)).tab()).isEqualTo("AUTH");
    }


    @Test
    @DisplayName("요청 앞에 이미 있던 창은 새 창으로 보지 않는다")
    void ignoresWindowsOpenBefore() {
        when(tabs.windows(any())).thenReturn(Optional.of(List.of(SHEET, PAY, AUTH, AD)));
        var before = windows.before(caller).orElseThrow();
        assertThat(windows.find(caller, "PAY", before, Duration.ZERO)).isEqualTo(new OpenedPaymentWindow(null, "", false, true));
    }


    @Test
    @DisplayName("29,900원 결제 단추가 있는 광고나 본인 인증을 묻는 다른 회사의 광고가 떠도 고르지 않고, 그 도메인의 확인하지 못한 창이 있다고 한다")
    void neverPicksWindowOfOtherSite() {
        shows("AD", true, false);
        assertThat(after(List.of(SHEET, PAY, AD))).as("결제 단추가 있는 광고").isEqualTo(new OpenedPaymentWindow(null, "example.net", true, true));
        shows("AD", false, true);
        assertThat(after(List.of(SHEET, PAY, AD))).as("본인 인증을 묻는 광고").isEqualTo(new OpenedPaymentWindow(null, "example.net", true, true));
        var other = new CdpTarget("AD2", "", "https://promo.example.com/", "PAY");
        assertThat(after(List.of(SHEET, PAY, AD, other))).as("광고 둘").isEqualTo(new OpenedPaymentWindow(null, "example.net, example.com", true, true));
    }


    @Test
    @DisplayName("새 창이 뜨지 않으면 정한 시간까지 되풀이해 보다가 포기하고, 기다리다 중단되면 바로 그만두고 중단을 알린다")
    void givesUpAfterDeadlineOrInterrupt() {
        when(tabs.windows(any())).thenReturn(Optional.of(List.of(SHEET, PAY)));
        var before = windows.before(caller).orElseThrow();
        assertThat(windows.find(caller, "PAY", before, Duration.ofMillis(300))).isEqualTo(new OpenedPaymentWindow(null, "", false, true));
        verify(tabs, atLeast(3)).windows(any());

        clearInvocations(tabs);
        Thread.currentThread().interrupt();
        assertThat(windows.find(caller, "PAY", before, Duration.ofMinutes(5))).isEqualTo(new OpenedPaymentWindow(null, "", false, true));
        assertThat(Thread.interrupted()).as("중단을 삼키지 않는다").isTrue();
        verify(tabs, times(1)).windows(any());
    }


    @Test
    @DisplayName("광고와 인증 창이 함께 뜨면 인증 창을 고르고, 이어 갈 만한 창이 둘이면 어느 것도 고르지 않는다")
    void picksOnlyOneRelatedWindow() {
        assertThat(after(List.of(SHEET, PAY, AD, AUTH)).tab()).isEqualTo("AUTH");
        var other = new CdpTarget("AUTH2", "", "https://auth.example.org/other", "PAY");
        assertThat(after(List.of(SHEET, PAY, AUTH, other))).isEqualTo(new OpenedPaymentWindow(null, "example.org", true, true));
    }


    @Test
    @DisplayName("결제 창이 열지 않았거나 연 창을 알 수 없는 새 창은 같은 회사여도 고르지 않는다")
    void requiresOpenerFromPaymentWindow() {
        for (String opener : List.of("", "T1", "GONE")) {
            var stray = new CdpTarget("AUTH", "", "https://auth.example.org/verify", opener);
            assertThat(after(List.of(SHEET, PAY, stray))).as(opener).isEqualTo(new OpenedPaymentWindow(null, "example.org", true, true));
        }
        var middle = new CdpTarget("MID", "", "https://ads.example.net/", "PAY");
        var nested = new CdpTarget("AUTH", "", "https://auth.example.org/verify", "MID");
        assertThat(after(List.of(SHEET, PAY, middle, nested)).tab()).as("결제 창이 연 창이 또 연 창").isEqualTo("AUTH");
    }


    @Test
    @DisplayName("인증 창을 연 결제 창이 스스로 닫혀도 인증 창을 고른다")
    void picksWindowAfterPaymentWindowClosed() {
        assertThat(after(List.of(SHEET, AUTH))).isEqualTo(new OpenedPaymentWindow("AUTH", "example.org", false, false));
    }


    @Test
    @DisplayName("요청 앞의 창을 읽지 못했으면 새 창을 정하지 않는다")
    void doesNotGuessWithoutReading() {
        when(tabs.windows(any())).thenReturn(Optional.empty());
        assertThat(windows.before(caller)).isEmpty();
        assertThat(windows.find(caller, "PAY", null)).isEqualTo(OpenedPaymentWindow.NONE);
    }
}
