package com.bifos.assistant.mcp.browser.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserWindows;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.payment.application.port.SentPayments;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 어느 탭이 보낸 결제의 것인지만 본다. 화면의 뜻은 판단({@code settledScreen})이 답한 것으로 둔다. */
class SentPaymentTabsTest {
    private static final String CHECKOUT = "https://shop.example/checkout";
    private static final String ORDERS = "https://shop.example/orders";

    private final BrowserTabControl browser = mock(BrowserTabControl.class);
    private final Payments payments = new Payments();
    private final McpCaller caller = new McpCaller(new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER), mock(AgentExecution.class),
        new McpCallContext("fos-root", "fos-root", "call_1"));
    private final Map<String, BrowserWindow> windows = new HashMap<>();
    private SentPaymentTabs tabs = new SentPaymentTabs(browser, payments);


    /** 결제 하나와 그 주소의 기억이다. */
    private static final class Payments implements SentPayments {
        private State state;
        private String mark;
        private final Set<String> addresses = new HashSet<>();
        private boolean broken;
        private boolean settled;


        @Override
        public List<SentPayment> of(AgentExecution caller) {
            return mark == null || state == null ? List.of() : List.of(new SentPayment(1L, mark, addresses, state));
        }


        @Override
        public void remember(AgentExecution caller, Long rootId, String browser, String address) {
            if (broken) {
                throw new IllegalStateException("db");
            }
            mark = browser;
            addresses.add(address);
        }


        @Override
        public void forget(AgentExecution caller, String address) {
            addresses.remove(address);
        }


        @Override
        public boolean settledScreen(AgentExecution caller, Long rootId, PageRead read) {
            return settled;
        }
    }


    @BeforeEach
    void setUp() {
        payments.state = SentPayments.State.AWAITING;
        when(browser.windows(any())).thenAnswer(call -> Optional.of(new BrowserWindows("B1", new ArrayList<>(windows.values()))));
        window("PAY", CHECKOUT, "");
        window("NEWS", "https://news.example/", "");
    }


    private void window(String id, String url, String opener) {
        windows.put(id, new BrowserWindow(id, "", url, opener));
    }


    private static ScreenRead screen(String tab, String url, String document) {
        return new ScreenRead(tab, new PageRead(PageReadStatus.OK, "", "", "", false, List.of(), false, document), null, url, "1");
    }


    private boolean bound(String tab) {
        String url = windows.get(tab).url();
        return tabs.of(caller, screen(tab, url, tab + url)).isPresent();
    }


    private void pay() {
        tabs.pressing(caller, 1L, screen("PAY", CHECKOUT, "D1"));
    }


    /** 비서가 그 탭에서 주소를 연다. */
    private void open(String tab, String url, String arrived) {
        var before = tabs.leaving(caller);
        window(tab, arrived, "");
        tabs.opened(caller, before, tab, url, arrived);
    }


    @Test
    @DisplayName("보낸 결제가 없으면 창을 묻지 않고, 결제를 보내면 누른 탭만 묶고 그때 있던 다른 탭은 묶지 않는다")
    void bindsPressedTabOnly() {
        assertThat(bound("PAY")).isFalse();
        verify(browser, never()).windows(any());

        pay();

        assertThat(bound("PAY")).isTrue();
        assertThat(bound("NEWS")).isFalse();
        payments.state = null;
        assertThat(bound("PAY")).as("결제를 확인했다").isFalse();
    }


    @Test
    @DisplayName("결제한 탭이 연 창과 누가 열었는지 모르는 늦은 새 창은 묶고, 보통 탭이 연 창과 비서가 주소로 연 창은 묶지 않는다")
    void classifiesNewWindowsByOpener() {
        pay();
        window("POPUP", "https://card.example/auth", "PAY");
        window("NESTED", "https://card.example/keypad", "POPUP");
        window("LATE", "https://card.example/app", "GONE");
        window("ARTICLE", "https://news.example/1", "NEWS");
        assertThat(List.of("POPUP", "NESTED", "LATE")).allMatch(this::bound);
        assertThat(bound("ARTICLE")).isFalse();

        open("OPENED", ORDERS, ORDERS);
        assertThat(bound("OPENED")).isFalse();
    }


    @Test
    @DisplayName("묶인 탭은 다른 주소로 떠났을 때만 풀리고, 같은 주소를 다시 열거나 되돌아오면 풀리지 않으며, 풀린 탭이 기억한 주소로 가면 다시 묶인다")
    void leavesOnlyToAnotherAddress() {
        pay();
        open("PAY", CHECKOUT + "/#pay", CHECKOUT);
        assertThat(bound("PAY")).as("같은 주소").isTrue();
        open("PAY", ORDERS, CHECKOUT);
        assertThat(bound("PAY")).as("되돌아왔다").isTrue();

        open("PAY", ORDERS, ORDERS);
        assertThat(bound("PAY")).as("주문 내역으로 떠났다").isFalse();
        open("PAY", CHECKOUT, CHECKOUT);
        assertThat(bound("PAY")).as("결제 화면으로 돌아왔다").isTrue();
        window("NEWS", CHECKOUT, "");
        assertThat(bound("NEWS")).as("보통 탭이 결제 화면으로 갔다").isTrue();
    }


    @Test
    @DisplayName("서버가 다시 뜨면 탭의 연결을 몰라 모두 묶고, 다른 주소로 떠난 탭과 새로 연 탭은 풀며, 창을 확인하지 못하면 묶는다")
    void bindsEveryTabAfterRestart() {
        pay();
        tabs = new SentPaymentTabs(browser, payments);
        assertThat(List.of("PAY", "NEWS")).allMatch(this::bound);

        open("NEWS", "https://news.example/2", "https://news.example/2");
        assertThat(bound("NEWS")).isFalse();
        open("NEW", ORDERS, ORDERS);
        assertThat(bound("NEW")).isFalse();

        when(browser.windows(any())).thenThrow(new IllegalStateException("unreachable"));
        assertThat(tabs.of(caller, screen("UNSEEN", "https://card.example/", "D9"))).isPresent();
    }


    @Test
    @DisplayName("판단이 주문 내역이나 완료라고 하면 그 문서만 풀고 주소를 잊으며, 다른 문서로 바뀌면 다시 묶여 한 번 더 판단한다")
    void releasesJudgedDocumentOnly() {
        pay();
        window("PAY", ORDERS, "");
        var orders = screen("PAY", ORDERS, "D2");
        var payment = tabs.of(caller, orders).orElseThrow();
        assertThat(tabs.release(caller, payment, orders)).as("판단이 진행 중이라고 했다").isFalse();
        assertThat(tabs.of(caller, orders)).isPresent();

        payments.settled = true;
        assertThat(tabs.release(caller, payment, orders)).isTrue();
        assertThat(tabs.of(caller, orders)).isEmpty();
        assertThat(payments.addresses).as("결제 화면의 주소만 남는다").hasSize(1);
        window("DETAIL", ORDERS + "/1", "PAY");
        assertThat(bound("DETAIL")).as("푼 화면이 연 창").isFalse();

        assertThat(tabs.of(caller, "PAY", ORDERS, null)).as("확인 창에 막혀 문서를 모른다").isPresent();
        assertThat(tabs.of(caller, orders)).isEmpty();
        assertThat(tabs.of(caller, screen("PAY", ORDERS + "?month=3", "D3"))).as("기간을 바꿔 새 문서가 떴다").isPresent();
    }


    @Test
    @DisplayName("주문 내역으로 판단해 푼 탭이 다른 화면으로 옮겨 간 뒤 읽지 않고 떠나도, 옮겨 간 화면의 주소를 기억해 그 주소로 간 탭을 묶는다")
    void remembersAddressAfterReleasedTabMoved() {
        pay();
        window("PAY", ORDERS, "");
        var orders = screen("PAY", ORDERS, "D2");
        payments.settled = true;
        assertThat(tabs.release(caller, tabs.of(caller, orders).orElseThrow(), orders)).isTrue();

        window("PAY", "https://card.example/auth", "");
        open("PAY", "https://news.example/2", "https://news.example/2");
        assertThat(bound("PAY")).isFalse();

        open("PAY", "https://card.example/auth", "https://card.example/auth");
        assertThat(bound("PAY")).isTrue();
        window("NEWS", ORDERS, "");
        assertThat(bound("NEWS")).as("판단으로 푼 주소는 기억하지 않는다").isFalse();
    }


    @Test
    @DisplayName("누를 탭의 주소를 모르거나 적지 못하면 예외이고 묶지 않아, 부르는 쪽이 결제 단추를 누르지 않는다")
    void failsBeforePressingWhenNotRecorded() {
        assertThatThrownBy(() -> tabs.pressing(caller, 1L, screen("PAY", "", "D1"))).isInstanceOf(IllegalStateException.class);
        payments.broken = true;
        assertThatThrownBy(this::pay).isInstanceOf(IllegalStateException.class);
        clearInvocations(browser);
        assertThat(bound("PAY")).isFalse();
    }


    @Test
    @DisplayName("결제되지 않았다고 확인한 동안은 묶지 않고, 그 확인을 되돌리면 떠나지 않은 탭을 다시 묶는다")
    void followsUnpaidRecord() {
        pay();
        payments.state = SentPayments.State.UNPAID;
        assertThat(bound("PAY")).isFalse();
        payments.state = SentPayments.State.CLOSED;
        assertThat(bound("PAY")).isTrue();
    }
}
