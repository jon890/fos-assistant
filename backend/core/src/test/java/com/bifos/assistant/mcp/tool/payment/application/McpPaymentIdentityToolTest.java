package com.bifos.assistant.mcp.tool.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentWindow;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.simpleauth.application.dto.PaymentDocument;
import com.bifos.assistant.browser.simpleauth.application.dto.PaymentIdentityReady;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.login.application.dto.PaymentIdentityOutcome;
import com.bifos.assistant.browser.simpleauth.application.PaymentIdentities;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.PaymentTabResult;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.tool.payment.application.dto.OpenedPaymentWindow;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("간편결제 창의 본인 정보 도구")
class McpPaymentIdentityToolTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CurrentUser USER = new CurrentUser(7L, "u@example.com", "u", 1L, UserRole.MEMBER);
    private static final BrowserKey BROWSER = BrowserKeys.browser(7L);
    private static final Instant SINCE = Instant.parse("2026-12-10T00:00:00Z");
    private final McpBrowserTabTools browser = mock(McpBrowserTabTools.class);
    private final BrowserPurchaseGrant purchase = mock(BrowserPurchaseGrant.class);
    private final PaymentIdentities identities = mock(PaymentIdentities.class);
    private final SimpleAuthRequests requests = mock(SimpleAuthRequests.class);
    private final PaymentOpenedWindows windows = mock(PaymentOpenedWindows.class);
    private final McpPaymentIdentityTool tool = new McpPaymentIdentityTool(browser, purchase, identities, requests, windows);
    private final McpCaller caller = mock(McpCaller.class);


    @BeforeEach
    void setUp() {
        var execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(99L);
        when(caller.originExecution()).thenReturn(execution);
        when(caller.user()).thenReturn(USER);
        when(caller.browserKey()).thenReturn(BROWSER);
        when(purchase.usesChoice(caller)).thenReturn(true);
        when(purchase.attended(caller)).thenReturn(true);
        when(browser.screenHandoffScope(caller)).thenReturn(Optional.empty());
        when(purchase.assignedOrder(caller)).thenReturn(Optional.of(new PaymentWindow("www.example.com", "ORDER")));
        when(browser.choicePaymentWindow(caller)).thenReturn(new PaymentTabResult("PAY", null, "2"));
        when(purchase.submittedSince(caller)).thenReturn(Optional.of(SINCE));
        var claimed = new AtomicBoolean();
        when(purchase.claimPaymentWindow(caller)).thenAnswer(call -> claimed.compareAndSet(false, true) ? Optional.of("example.com") : Optional.empty());
        doAnswer(call -> {
            claimed.set(false);
            return null;
        }).when(purchase).releasePaymentWindow(caller);
        when(purchase.handPaymentWindow(eq(caller), anyString(), anyBoolean())).thenReturn(true);
        when(purchase.handOpenedWindow(eq(caller), anyString())).thenReturn(true);
        when(purchase.handBesideWindow(eq(caller), anyString(), anyString())).thenReturn(true);
        when(windows.find(any(), any(), any())).thenReturn(OpenedPaymentWindow.NONE);
    }


    private String call(String arguments) {
        return tool.call(caller, McpPaymentIdentityTool.callOf(JSON.readTree(arguments)).orElseThrow()).toString();
    }


    private static final String FILL = "{\"fields\":[{\"ref\":\"e1\",\"kind\":\"phone\"},{\"ref\":\"e2\",\"kind\":\"birth6\"}],\"submit\":\"e3\"}";


    @Test
    @DisplayName("제출 전에 저장한 값이 있으면 준비됐다고 하고, 없으면 제출하지 않고 대화의 카드로 받게 한다")
    void preparesBeforeSubmission() {
        when(identities.check(7L, 99L, "example.com")).thenReturn(PaymentIdentityReady.READY);
        assertThat(call("{}")).contains("ready");
        verify(purchase).identityReady(caller, "example.com");
        verify(requests, never()).saveForPayment(any(), any(), any(), any());

        clearInvocations(purchase);
        when(identities.check(7L, 99L, "example.com")).thenReturn(PaymentIdentityReady.MISSING);
        when(requests.saveForPayment(USER, 99L, "ORDER", "www.example.com")).thenReturn(SimpleAuthRequests.REQUESTED, SimpleAuthRequests.CLOSED);
        assertThat(call("{}")).contains("identity_requested", "제출하지 않고");
        assertThat(call("{}")).as("사람이 카드를 닫았다").contains("unavailable", "handoff=true");
        verify(purchase, never()).identityReady(any(), any());
    }


    @Test
    @DisplayName("읽기만 하는 일이면 구매를 승인받았는지 보기 전에 읽기 전용 거절을 돌려준다")
    void readOnlyRefusalComesFirst() {
        when(browser.screenHandoffScope(caller)).thenReturn(Optional.of(Map.of("status", "read_only")));
        when(purchase.usesChoice(caller)).thenReturn(false);
        assertThat(call("{}")).contains("read_only");
        assertThat(call(FILL)).contains("read_only");
        verifyNoInteractions(identities, requests);
    }


    @Test
    @DisplayName("승인받은 주문서가 없거나 마지막 선택으로 맡긴 구매가 아니거나 사람이 연 대화가 아니면 저장한 값을 보지도, 본인 정보 카드를 띄우지도 않는다")
    void refusesWithoutApprovedPurchase() {
        when(purchase.assignedOrder(caller)).thenReturn(Optional.empty());
        assertThat(call("{}")).contains("refused");
        when(purchase.assignedOrder(caller)).thenReturn(Optional.of(new PaymentWindow("www.example.com", "ORDER")));
        when(purchase.attended(caller)).thenReturn(false);
        assertThat(call("{}")).as("사람이 보고 있지 않은 실행").contains("refused");
        assertThat(call(FILL)).contains("refused");
        verify(requests, never()).saveForPayment(any(), any(), any(), any());
        when(purchase.attended(caller)).thenReturn(true);
        when(purchase.usesChoice(caller)).thenReturn(false);
        assertThat(call(FILL)).contains("refused");
        verify(identities, never()).check(any(), any(), any());
        verify(identities, never()).request(any(), any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("승인한 제출이 연 창이 아니면 아무 값도 넣지 않는다")
    void refusesOtherWindow() {
        when(browser.choicePaymentWindow(caller)).thenReturn(new PaymentTabResult(null, "승인한 결제가 연 창이 아니다"));
        assertThat(call(FILL)).contains("refused");
        verify(identities, never()).request(any(), any(), any(), any(), any(), any(), any());
        verify(purchase, never()).handPaymentWindow(any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("새 창을 두고 주문서를 보며 값을 넣으라고 하면 그 화면을 넘기지 않고 옮겨 읽게 하고, 넘기라고 하면 넘긴다")
    void keepsPaymentTabWhenLookingElsewhere() {
        when(browser.choicePaymentWindow(caller)).thenReturn(new PaymentTabResult("ORDER", null));
        when(purchase.besidePaymentTab(caller, "ORDER")).thenReturn(true);
        assertThat(call(FILL)).contains("refused", "그 창으로 옮겨");
        verify(purchase, never()).handPaymentWindow(any(), any(), anyBoolean());
        verify(identities, never()).request(any(), any(), any(), any(), any(), any(), any());

        assertThat(call("{\"handoff\":true}")).contains("handed_off");
        verify(purchase).handPaymentWindow(caller, "ORDER", false);
    }


    @Test
    @DisplayName("요청했으면 앱 승인을 기다리는 넘기기로, 모르거나 사람이 할 칸이 있거나 결제 창인지 확실하지 않으면 화면 넘기기로 넘긴다")
    void handsOverByOutcome() {
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.REQUESTED);
        assertThat(call(FILL)).contains("approval_requested");
        verify(purchase).handPaymentWindow(caller, "PAY", true);

        for (var outcome : List.of(PaymentIdentityOutcome.UNSURE, PaymentIdentityOutcome.UNFIT, PaymentIdentityOutcome.NO_IDENTITY)) {
            purchase.releasePaymentWindow(caller);
            clearInvocations(purchase);
            doReturn(outcome).when(identities).request(any(), any(), any(), any(), any(), any(), any());
            assertThat(call(FILL)).as(outcome.name()).contains("handed_off",
                outcome == PaymentIdentityOutcome.UNSURE ? "다시 요청하지 않는다" : "아무 값도 넣지 않았다");
            verify(purchase).handPaymentWindow(caller, "PAY", false);
            verify(purchase, never()).releasePaymentWindow(caller);
        }

        purchase.releasePaymentWindow(caller);
        doThrow(new IllegalStateException("lost")).when(identities).request(any(), any(), any(), any(), any(), any(), any());
        assertThat(call(FILL)).as("결과를 모르면 다시 보내지 않고 넘긴다").contains("handed_off", "다시 요청하지 않는다");

        purchase.releasePaymentWindow(caller);
        clearInvocations(purchase, identities);
        when(browser.choicePaymentWindow(caller)).thenReturn(new PaymentTabResult("PAY", null));
        assertThat(call(FILL)).as("결제 창인지 확실하지 않다").contains("handed_off", "확실하지 않아 아무 값도 넣지 않았다");
        verify(identities, never()).request(any(), any(), any(), any(), any(), any(), any());

        purchase.releasePaymentWindow(caller);
        assertThat(call("{\"handoff\":true}")).contains("handed_off");
    }


    @Test
    @DisplayName("요청한 뒤 새 창이 떴으면 결제 창이 아니라 그 창을 넘기고, 앱에서 승인하라고 하지 않고 새로 뜬 창에서 이어 가게 한다")
    void handsOverOpenedWindow() {
        when(windows.find(eq(caller), eq("PAY"), any())).thenReturn(new OpenedPaymentWindow("AUTH", "example.org", false, true));
        for (var outcome : List.of(PaymentIdentityOutcome.REQUESTED, PaymentIdentityOutcome.UNSURE)) {
            purchase.releasePaymentWindow(caller);
            clearInvocations(purchase, identities);
            doReturn(outcome).when(identities).request(any(), any(), any(), any(), any(), any(), any());

            assertThat(call(FILL)).as(outcome.name()).contains("window_opened", "새로 뜬 창에서 이어", "example.org", "다시 요청하지 않는다")
                .doesNotContain("approval_requested", "휴대폰의 결제 앱에서 승인한 뒤");
            verify(purchase).handOpenedWindow(caller, "AUTH");
            verify(purchase, never()).handPaymentWindow(any(), any(), anyBoolean());

            assertThat(call(FILL)).as("다시 불러도 값을 넣거나 요청하지 않는다").contains("refused");
            verify(identities, times(1)).request(any(), any(), any(), any(), any(), any(), any());
        }
    }


    @Test
    @DisplayName("요청됐는지 모르고 새 창이 결제 창을 가렸어도 그 창을 찾아 넘기고, 넘기지 못하면 주문 내역으로 확인하게 한다")
    void findsOpenedWindowWhenOutcomeUnknown() {
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.UNSURE);
        when(browser.choicePaymentWindow(caller)).thenReturn(new PaymentTabResult("PAY", null, "2"), new PaymentTabResult(null, "결제 창이 아니다"));
        when(windows.find(eq(caller), eq("PAY"), any())).thenReturn(new OpenedPaymentWindow("AUTH", "example.org", false, true));
        when(purchase.handOpenedWindow(caller, "AUTH")).thenReturn(false);

        assertThat(call(FILL)).contains("checking_orders", "새 창(example.org)", "주문 내역으로 결과를 확인한다", "다시 요청하지 않는다");
    }


    @Test
    @DisplayName("새 창이 광고처럼 결제와 이어졌는지 모르는 창이면 카드는 결제 창을 가리키고, 그 창이 떴다고 함께 알린다")
    void keepsPaymentWindowBesideUnrelatedWindow() {
        when(windows.find(eq(caller), eq("PAY"), any())).thenReturn(new OpenedPaymentWindow(null, "example.net", true, true));
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.REQUESTED, PaymentIdentityOutcome.UNSURE);

        assertThat(call(FILL)).contains("approval_requested", "앱에서 승인", "다른 창(example.net)", "확인하지 못했다", "승인 요청이 갔을 수 있다");
        verify(purchase).handBesideWindow(caller, "PAY", "example.net");

        purchase.releasePaymentWindow(caller);
        when(browser.choicePaymentWindow(caller)).thenReturn(new PaymentTabResult("PAY", null, "2"), new PaymentTabResult(null, "결제 창이 아니다"));
        assertThat(call(FILL)).as("광고가 결제 창을 가렸다").contains("handed_off", "다른 창(example.net)");
        verify(purchase, times(2)).handBesideWindow(caller, "PAY", "example.net");
        verify(purchase, never()).handOpenedWindow(any(), any());
    }


    @Test
    @DisplayName("요청됐는지 모른 채 새 창을 기다리는 동안 결제 창이 닫히면, 닫힌 창을 넘기지 않고 주문 내역으로 확인하게 한다")
    void checksPaymentWindowAfterWaiting() {
        var open = new AtomicBoolean(true);
        when(browser.choicePaymentWindow(caller)).thenAnswer(call -> open.get() ? new PaymentTabResult("PAY", null, "2") : new PaymentTabResult(null, "결제 창이 아니다"));
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.UNSURE);
        when(windows.find(eq(caller), eq("PAY"), any())).thenAnswer(call -> {
            open.set(false);
            return new OpenedPaymentWindow(null, "example.net", true, false);
        });

        assertThat(call(FILL)).contains("checking_orders", "다시 요청하거나 결제 단추를 누르지 않는다", "다른 창(example.net)");
        verify(purchase, never()).handPaymentWindow(any(), any(), anyBoolean());
        verify(purchase, never()).handBesideWindow(any(), any(), any());
        verify(purchase).leavePaymentWindow(caller);
    }


    @Test
    @DisplayName("아무 값도 보내지 않은 것이 확실할 때만 다시 부를 수 있고, 보냈는지 모르면 넘기지 못했어도 다시 보내지 않는다")
    void allowsAnotherCallOnlyWhenNothingWasSent() {
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.INVALID, PaymentIdentityOutcome.UNREADABLE,
            PaymentIdentityOutcome.UNSURE);
        when(purchase.handPaymentWindow(eq(caller), anyString(), anyBoolean())).thenReturn(false);

        assertThat(call(FILL)).contains("refused", "한 번만 다시");
        assertThat(call(FILL)).contains("refused", "한 번만 다시");
        assertThat(call(FILL)).contains("다시 요청하지 않는다");
        assertThat(call(FILL)).contains("refused", "다시 부르지 않고");
        verify(identities, times(3)).request(any(), any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("보낸 뒤 사람이 브라우저를 가져가 결제 창을 볼 수 없어도 오류로 끝나지 않고, 다시 요청하지 말고 주문 내역으로 확인하라고 한다")
    void checksOrdersWhenHumanHoldsBrowserAfterSending() {
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.UNSURE);
        when(browser.choicePaymentWindow(caller)).thenReturn(new PaymentTabResult("PAY", null, "2"))
            .thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "human"));

        assertThat(call(FILL)).contains("checking_orders", "다시 요청하거나 결제 단추를 누르지 않는다");
        verify(purchase).leavePaymentWindow(caller);
    }


    @Test
    @DisplayName("창 목록 조회가 계속 오류여도, 값을 보내지 못했으면 이어서 사람에게 넘길 수 있고, 요청을 보냈으면 앱 승인 카드로 끝나며 다시 요청하지 말라고 한다")
    void windowLookupErrorKeepsHandoffAndApproval() {
        var tabs = mock(BrowserTabControl.class);
        when(tabs.windows(any())).thenThrow(new IllegalStateException("proxy"));
        var real = new McpPaymentIdentityTool(browser, purchase, identities, requests, new PaymentOpenedWindows(tabs));
        var fill = McpPaymentIdentityTool.callOf(JSON.readTree(FILL)).orElseThrow();
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.UNREADABLE, PaymentIdentityOutcome.REQUESTED);

        assertThat(real.call(caller, fill).toString()).contains("refused", "한 번만 다시");
        assertThat(real.call(caller, fill).toString()).contains("approval_requested", "다시 요청하지 않는다");
        verify(purchase).handPaymentWindow(caller, "PAY", true);

        purchase.releasePaymentWindow(caller);
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.INVALID);
        assertThat(real.call(caller, fill).toString()).contains("refused");
        assertThat(real.call(caller, McpPaymentIdentityTool.callOf(JSON.readTree("{\"handoff\":true}")).orElseThrow()).toString()).contains("handed_off");
    }


    @Test
    @DisplayName("보낸 뒤 브라우저를 찾다 오류가 나도 도구 오류로 끝나지 않고, 다시 요청하지 말고 주문 내역으로 확인하라고 한다")
    void checksOrdersWhenBrowserLookupFailsAfterSending() {
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.UNSURE);
        when(browser.choicePaymentWindow(caller)).thenReturn(new PaymentTabResult("PAY", null, "2")).thenThrow(new IllegalStateException("proxy"));

        assertThat(call(FILL)).contains("checking_orders", "다시 요청하거나 결제 단추를 누르지 않는다");
        verify(purchase).leavePaymentWindow(caller);
    }


    @Test
    @DisplayName("보내기 전에 사람이 브라우저를 가져갔으면 넘기거나 다시 보내지 않고 사용자를 기다리게 하며, 차례를 돌려줘 이어 갈 수 있다")
    void waitsWhenHumanTookBrowserBeforeSending() {
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.TAKEN, PaymentIdentityOutcome.REQUESTED);

        Map<String, Object> held = Map.of("status", "human_held");
        when(browser.humanHeld(caller, "결제 창에 아무 값도 넣지 않았다")).thenReturn(held);

        assertThat(call(FILL)).as("멈춘 일을 적는 공통 답을 쓴다").isEqualTo(held.toString());
        verify(purchase, never()).handPaymentWindow(any(), any(), anyBoolean());
        assertThat(call(FILL)).contains("approval_requested");
    }


    @Test
    @DisplayName("결제 창을 확인하기 전에 멈췄으면 그 답을 그대로 돌려주고, 요청한 뒤에 멈췄으면 다시 요청하지 말라는 말과 여기서 끝내라는 말을 함께 한다")
    void passesStoppedAnswer() {
        var stopped = new PaymentTabResult(null, null, Map.of("status", "taken"));
        when(browser.choicePaymentWindow(caller)).thenReturn(stopped, new PaymentTabResult("PAY", null, "2"), stopped);
        assertThat(call(FILL)).isEqualTo(stopped.stopped().toString());
        verifyNoInteractions(identities);
        verify(purchase, never()).claimPaymentWindow(any());

        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.UNSURE);
        assertThat(call(FILL)).contains("checking_orders", "다시 요청하거나 결제 단추를 누르지 않는다", "여기서 짧게 끝내고");
    }


    @Test
    @DisplayName("요청됐는지 모르는데 결제 창이 닫혔으면 닫힌 화면을 넘기지 않고, 다시 요청하지 말고 주문 내역으로 확인하라고 한다")
    void checksOrdersWhenWindowClosedWhilePressing() {
        when(identities.request(eq(BROWSER), eq(99L), eq("example.com"), eq(new PaymentDocument("PAY", "2", SINCE)), any(), any(), eq("e3"))).thenReturn(PaymentIdentityOutcome.UNSURE);
        when(browser.choicePaymentWindow(caller)).thenReturn(new PaymentTabResult("PAY", null, "2"), new PaymentTabResult(null, "결제 창이 아니다"));

        assertThat(call(FILL)).contains("checking_orders", "다시 요청하거나 결제 단추를 누르지 않는다", "주문 내역으로 결과를 확인한다");
        verify(purchase).leavePaymentWindow(caller);
        verify(purchase, never()).handPaymentWindow(any(), any(), anyBoolean());
        verify(identities, times(1)).request(any(), any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("결제 창에 필수 약관이 있어도 사람에게 넘기지 않고 그 체크 칸을 칸과 함께 받는다")
    void takesRequiredTerms() {
        assertThat(McpPaymentIdentityTool.callOf(JSON.readTree(FILL.substring(0, FILL.length() - 1) + ",\"agree\":[\"e4\",\"e5\"]}")))
            .hasValueSatisfying(call -> assertThat(call.agree()).containsExactly("e4", "e5"));
        for (String wrong : new String[] {"{\"agree\":[\"e4\"]}", "{\"handoff\":true,\"agree\":[\"e4\"]}", FILL.substring(0, FILL.length() - 1) + ",\"agree\":[]}",
            FILL.substring(0, FILL.length() - 1) + ",\"agree\":[\"이용약관\"]}"}) {
            assertThat(McpPaymentIdentityTool.callOf(JSON.readTree(wrong))).as(wrong).isEmpty();
        }
        when(identities.request(any(), any(), any(), any(), any(), eq(List.of("e4")), any())).thenReturn(PaymentIdentityOutcome.REQUESTED);
        assertThat(call(FILL.substring(0, FILL.length() - 1) + ",\"agree\":[\"e4\"]}")).contains("approval_requested", "약관의 이름");
        assertThat(McpPaymentIdentityTool.definition().get("description").toString()).contains("agree", "필수 약관").doesNotContain("새로 동의할 약관");
    }


    @Test
    @DisplayName("본인 정보 값, 모르는 칸 종류, 칸과 넘기기를 함께 적은 인자는 받지 않는다")
    void rejectsValuesAndUnknownKinds() {
        for (String wrong : new String[] {
            "{\"fields\":[{\"ref\":\"e1\",\"kind\":\"phone\",\"value\":\"x\"}],\"submit\":\"e3\"}",
            "{\"fields\":[{\"ref\":\"e1\",\"kind\":\"password\"}],\"submit\":\"e3\"}",
            "{\"fields\":[],\"submit\":\"e3\"}", "{\"submit\":\"e3\"}", "{\"handoff\":false}",
            FILL.substring(0, FILL.length() - 1) + ",\"handoff\":true}"}) {
            assertThat(McpPaymentIdentityTool.callOf(JSON.readTree(wrong))).as(wrong).isEmpty();
        }
    }


    @Test
    @DisplayName("같은 결제 창에 요청을 동시에 두 번 부르면 한 번만 보낸다")
    void sendsOnceWhenCalledTwiceAtOnce() throws Exception {
        var sending = new CountDownLatch(1);
        var second = new CountDownLatch(1);
        when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            sending.countDown();
            second.await(3, TimeUnit.SECONDS);
            return PaymentIdentityOutcome.REQUESTED;
        });
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(() -> call(FILL));
            assertThat(sending.await(3, TimeUnit.SECONDS)).isTrue();
            String again = call(FILL);
            second.countDown();
            assertThat(first.get(3, TimeUnit.SECONDS)).contains("approval_requested");
            assertThat(again).contains("refused");
        }
        verify(identities, times(1)).request(any(), any(), any(), any(), any(), any(), any());
    }
}
