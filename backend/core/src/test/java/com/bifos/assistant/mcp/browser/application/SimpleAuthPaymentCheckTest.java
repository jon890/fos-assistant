package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthRefusal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 간편인증 카드를 띄우기 전에 결제 화면을 거르는지 본다. 화면 읽기와 구매 상태는 대역이다. */
@DisplayName("간편인증의 결제 화면 확인")
class SimpleAuthPaymentCheckTest {

    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserOwnedSites ownedSites = mock(BrowserOwnedSites.class);
    private final BrowserPurchaseGrant purchase = mock(BrowserPurchaseGrant.class);
    private final McpCaller caller = mock(McpCaller.class);
    private final SimpleAuthPaymentCheck check = new SimpleAuthPaymentCheck(tabs, ownedSites, purchase);


    @BeforeEach
    void setUp() {
        when(ownedSites.sites(caller)).thenReturn(Optional.of(List.of()));
    }


    private ScreenRead screen(String tab, boolean payment) {
        PageRead read = new PageRead(PageReadStatus.OK, "www.example.com", "본인 확인", "", false, List.of(), false, "", "", payment);
        ScreenRead screen = new ScreenRead(tab, read, null);
        when(tabs.readLeavingAlerts(any(), any(), any())).thenReturn(screen);
        return screen;
    }


    @Test
    @DisplayName("보통 본인 확인 화면은 받고, 결제 화면은 거절한다")
    void refusesPaymentScreen() {
        screen("T1", false);
        assertThat(check.refusal(caller, "T1")).isEmpty();

        screen("T1", true);
        assertThat(check.refusal(caller, "T1")).contains(SimpleAuthRefusal.PAYMENT);
    }


    @Test
    @DisplayName("결제를 보낸 뒤에 뜬 결제 인증 화면은 거절한다")
    void refusesPaymentAuthentication() {
        ScreenRead screen = screen("T1", false);
        when(purchase.paymentAuthentication(caller, screen)).thenReturn(true);

        assertThat(check.refusal(caller, "T1")).contains(SimpleAuthRefusal.PAYMENT);
    }


    @Test
    @DisplayName("화면을 읽지 못했거나 다른 탭을 읽었거나 등록한 사이트 목록을 모르면 결제 화면이 아닌지 알 수 없어 거절한다")
    void refusesUnknownScreen() {
        when(tabs.readLeavingAlerts(any(), any(), any())).thenReturn(ScreenRead.failed(PageReadStatus.DIALOG_OPEN));
        assertThat(check.refusal(caller, "T1")).contains(SimpleAuthRefusal.UNREADABLE);

        screen("T2", false);
        assertThat(check.refusal(caller, "T1")).contains(SimpleAuthRefusal.UNREADABLE);

        when(ownedSites.sites(caller)).thenReturn(Optional.empty());
        assertThat(check.refusal(caller, "T1")).contains(SimpleAuthRefusal.UNREADABLE);
    }
}
