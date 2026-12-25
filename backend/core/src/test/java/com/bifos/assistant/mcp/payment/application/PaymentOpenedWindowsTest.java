package com.bifos.assistant.mcp.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.payment.application.dto.OpenedPaymentWindow;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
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
    @DisplayName("요청 앞에 이미 있던 창은 새 창으로 보지 않는다")
    void ignoresWindowsOpenBefore() {
        when(tabs.windows(any())).thenReturn(Optional.of(List.of(SHEET, PAY, AUTH, AD)));
        var before = windows.before(caller).orElseThrow();
        assertThat(windows.find(caller, "PAY", before, Duration.ZERO)).isEqualTo(new OpenedPaymentWindow(null, "", false, true));
    }


    @Test
    @DisplayName("다른 회사의 창은 결제나 본인 인증 화면으로 읽힐 때만 고르고, 광고면 고르지 않고 확인하지 못한 창이 있다고 한다")
    void readsWindowOfOtherSite() {
        assertThat(after(List.of(SHEET, PAY, AD))).isEqualTo(new OpenedPaymentWindow(null, "example.net", true, true));

        shows("AD", false, true);
        assertThat(after(List.of(SHEET, PAY, AD))).isEqualTo(new OpenedPaymentWindow("AD", "example.net", false, true));
        shows("AD", true, false);
        assertThat(after(List.of(SHEET, PAY, AD)).tab()).isEqualTo("AD");
        shows("PAY", true, true);
        assertThat(after(List.of(SHEET, PAY, AD))).as("읽은 화면이 그 창이 아니다").isEqualTo(new OpenedPaymentWindow(null, "example.net", true, true));
    }


    @Test
    @DisplayName("광고와 인증 창이 함께 뜨면 인증 창을 고르고, 이어 갈 만한 창이 둘이면 어느 것도 고르지 않는다")
    void picksOnlyOneRelatedWindow() {
        assertThat(after(List.of(SHEET, PAY, AD, AUTH)).tab()).isEqualTo("AUTH");
        var other = new CdpTarget("AUTH2", "", "https://auth.example.org/other", "PAY");
        assertThat(after(List.of(SHEET, PAY, AUTH, other))).isEqualTo(new OpenedPaymentWindow(null, "", true, true));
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
    @DisplayName("요청 앞의 창을 읽지 못했으면 새 창을 정하지 않고, 사람이 브라우저를 가져가 읽지 못한 창은 결제 창으로 보지 않는다")
    void doesNotGuessWithoutReading() {
        when(tabs.windows(any())).thenReturn(Optional.empty());
        assertThat(windows.before(caller)).isEmpty();
        assertThat(windows.find(caller, "PAY", null)).isEqualTo(OpenedPaymentWindow.NONE);

        when(tabs.readLeavingAlerts(any(), any(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "human"));
        assertThat(after(List.of(SHEET, PAY, AD))).isEqualTo(new OpenedPaymentWindow(null, "example.net", true, true));
    }
}
