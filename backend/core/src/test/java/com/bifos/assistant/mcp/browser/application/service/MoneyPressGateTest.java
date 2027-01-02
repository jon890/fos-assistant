package com.bifos.assistant.mcp.browser.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.mcp.browser.application.dto.MoneyActionVerdict;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import com.bifos.assistant.mcp.browser.application.support.MoneyActionJudge;
import com.bifos.assistant.mcp.browser.application.support.PressedScreenJudge;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 승인한 배송비도 주문 합계도 모르는 제출을 판단에 묻는 조건을 본다(docs/features/connectors/money-screen-judgment/design.md 의 「승인한 배송비도 주문 합계도 모를 때」). */
class MoneyPressGateTest {
    private static final ScreenRead PRODUCT = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "컵", "", false,
        List.of(Map.of("ref", "e1", "kind", "button", "label", "바로구매")), false, "doc"), null, "https://shop.example.test/cup", "1");
    private final MoneyActionJudge judge = mock(MoneyActionJudge.class);
    private final MoneyPressGate gate = new MoneyPressGate(judge, mock(PressedScreenJudge.class), mock(BrowserPurchaseGrant.class), new McpBrowserRetries(),
        new McpBrowserTabDefinitions(), new BrowserToolSites(), mock(SessionOwnerResolver.class), mock(BlockedPurchaseScreens.class));
    private final McpCaller caller = caller();


    private static McpCaller caller() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(70L);
        return new McpCaller(new CurrentUser(7L, "test@example.com", "테스트", 1L, UserRole.MEMBER), execution, new McpCallContext("root", "root", "call"));
    }


    @Test
    @DisplayName("비서가 누르면 결제된다고 적은 제출은 판단 모델에 묻지 않고 누르지 않는다")
    void refusesDeclaredPaymentWithoutJudging() {
        assertThat(gate.opensOnly(caller, PRODUCT, PageStep.click("e1"), new MoneyPress(MoneyPress.Kind.PAYMENT, true, "결제된다"), () -> PRODUCT)).isEmpty();

        verifyNoInteractions(judge);
    }


    @Test
    @DisplayName("주문서만 연다고 판단했어도 다시 읽는 사이 알림창이 닫혔으면 누를 화면으로 보지 않고 알림창의 글을 남긴다")
    void keepsAlertsMetWhileReadingAgain() {
        when(judge.judge(any(), any(), any(), any())).thenReturn(new MoneyActionVerdict(MoneyActionVerdict.Result.NONE, ""));
        var press = new MoneyPress(MoneyPress.Kind.NONE, true, "주문서가 열린다");
        assertThat(gate.opensOnly(caller, PRODUCT, PageStep.click("e1"), press, () -> PRODUCT)).as("그대로면 누를 화면이다").contains(PRODUCT);

        var alerts = new PageDialogs(null, List.of(new PageDialog("alert", "품절된 상품입니다")));
        assertThat(gate.opensOnly(caller, PRODUCT, PageStep.click("e1"), press, () -> PRODUCT.with(alerts))).hasValueSatisfying(read -> {
            assertThat(read.read().status()).isEqualTo(PageReadStatus.PAGE_CHANGED);
            assertThat(read.dialogs()).isEqualTo(alerts);
        });
    }
}
