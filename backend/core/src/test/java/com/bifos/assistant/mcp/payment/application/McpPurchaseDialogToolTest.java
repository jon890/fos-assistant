package com.bifos.assistant.mcp.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.DialogAnswer;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("맡긴 구매의 확인 창에 답하는 도구")
class McpPurchaseDialogToolTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String EXTEND = "결제 가능 시간이 1분 남았습니다.\n5분 연장하시겠습니까?";
    private final McpBrowserTabTools browser = mock(McpBrowserTabTools.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserPurchaseGrant purchase = mock(BrowserPurchaseGrant.class);
    private final McpPurchaseDialogTool tool = new McpPurchaseDialogTool(browser, tabs, purchase);
    private final McpCaller caller = mock(McpCaller.class);
    private static final BrowserKey BROWSER = BrowserKeys.browser(7L);


    @BeforeEach
    void setUp() {
        when(caller.user()).thenReturn(new CurrentUser(7L, "u@example.com", "u", 1L, UserRole.MEMBER));
        when(caller.browserKey()).thenReturn(BROWSER);
        when(browser.screenHandoffScope(caller)).thenReturn(Optional.empty());
        when(purchase.answersDialog(caller, "PAY")).thenReturn(true);
        when(tabs.answerDialog(any(), any(), any(), anyString(), anyString(), anyBoolean())).thenReturn(DialogAnswer.ANSWERED);
        shows("confirm", EXTEND);
    }


    private void shows(String kind, String message) {
        var screen = new ScreenRead("PAY", PageRead.failed(PageReadStatus.DIALOG_OPEN), null).with(new PageDialogs(new PageDialog(kind, message), List.of()));
        when(browser.onPurchaseDialog(eq(caller), any())).thenAnswer(call -> {
            BiFunction<ScreenRead, List<OwnedSite>, Object> answer = call.getArgument(1);
            return Optional.of(answer.apply(screen, List.of()));
        });
    }


    private String call(String message, boolean accept, boolean confirms) {
        var arguments = JSON.valueToTree(Map.of("message", message, "accept", accept, "confirms_payment", confirms));
        return tool.call(caller, McpPurchaseDialogTool.callOf(arguments).orElseThrow()).toString();
    }


    private void neverAnswered() {
        verify(tabs, never()).answerDialog(any(), any(), any(), anyString(), anyString(), anyBoolean());
    }


    @Test
    @DisplayName("결제 시간을 연장하겠냐는 창은 비서가 읽은 글로 수락하고 화면을 다시 읽어 이어 간다")
    void extendsPaymentTime() {
        assertThat(call("결제 가능 시간이 1분 남았습니다. 5분 연장하시겠습니까?", true, false)).contains("accepted", "browser_page_read");

        verify(tabs).answerDialog(eq(BROWSER), any(), any(), eq("PAY"), eq(EXTEND), eq(true));
        verify(purchase, never()).claimConfirmation(any());
    }


    @Test
    @DisplayName("결제를 확정하는 창은 승인한 제출 뒤에만 수락하고, 취소는 언제나 할 수 있다")
    void confirmsPaymentOnlyAfterSubmission() {
        shows("confirm", "결제하시겠습니까?");
        assertThat(call("결제하시겠습니까?", true, true)).contains("refused", "승인한 제출 뒤");
        neverAnswered();

        assertThat(call("결제하시겠습니까?", false, true)).contains("dismissed");
        when(purchase.claimConfirmation(caller)).thenReturn(true);
        assertThat(call("결제하시겠습니까?", true, true)).contains("accepted");
    }


    @Test
    @DisplayName("제출한 뒤에는 확정 창이 아니라고 적은 수락도 한 번으로 세고, 답하지 못한 것이 확실할 때만 그 한 번을 돌려준다")
    void countsEveryAcceptAfterSubmission() {
        when(purchase.awaitingPayment(caller)).thenReturn(true);
        assertThat(call(EXTEND, true, false)).as("한 번을 이미 썼다").contains("refused");
        neverAnswered();
        assertThat(call(EXTEND, false, false)).as("취소는 세지 않는다").contains("dismissed");

        when(purchase.claimConfirmation(caller)).thenReturn(true);
        when(tabs.answerDialog(any(), any(), any(), anyString(), anyString(), anyBoolean())).thenReturn(DialogAnswer.UNSURE);
        assertThat(call(EXTEND, true, false)).contains("refused");
        verify(purchase, never()).allowConfirmation(any());
        when(tabs.answerDialog(any(), any(), any(), anyString(), anyString(), anyBoolean())).thenReturn(DialogAnswer.NOT_ANSWERED);
        assertThat(call(EXTEND, true, false)).contains("refused");
        verify(purchase).allowConfirmation(caller);
    }


    @Test
    @DisplayName("맡긴 탭이 아니거나 글이 달라졌거나 확인과 취소를 고르는 창이 아니면 답하지 않고 넘길 길을 알린다")
    void refusesOtherDialogs() {
        assertThat(call("멤버십에 가입하시겠습니까?", true, false)).contains("refused", "글과 다르다");
        shows("prompt", EXTEND);
        assertThat(call(EXTEND, true, false)).contains("refused", "browser_handoff");
        shows("confirm", EXTEND);
        when(purchase.answersDialog(caller, "PAY")).thenReturn(false);
        assertThat(call(EXTEND, true, false)).contains("refused", "browser_handoff");
        neverAnswered();
        when(browser.onPurchaseDialog(eq(caller), any())).thenReturn(Optional.empty());
        assertThat(call(EXTEND, true, false)).contains("refused", "답할 확인 창이 없다");
    }


    @Test
    @DisplayName("답이 갔는지 모르면 다시 보내지 말고 화면을 확인하게 하며, 인자가 빠지면 받지 않는다")
    void doesNotRepeatUnsureAnswer() {
        when(tabs.answerDialog(any(), any(), any(), anyString(), anyString(), anyBoolean())).thenReturn(DialogAnswer.UNSURE);
        assertThat(call(EXTEND, true, false)).contains("refused", "다시 보내지 않는다");
        assertThat(McpPurchaseDialogTool.callOf(JSON.readTree("{\"message\":\"글\",\"accept\":true}"))).isEmpty();
        assertThat(McpPurchaseDialogTool.callOf(JSON.readTree("{\"message\":\"\",\"accept\":true,\"confirms_payment\":false}"))).isEmpty();
    }
}
