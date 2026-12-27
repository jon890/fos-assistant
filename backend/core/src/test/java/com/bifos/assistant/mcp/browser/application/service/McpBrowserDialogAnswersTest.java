package com.bifos.assistant.mcp.browser.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.DialogAnswerStatus;
import com.bifos.assistant.browser.application.dto.DialogAnswered;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.service.BrowserDialogAnswers;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.orchestration.delegation.application.DelegationOutput;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import java.util.Set;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서가 고른 답을 브라우저 서비스로 보내기 전의 경계를 본다. 구매 판정은 실제 {@link BrowserPurchaseGrant} 로 한다. */
class McpBrowserDialogAnswersTest {
    private static final String URL = "https://shop.example.test/orders";
    private static final PageActLog LOG = new PageActLog(new WorkLogContext(7L, null, null, null, null), "browser:mcp:test");
    private static final PageDialog CONFIRM = new PageDialog("confirm", "로그아웃 하시겠습니까?", 3L, "T1");

    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final PurchasePreparationGrants preparation = mock(PurchasePreparationGrants.class);
    private final BrowserOwnedSites ownedSites = mock(BrowserOwnedSites.class);
    private final BrowserDialogAnswers answers = mock(BrowserDialogAnswers.class);
    private final AgentExecution execution = execution(31L);
    private final McpCaller caller = caller(7L, execution);
    private BrowserPurchaseGrant purchase = grant();


    @BeforeEach
    void setUp() {
        when(tabs.current(caller.browserKey())).thenReturn(Optional.of(new BrowserWindow("T1", "주문", URL)));
        when(tabs.list(caller.browserKey(), caller.browserTabScope())).thenReturn(new BrowserTabs(true,
            List.of(new BrowserWindow("T1", "주문", URL), new BrowserWindow("T2", "주문서", URL))));
        when(ownedSites.sites(caller)).thenReturn(Optional.of(List.of()));
        when(answers.answer(any(), any(), any(), any(Boolean.class), any(), any(), any()))
            .thenReturn(new DialogAnswered(DialogAnswerStatus.ANSWERED, CONFIRM, true, PageDialogs.NONE));
        shows(CONFIRM);
        purchase.knows(caller(7L, execution(30L)), "T1", URL);
    }


    @Test
    @DisplayName("구매 단추를 누르다 새로 열린 탭의 창은 새 실행이 읽어도 답하지 않고, 창이 사라진 뒤 그 탭을 읽으면 답한다")
    void refusesUnknownTabAfterPurchasePress() {
        McpCaller next = caller(7L, execution(5000L));
        PageDialog opened = new PageDialog("confirm", "진행할까요?", 4L, "T2", URL);
        purchase.pressesPurchase(caller, page("T1", false, false, "https://shop.example.test/item"));
        when(tabs.current(caller.browserKey())).thenReturn(Optional.of(new BrowserWindow("T2", "주문서", URL)));

        assertThat(service().answerable(next, opened)).isFalse();
        assertThat(service().answer(next, 4, true, null, null).status()).isEqualTo(DialogAnswerStatus.HUMAN_ONLY);

        purchase.remember(next, page("T2", false, false));
        assertThat(service().answerable(next, opened)).as("읽은 뒤").isTrue();
    }


    @Test
    @DisplayName("서버가 다시 떠 기억이 비었으면 전부터 있던 탭의 창은 답하지 않는다")
    void refusesTabFromBeforeRestart() {
        purchase = grant();

        assertThat(service().answerable(caller, CONFIRM)).isFalse();
        refusedForHuman();
    }


    @Test
    @DisplayName("다른 사용자가 연 탭과 기억이 넘쳐 지워진 탭은 아는 탭으로 세지 않는다")
    void countsOnlyOwnRememberedTabs() {
        purchase.knows(caller(8L, execution(40L)), "T1", URL);
        refusedForHuman();

        purchase.knows(caller, "T1", URL);
        assertThat(service().answerable(caller, CONFIRM)).isTrue();
        for (int i = 0; i < 1024; i++) {
            purchase.knows(caller, "N" + i, URL);
        }
        refusedForHuman();
    }


    @Test
    @DisplayName("구매와 이어지지 않은 화면의 창은 글에 결제나 삭제 낱말이 있어도 낱말로 막지 않고 고른 답을 그대로 전한다")
    void answersOrdinaryDialog() {
        PageDialog worded = new PageDialog("prompt", "결제 내역을 삭제할까요?", 3L, "T1");
        shows(worded);

        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.ANSWERED);
        verify(answers).answer(caller.browserKey(), "T1", worded, true, "점심", List.of(), LOG);
    }


    @Test
    @DisplayName("구매로 등록한 일의 창은 사람만 답한다")
    void refusesRegisteredPurchase() {
        when(preparation.registered(execution)).thenReturn(true);

        refusedForHuman();
    }


    @Test
    @DisplayName("구매가 쓰던 탭의 창은 구매와 무관한 다음 실행도 답하지 못한다")
    void refusesTabUsedByPurchase() {
        AgentExecution buying = execution(30L);
        when(preparation.registered(buying)).thenReturn(true);
        purchase.remember(caller(7L, buying), page("T1", false, false));

        refusedForHuman();
    }


    @Test
    @DisplayName("앞의 다른 실행이 마지막에 결제나 인증 화면으로 읽은 탭의 창은 답하지 않고, 다른 화면으로 다시 읽으면 답한다")
    void refusesTabLastReadAsPaymentOrAuthentication() {
        McpCaller before = caller(7L, execution(30L));
        for (boolean payment : List.of(true, false)) {
            purchase.remember(before, page("T1", payment, !payment));
            refusedForHuman();
        }
        purchase.remember(before, page("T1", false, false));
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.ANSWERED);
    }


    @Test
    @DisplayName("모델에 보여 주지 않고 조작 앞뒤에만 읽은 결제나 인증 화면도 그 탭의 창에 답하지 않고, 보통 화면을 읽은 것만으로는 풀지 않는다")
    void refusesTabReadAsPaymentAroundAction() {
        purchase.remember(caller, page("T1", false, false));
        purchase.guard(caller, page("T1", true, false));
        refusedForHuman();
        purchase.guard(caller, page("T1", false, false));
        refusedForHuman();
    }


    @Test
    @DisplayName("이 실행이 마지막으로 읽은 뒤 주소가 바뀐 탭의 창은 답하지 않고, # 뒤만 바뀌었거나 새 주소를 읽었으면 답한다")
    void refusesTabMovedSinceLastRead() {
        purchase.remember(caller, page("T1", false, false, "https://shop.example.test/cart"));
        refusedForHuman();
        assertThat(service().answerable(caller, CONFIRM)).isFalse();
        purchase.remember(caller, page("T1", false, false, URL + "#top"));
        assertThat(service().answerable(caller, CONFIRM)).isTrue();
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.ANSWERED);
    }


    @Test
    @DisplayName("읽은 화면에서 옮겨 간 뒤 뜬 창은 새 실행이 이어 가도 답하지 않고, 같은 화면이나 # 뒤만 바뀐 화면의 창에는 답한다")
    void refusesMovedTabAcrossExecutions() {
        McpCaller next = caller(7L, execution(5000L));
        when(ownedSites.sites(next)).thenReturn(Optional.of(List.of()));
        purchase.remember(caller, page("T1", false, false, "https://shop.example.test/cart"));
        assertThat(service().answerable(next, CONFIRM)).isFalse();
        assertThat(service().answer(next, 3, true, null, null).status()).isEqualTo(DialogAnswerStatus.HUMAN_ONLY);

        for (String same : List.of(URL, URL + "#top")) {
            purchase.remember(caller, page("T1", false, false, same));
            assertThat(service().answerable(next, CONFIRM)).as(same).isTrue();
        }
        assertThat(service().answer(next, 3, true, null, null).status()).isEqualTo(DialogAnswerStatus.ANSWERED);
    }


    @Test
    @DisplayName("다른 탭을 읽고 돌아와도 탭마다 마지막에 읽은 주소와 견준다")
    void remembersAddressPerTab() {
        purchase.remember(caller, page("T1", false, false, "https://shop.example.test/cart"));
        purchase.remember(caller, page("T2", false, false));

        refusedForHuman();
        assertThat(service().answerable(caller, CONFIRM)).isFalse();
    }


    @Test
    @DisplayName("탭을 읽은 실행이 끝난 뒤에도 읽은 주소를 기억해, 그 탭이 다른 주소로 옮겨 가 뜬 창은 답하지 않는다")
    void keepsAddressAfterExecutionEnds() {
        purchase.remember(caller, page("T1", false, false, "https://shop.example.test/cart"));
        when(execution.status()).thenReturn(ExecutionStatus.SUCCEEDED);

        assertThat(service().answerable(caller, CONFIRM)).isFalse();
        refusedForHuman();
    }


    @Test
    @DisplayName("구매 단추를 누른 탭의 창은 새 실행이 이어 가도 답하지 않고, 그 탭을 다른 주소로 읽은 뒤에는 앞의 규칙대로 본다")
    void keepsPurchasePressAcrossExecutions() {
        McpCaller next = caller(7L, execution(5000L));
        purchase.pressesPurchase(caller, page("T1", false, false));

        assertThat(service().answerable(next, CONFIRM)).as("읽기 전").isFalse();
        purchase.remember(next, page("T1", false, false));
        assertThat(service().answerable(next, CONFIRM)).as("같은 주소로 읽은 뒤").isFalse();
        assertThat(service().answer(next, 3, true, null, null).status()).isEqualTo(DialogAnswerStatus.HUMAN_ONLY);

        purchase.remember(next, page("T1", false, false, "https://shop.example.test/help"));
        purchase.remember(next, page("T1", false, false));
        assertThat(service().answerable(next, CONFIRM)).as("다른 주소로 옮긴 뒤").isTrue();
    }


    @Test
    @DisplayName("구매 단추를 누른 실행에서는 다른 탭의 창도 답하지 않고, 누른 탭이 닫혔으면 보통 창으로 본다")
    void ignoresClosedPressedTab() {
        purchase.pressesPurchase(caller, page("P1", false, false));

        when(tabs.openIds(caller.browserKey())).thenReturn(Set.of("P1", "T1"));
        assertThat(service().answerable(caller, CONFIRM)).as("누른 탭이 열려 있다").isFalse();
        when(tabs.openIds(caller.browserKey())).thenReturn(Set.of("T1"));
        assertThat(service().answerable(caller, CONFIRM)).as("누른 탭이 닫혔다").isTrue();
    }


    @Test
    @DisplayName("실행 수의 상한으로 읽은 주소가 밀려난 실행의 창은 답하지 않고, 그 뒤의 실행이면 답한다")
    void refusesExecutionWhoseAddressesWereDropped() {
        purchase.remember(caller, page("T1", false, false));
        for (long id = 100; id < 100 + 1024; id++) {
            purchase.remember(caller(7L, execution(id)), page("N1", false, false));
        }
        refusedForHuman();
        purchase.remember(caller, page("N1", false, false));
        refusedForHuman();
        assertThat(service().answerable(caller(7L, execution(5000L)), CONFIRM)).isTrue();
    }


    @Test
    @DisplayName("주소를 기억하는 탭의 상한을 넘으면 기억하지 못한 탭의 창은 답하지 않는다")
    void refusesTabBeyondRememberedLimit() {
        for (int i = 0; i < 64; i++) {
            purchase.remember(caller, page("N" + i, false, false));
        }
        refusedForHuman();
    }


    @Test
    @DisplayName("다른 주소를 열다 뜬 떠나기 확인은 탭 목록이 새 주소를 보여도 떠나려는 문서의 주소로 견줘 답하고, 그 문서를 모르거나 결제 화면으로 읽은 탭이면 답하지 않는다")
    void comparesDocumentThatOpenedDialog() {
        String form = "https://blog.example.test/form";
        purchase.remember(caller, page("T1", false, false, form));
        shows(new PageDialog("beforeunload", "", 3L, "T1"));
        refusedForHuman();
        shows(new PageDialog("beforeunload", "", 3L, "T1", URL));
        refusedForHuman();
        PageDialog leaving = new PageDialog("beforeunload", "", 3L, "T1", form);
        shows(leaving);
        assertThat(service().answerable(caller, leaving)).isTrue();
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.ANSWERED);
        purchase.guard(caller, page("T1", true, false, form));
        assertThat(service().answerable(caller, leaving)).isFalse();
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.HUMAN_ONLY);
    }


    @Test
    @DisplayName("답하려다 창이 사라지고 결제 화면이 보였으면, 이어서 뜬 새 창에도 답하지 않는다")
    void refusesNextDialogAfterPaymentSeenWhileAnswering() {
        reads(page("T1", true, false));
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.CHANGED);
        shows(CONFIRM);
        refusedForHuman();
    }


    @Test
    @DisplayName("서버가 다시 떠 탭의 기억이 없어도 그 브라우저로 구매한 대화의 창은 사람만 답한다")
    void refusesPurchasedConversationAfterRestart() {
        Instant since = Instant.parse("2026-12-27T00:00:00Z");
        when(tabs.screenSince(caller.browserKey())).thenReturn(Optional.of(since));
        when(preparation.afterPurchase(execution, since)).thenReturn(true);
        purchase = grant();

        refusedForHuman();
    }


    @Test
    @DisplayName("지금 화면을 막은 창이 결제 화면으로 읽은 다른 탭에 떠 있으면 답하지 않는다")
    void refusesDialogOnGuardedOtherTab() {
        purchase.remember(caller(7L, execution(30L)), page("T2", true, false));
        shows(new PageDialog("confirm", "주문할까요?", 3L, "T2"));

        refusedForHuman();
    }


    @Test
    @DisplayName("번호가 다르거나 창이 사라졌거나 방금 닫은 알림창이 있으면 답하지 않고, 읽으면 안 되는 화면이나 번호 없는 창이면 허락하지 않는다")
    void refusesWhenScreenMoved() {
        assertThat(answer(4)).satisfies(refused -> {
            assertThat(refused.status()).isEqualTo(DialogAnswerStatus.CHANGED);
            assertThat(refused.dialogs().open()).as("지금 떠 있는 창을 알린다").isEqualTo(CONFIRM);
        });
        reads(page("T1", false, false));
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.CHANGED);
        reads(blocked(new PageDialogs(CONFIRM, List.of(new PageDialog("alert", "점검 안내")))));
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.CHANGED);
        shows(new PageDialog("confirm", ""));
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.NOT_ALLOWED);
        reads(ScreenRead.failed(PageReadStatus.UNKNOWN_TAB));
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.NOT_ALLOWED);
        reads(ScreenRead.failed(PageReadStatus.BROWSER_STOPPED));
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.BROWSER_STOPPED);
        when(ownedSites.sites(caller)).thenReturn(Optional.empty());
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.NOT_ALLOWED);
        when(tabs.current(caller.browserKey())).thenReturn(Optional.empty());
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.BROWSER_STOPPED);
        verifyNoInteractions(answers);
    }


    private void refusedForHuman() {
        assertThat(answer(3).status()).isEqualTo(DialogAnswerStatus.HUMAN_ONLY);
        verify(answers, never()).answer(any(), any(), any(), any(Boolean.class), any(), any(), any());
    }


    private DialogAnswered answer(long number) {
        return service().answer(caller, number, true, "점심", LOG);
    }


    private McpBrowserDialogAnswers service() {
        return new McpBrowserDialogAnswers(tabs, purchase, ownedSites, answers);
    }


    private void shows(PageDialog open) {
        reads(blocked(new PageDialogs(open, List.of())));
    }


    private void reads(ScreenRead screen) {
        when(tabs.read(caller.browserKey(), null, List.of())).thenReturn(screen);
    }


    private static ScreenRead blocked(PageDialogs dialogs) {
        return new ScreenRead("T1", PageRead.failed(PageReadStatus.DIALOG_OPEN), null).with(dialogs);
    }


    private static ScreenRead page(String tabId, boolean payment, boolean authentication) {
        return page(tabId, payment, authentication, URL);
    }


    private static ScreenRead page(String tabId, boolean payment, boolean authentication, String url) {
        return new ScreenRead(tabId, new PageRead(PageReadStatus.OK, "shop.example.test", "주문", "", false, List.of(), false, "S1", "",
            payment, authentication), null, url, "1");
    }


    private BrowserPurchaseGrant grant() {
        return new BrowserPurchaseGrant(mock(PurchaseTabGrants.class), preparation, tabs, null, new McpBrowserTabDefinitions(),
            mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
    }


    private static AgentExecution execution(Long id) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        return execution;
    }


    private static McpCaller caller(Long userId, AgentExecution execution) {
        return new McpCaller(new CurrentUser(userId, "test@example.com", "테스트", 1L, UserRole.MEMBER), execution,
            new McpCallContext("root", "root", "call"));
    }
}
