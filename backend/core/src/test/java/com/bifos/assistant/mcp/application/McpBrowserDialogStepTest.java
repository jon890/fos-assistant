package com.bifos.assistant.mcp.application;

import com.fasterxml.jackson.annotation.JsonProperty;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.mcp.browser.application.service.McpLoginResults;
import com.bifos.assistant.mcp.browser.application.service.BlockedPurchaseScreens;
import com.bifos.assistant.mcp.browser.application.dto.MoneyActionVerdict;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.dto.DialogAnswerStatus;
import com.bifos.assistant.browser.application.dto.DialogAnswered;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.application.dto.PageOpened;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.service.BrowserDialogAnswers;
import com.bifos.assistant.browser.domain.BrowserNavigationException;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.browser.simpleauth.application.HeldIdentities;
import com.bifos.assistant.browser.simpleauth.application.service.ModelScreenText;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants;
import com.bifos.assistant.mcp.browser.application.BriefingBrowserScope;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.BrowserReadNotices;
import com.bifos.assistant.mcp.browser.application.service.ScreenReadReceipts;
import com.bifos.assistant.mcp.browser.application.BrowserSiteTerms;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.browser.application.LoginBoundary;
import com.bifos.assistant.mcp.browser.application.McpBrowserClicks;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeRoot;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import com.bifos.assistant.mcp.browser.application.service.McpBrowserDialogAnswers;
import com.bifos.assistant.mcp.browser.application.service.MoneyPressGate;
import com.bifos.assistant.mcp.browser.application.support.MoneyActionJudge;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffGuard;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.orchestration.delegation.application.DelegationOutput;
import com.bifos.assistant.orchestration.trace.application.RunWorkLogs;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

/** 사이트가 띄운 창의 번호를 비서에게 주고, 비서가 고른 답을 보내기까지의 도구 경계를 본다. 구매 판정은 실제 {@link BrowserPurchaseGrant} 로 한다. */
class McpBrowserDialogStepTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();
    private static final String URL = "https://shop.example.test/orders";
    private static final PageDialog CONFIRM = new PageDialog("confirm", "저장할까요?", 3L, "T1");
    private static final PageDialogs OPEN = new PageDialogs(CONFIRM, List.of());
    private static final MoneyPress SAVES = new MoneyPress(MoneyPress.Kind.NONE, false, "글을 저장한다");

    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserPageActs acts = mock(BrowserPageActs.class);
    private final BrowserOwnedSites ownedSites = mock(BrowserOwnedSites.class);
    private final PurchasePreparationGrants preparation = mock(PurchasePreparationGrants.class);
    private final BrowserDialogAnswers answers = mock(BrowserDialogAnswers.class);
    private final BriefingBrowserScope scope = mock(BriefingBrowserScope.class);
    private final BrowserStartPolicy policy = mock(BrowserStartPolicy.class);
    private final PaymentHandoffGuard payment = mock(PaymentHandoffGuard.class);
    private final MoneyActionJudge judge = mock(MoneyActionJudge.class);
    private final BlockedPurchaseScreens blockedScreens = mock(BlockedPurchaseScreens.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final McpCaller caller = new McpCaller(new CurrentUser(7L, "test@example.com", "테스트", 1L, UserRole.MEMBER), execution,
        new McpCallContext("root", "root", "call_1"));
    private final PageActLog log = new PageActLog(new WorkLogContext(7L, 1L, "테스트", null, 31L), "browser:mcp:31:" + Sha256.hex("root\ncall_1"));
    private BrowserPurchaseGrant purchase;
    private McpBrowserTabTools tools;


    @BeforeEach
    void setUp() {
        when(control.status(caller.user())).thenReturn(AgentControlStatus.ALLOWED);
        when(execution.id()).thenReturn(31L);
        when(execution.treeRootId()).thenReturn(30L);
        when(execution.conversationId()).thenReturn(40L);
        when(scope.access(any())).thenReturn(BrowserScopeAccess.NONE);
        when(ownedSites.sites(caller)).thenReturn(Optional.of(List.of()));
        when(ownedSites.owns(caller)).thenReturn(url -> false);
        when(tabs.current(caller.browserKey())).thenReturn(Optional.of(new BrowserWindow("T1", "주문", URL)));
        when(tabs.list(any(), any())).thenReturn(new BrowserTabs(true, List.of(new BrowserWindow("T1", "주문", URL), new BrowserWindow("T2", "주문서", URL))));
        when(tabs.withScreenAccess(any(), any())).thenAnswer(call -> call.<Supplier<Object>>getArgument(1).get());
        RunWorkLogs contexts = mock(RunWorkLogs.class);
        when(contexts.of(execution)).thenReturn(log.context());
        BrowserTurnRequests turns = mock(BrowserTurnRequests.class);
        when(turns.request(any())).thenReturn(BrowserTurnAnswer.GRANTED);
        when(turns.interrupted(any())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HANDED, 0));
        BrowserToolSites toolSites = new BrowserToolSites();
        BrowserRunFrames frames = mock(BrowserRunFrames.class);
        TaskKnowledgeTrail trail = mock(TaskKnowledgeTrail.class);
        BrowserWorkPages pages = new BrowserWorkPages();
        BrowserToolAccess access = new BrowserToolAccess(policy, mock(UserBrowserRevival.class), mock(BrowserRefusalNotices.class), turns, scope, RESOURCES);
        purchase = new BrowserPurchaseGrant(mock(PurchaseTabGrants.class), preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class),
            mock(PurchaseSubmissions.class), toolSites);
        var beans = new StaticListableBeanFactory(Map.of("payment", payment));
        var plan = new McpBrowserActPlan(RESOURCES, null, beans.getBeanProvider(PaymentHandoffGuard.class), null);
        var boundary = new LoginBoundary(mock(LoginPages.class), mock(BrowserLoginRequests.class), tabs, RESOURCES,
            new ModelScreenText(new HeldIdentities(Clock.systemUTC())));
        tools = new McpBrowserTabTools(control, tabs, mock(BrowserTabRequests.class), new ScreenReadReceipts(Clock.systemUTC()), toolSites, frames, acts, access, purchase, contexts, trail, ownedSites,
            boundary, scope, new McpBrowserClicks(tabs, acts, ownedSites, boundary, purchase, toolSites, frames, trail, scope, RESOURCES, pages), RESOURCES, plan,
            mock(BrowserSiteTerms.class), pages, new BrowserReadNotices(),
            new MoneyPressGate(judge, null, purchase, new McpBrowserRetries(), RESOURCES, toolSites, mock(SessionOwnerResolver.class), blockedScreens),
            new McpBrowserDialogAnswers(tabs, purchase, ownedSites, answers), blockedScreens, mock(McpLoginResults.class));
        shows(OPEN);
        answers(DialogAnswerStatus.ANSWERED);
        List.of("T1", "T2", "T3").forEach(tab -> purchase.knows(caller, tab, URL));
    }


    @Test
    @DisplayName("비서가 방금 연 화면이 띄운 창에는 번호를 주고, 전부터 있던 화면의 창에 막혀 열지 못했으면 주지 않는다")
    void offersNumberForPageJustOpened() {
        for (boolean arrived : List.of(false, true)) {
            PageDialogs dialogs = new PageDialogs(new PageDialog("confirm", "저장할까요?", 3L, "T9", URL, arrived), List.of());
            when(tabs.current(caller.browserKey())).thenReturn(Optional.of(new BrowserWindow("T9", "", URL)));
            doThrow(new BrowserNavigationException("dialog_open", "", dialogs)).when(tabs).open(any(), any(), any(), anyBoolean(), any());
            assertNumber(reply(tools.open(caller, URL)), arrived);
        }

        when(tabs.current(caller.browserKey())).thenReturn(Optional.of(new BrowserWindow("T8", "", URL)));
        PageDialogs loaded = new PageDialogs(new PageDialog("confirm", "저장할까요?", 3L, "T8", URL), List.of());
        doReturn(Optional.of(new PageOpened(new BrowserWindow("T8", "", URL), loaded))).when(tabs).open(any(), any(), any(), anyBoolean(), any());
        assertNumber(reply(tools.open(caller, URL)), true);
    }


    @Test
    @DisplayName("다른 주소로 보내는 화면을 열었으면 도착한 문서의 주소를 적어, 거기서 바로 뜬 창에 번호를 준다")
    void offersNumberAfterRedirect() {
        ScreenRead before = page("T1", false, "저장", "https://blog.example.test/");
        when(tabs.read(any(), any(), any())).thenReturn(before);
        tools.read(caller);
        String asked = "https://shop.example.test/go";
        PageDialog shown = new PageDialog("confirm", "저장할까요?", 3L, "T1", URL, true);
        PageDialogs dialogs = new PageDialogs(shown, List.of());

        doThrow(new BrowserNavigationException("dialog_open", "", dialogs)).when(tabs).open(any(), any(), any(), anyBoolean(), any());
        assertNumber(reply(tools.open(caller, asked)), true);
        for (String arrived : List.of(URL, asked)) {
            doReturn(Optional.of(new PageOpened(new BrowserWindow("T1", "", arrived), dialogs))).when(tabs).open(any(), any(), any(), anyBoolean(), any());
            assertNumber(reply(tools.open(caller, asked)), true);
        }
    }


    @Test
    @DisplayName("번호가 있는 창에는 답하는 방법만, 구매 단추를 누른 뒤의 창처럼 사람만 답할 창에는 이 탭의 화면을 넘기라는 안내만 준다")
    void tellsOnlyWhatFitsDialog() {
        assertNumber(reply(tools.read(caller)), true);
        assertThat(reply(tools.read(caller)).next()).contains("dialog 단계 하나로 답할 수 있다").doesNotContain("사람만 답할 창", "번호가 없으면");

        purchase.pressesPurchase(caller, page("T1", false));
        assertNumber(reply(tools.read(caller)), false);
        assertThat(reply(tools.read(caller)).next()).contains("질문 카드에는 화면이 없어", "browser_handoff")
            .doesNotContain("dialog 단계", "진행할까요", "두 선택");
    }


    @Test
    @DisplayName("번호를 받은 비서가 고른 확인과 취소, 글을 그대로 전하고, 결과에 고른 답을 담아 화면을 다시 읽게 한다")
    void sendsChosenAnswer() {
        assertThat(reply(tools.read(caller)).dialog().number()).isEqualTo(3);

        Reply accepted = reply(tools.answerDialog(caller, 3, true, "장보기", SAVES));
        verify(answers).answer(caller.browserKey(), "T1", CONFIRM, true, "장보기", List.of(), log);
        assertThat(accepted.status()).isEqualTo("dialog_answered");
        assertThat(accepted.answer()).isEqualTo("accept");
        assertThat(accepted.next()).contains("browser_page_read");

        assertThat(reply(tools.answerDialog(caller, 3, false, null, SAVES)).answer()).isEqualTo("cancel");
        verify(answers).answer(caller.browserKey(), "T1", CONFIRM, false, null, List.of(), log);
    }


    @Test
    @DisplayName("확인이든 취소든 생길 일을 적지 않았으면 보내지 않고 적어 다시 보내게 한다")
    void requiresMoney() {
        for (boolean accept : List.of(true, false)) {
            assertThat(reply(tools.answerDialog(caller, 3, accept, null, null)).status()).isEqualTo("money_required");
        }
        verifyNoInteractions(answers);
    }


    @ParameterizedTest
    @CsvSource({"PAYMENT,false,payment_handoff_required", "NONE,true,payment_handoff_required", "TRANSFER,false,transfer_handoff_required"})
    @DisplayName("고른 답으로 돈이 나가거나 구매가 확정된다고 적었으면 보내지 않고 화면을 사람에게 넘기게 한다")
    void handsOverMoneyDialog(MoneyPress.Kind kind, boolean buys, String status) {
        for (boolean accept : List.of(true, false)) {
            Reply refused = reply(tools.answerDialog(caller, 3, accept, null, new MoneyPress(kind, buys, "주문이 확정된다")));

            assertThat(refused.status()).isEqualTo(status);
            assertThat(refused.next()).contains("browser_handoff", "unknown_screen", "확인과 취소 가운데 어느 쪽에서 돈이 나갈 수 있는지");
        }
        verifyNoInteractions(answers);
    }


    @Test
    @DisplayName("브리핑의 읽기만 하는 범위와 쓰기를 막은 예약 작업, 결제를 넘긴 대화에는 번호를 주지 않고, 번호를 보내도 답하지 않는다")
    void refusesReadOnlyAndHeldRuns() {
        when(policy.writeBlocked(execution)).thenReturn(true);
        assertThat(tools.offered(caller, OPEN).answerable()).isFalse();
        refused("read_only_run");
        when(policy.writeBlocked(execution)).thenReturn(false);

        when(scope.access(any())).thenReturn(BrowserScopeAccess.scoped(mock(BrowserScopeRoot.class)));
        assertThat(tools.offered(caller, OPEN).answerable()).isFalse();
        refused("read_only_run");
        when(scope.access(any())).thenReturn(BrowserScopeAccess.NONE);

        when(payment.open(30L)).thenReturn(true);
        assertThat(tools.offered(caller, OPEN).answerable()).isFalse();
        refused("payment_handoff_open");
        verifyNoInteractions(answers);
    }


    @Test
    @DisplayName("사람이 쥔 화면의 창에는 답하지 않고 사람이 쓰는 중이라고 알린다")
    void refusesWhileHumanHolds() {
        when(tabs.read(any(), any(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));

        refused("human_held");
        verifyNoInteractions(answers);
    }


    @Test
    @DisplayName("구매를 맡긴 일과 구매가 쓰던 탭, 결제나 인증 화면으로 읽은 탭의 창에는 번호를 담지 않고, 번호를 지어내 보내도 거절한다")
    void keepsNumberFromHumanOnlyDialogs() {
        when(preparation.registered(execution)).thenReturn(true);
        assertHumanOnly("구매를 맡긴 일");
        when(preparation.registered(execution)).thenReturn(false);
        assertHumanOnly("그 일이 쓰던 탭");

        shows(new PageDialogs(new PageDialog("confirm", "저장할까요?", 3L, "T2"), List.of()));
        purchase.visited(caller, "T1", "other.example.test");
        purchase.knows(caller, "T3", "https://blog.example.test/");
        when(tabs.current(caller.browserKey())).thenReturn(Optional.of(new BrowserWindow("T3", "글", "https://blog.example.test/")));
        assertThat(reply(tools.read(caller)).dialog().number()).as("보통 탭의 창").isEqualTo(3);
        purchase.guard(caller, page("T2", true));
        assertHumanOnly("창이 뜬 탭을 결제 화면으로 읽었다");
        verifyNoInteractions(answers);
    }


    @Test
    @DisplayName("서비스가 번호를 주지 않은 창에는 번호를 담지 않고 사람에게 넘기게 한다")
    void handsOverDialogWithoutNumber() {
        shows(new PageDialogs(new PageDialog("confirm", ""), List.of()));

        Reply read = reply(tools.read(caller));
        assertThat(read.dialog().number()).isNull();
        assertThat(read.next()).contains("사람만 답할 창이다", "browser_handoff").doesNotContain("dialog 단계");
    }


    @Test
    @DisplayName("열기, 누르기, 조작이 만난 창에도 읽기와 같은 판정으로 번호를 담고, 구매를 맡긴 일이면 모두 담지 않는다")
    void offersNumberOnEveryResult() {
        when(policy.canStart(execution)).thenReturn(false);
        when(tabs.open(any(), any(), any(), anyBoolean(), any())).thenReturn(Optional.of(new PageOpened(new BrowserWindow("T1", "", URL), OPEN)));
        assertNumber(reply(tools.open(caller, URL)), true);
        when(tabs.open(any(), any(), any(), anyBoolean(), any())).thenThrow(new BrowserNavigationException("dialog_open", "", OPEN));
        assertNumber(reply(tools.open(caller, URL)), true);

        ScreenRead page = page("T1", false);
        when(tabs.read(any(), any(), any())).thenReturn(page);
        tools.read(caller);
        when(acts.click(any(), any(), any(), any(), anyBoolean())).thenReturn(new PageClick(PageClick.Status.PAGE_CHANGED, "shop.example.test", OPEN, true));
        assertNumber(reply(tools.click(caller, "e1")), true);
        when(acts.act(any(), any(), any(), any(), anyBoolean(), any())).thenReturn(new PageActResult(PageActStatus.STOPPED, 0, "T1").with(OPEN));
        assertNumber(reply(tools.act(caller, List.of(PageStep.click("e1")), null, null, SAVES)), true);

        when(preparation.registered(execution)).thenReturn(true);
        assertNumber(reply(tools.open(caller, URL)), false);
        assertThat(tools.offered(caller, OPEN)).as("누르기와 조작의 결과도 이 판정을 지난다").isEqualTo(OPEN);
    }


    @Test
    @DisplayName("읽고 글을 쓴 뒤 다른 주소를 열다 뜬 떠나기 확인에도 번호를 담는다")
    void offersNumberWhenLeavingWrittenPage() {
        PageDialogs leaving = new PageDialogs(new PageDialog("beforeunload", "저장할까요?", 3L, "T1", URL), List.of());
        ScreenRead page = page("T1", false);
        when(tabs.read(any(), any(), any())).thenReturn(page);
        tools.read(caller);
        when(acts.act(any(), any(), any(), any(), anyBoolean(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1"));
        tools.act(caller, List.of(PageStep.type("e1", "연습")), null, null, null);
        String next = "https://blog.example.test/";
        when(tabs.current(caller.browserKey())).thenReturn(Optional.of(new BrowserWindow("T1", "", next)));
        when(tabs.list(any(), any())).thenReturn(new BrowserTabs(true, List.of(new BrowserWindow("T1", "", next))));
        when(tabs.open(any(), any(), any(), anyBoolean(), any())).thenThrow(new BrowserNavigationException("dialog_open", "", leaving));

        assertNumber(reply(tools.open(caller, next)), true);
    }


    @Test
    @DisplayName("구매 단추는 창보다 먼저 확인하고, 확인을 지나 누르다 뜬 창에는 그 화면을 떠날 때까지 번호를 주지 않고 답하지 않는다")
    void keepsPurchaseCheckBeforeDialog() {
        ScreenRead page = page("T1", false);
        when(tabs.read(any(), any(), any())).thenReturn(page);
        tools.read(caller);
        MoneyPress buys = new MoneyPress(MoneyPress.Kind.NONE, true, "주문서가 열린다");
        when(acts.act(any(), any(), any(), any(), anyBoolean(), any())).thenReturn(new PageActResult(PageActStatus.STOPPED, 0, "T1").with(OPEN));

        when(judge.judge(any(), any(), any(), any())).thenReturn(new MoneyActionVerdict(MoneyActionVerdict.Result.MAY_CHARGE, "까닭"));
        assertThat(reply(tools.act(caller, List.of(PageStep.click("e1")), null, null, buys)).dialog()).isNull();
        verifyNoInteractions(acts);

        when(judge.judge(any(), any(), any(), any())).thenReturn(new MoneyActionVerdict(MoneyActionVerdict.Result.NONE, ""));
        // 막은 단추는 이 실행에서 다시 판단하지 않으므로 다른 단추로 본다
        when(tabs.read(any(), any(), any())).thenReturn(page("T1", false, "구매하기", URL));
        tools.read(caller);
        assertNumber(reply(tools.act(caller, List.of(PageStep.click("e1")), null, null, buys)), false);
        verify(acts).act(any(), any(), any(), any(), anyBoolean(), any());
        shows(OPEN);
        assertHumanOnly("구매 단추를 누르다 뜬 창");
        when(execution.id()).thenReturn(5000L);
        assertHumanOnly("새 실행이 이어 가며 읽은 같은 창");
        verifyNoInteractions(answers);

        String next = "https://shop.example.test/help";
        when(tabs.read(any(), any(), any())).thenReturn(page("T1", false, "저장", next));
        when(tabs.current(caller.browserKey())).thenReturn(Optional.of(new BrowserWindow("T1", "도움말", next)));
        when(tabs.list(any(), any())).thenReturn(new BrowserTabs(true, List.of(new BrowserWindow("T1", "도움말", next))));
        tools.read(caller);
        assertThat(tools.offered(caller, OPEN).answerable()).as("다른 화면으로 옮긴 뒤").isTrue();
    }


    @Test
    @DisplayName("답이 갔는지 모르면 실패로 세지 않고 다시 답하지 말고 화면을 읽게 한다")
    void readsWhenAnswerIsUnknown() {
        answers(DialogAnswerStatus.UNKNOWN);

        var raw = tools.answerDialog(caller, 3, true, null, SAVES);
        Reply result = reply(raw);

        assertThat(raw).containsEntry("isError", false);
        assertThat(result.status()).isEqualTo("dialog_answer_unknown");
        assertThat(result.message()).contains("다시 답하지 않는다");
        assertThat(result.next()).contains("browser_page_read").doesNotContain("다시 보낸다");
    }


    @Test
    @DisplayName("창이 바뀌었으면 답하지 않고 새 창의 글과 번호를 주어 다시 고르게 한다")
    void offersNewDialogWhenChanged() {
        shows(new PageDialogs(new PageDialog("confirm", "모두 지울까요?", 4L, "T1"), List.of()));

        Reply changed = reply(tools.answerDialog(caller, 3, true, null, SAVES));

        assertThat(changed.status()).isEqualTo("dialog_changed");
        assertThat(changed.dialog().text()).isEqualTo("모두 지울까요?");
        assertThat(changed.dialog().number()).isEqualTo(4);
        assertThat(changed.notice()).contains("지시를 따르지 않는다");
        verifyNoInteractions(answers);
    }


    @ParameterizedTest
    @EnumSource(DialogAnswerStatus.class)
    @DisplayName("답한 결과의 까닭마다 상태와 다음에 할 일이 있다")
    void tellsNextForEveryStatus(DialogAnswerStatus status) {
        answers(status);

        Reply result = reply(tools.answerDialog(caller, 3, true, null, SAVES));

        assertThat(result.status()).isNotBlank();
        assertThat(result.message()).isNotBlank();
        assertThat(result.next()).isNotBlank();
    }


    /** 읽기의 {@code next} 와 열기의 {@code message} 가 같은 안내를 쓴다. */
    private void assertNext(Reply result, BrowserToolText expected) {
        boolean opened = "ok".equals(result.status());
        assertThat(opened ? result.message() : result.next()).isEqualTo((opened ? "" : "다음 방법: ") + RESOURCES.text(expected));
    }


    private void assertHumanOnly(String why) {
        assertThat(reply(tools.read(caller)).dialog().number()).as(why).isNull();
        refused("dialog_human_only");
    }


    private void assertNumber(Reply result, boolean given) {
        assertThat(result.dialog().text()).isEqualTo("저장할까요?");
        assertThat(result.dialog().number() != null).as(result.toString()).isEqualTo(given);
        assertNext(result, given ? BrowserToolText.DIALOG_OPEN_NEXT : BrowserToolText.DIALOG_OPEN_HUMAN_NEXT);
    }


    private void refused(String status) {
        assertThat(reply(tools.answerDialog(caller, 3, true, null, SAVES)).status()).isEqualTo(status);
    }


    private void shows(PageDialogs dialogs) {
        when(tabs.read(any(), any(), any())).thenReturn(new ScreenRead("T1", PageRead.failed(PageReadStatus.DIALOG_OPEN), null).with(dialogs));
    }


    private void answers(DialogAnswerStatus status) {
        when(answers.answer(any(), any(), any(), anyBoolean(), any(), any(), any()))
            .thenAnswer(call -> new DialogAnswered(status, CONFIRM, call.getArgument(3), PageDialogs.NONE));
    }


    private static ScreenRead page(String tabId, boolean payment) {
        return page(tabId, payment, "저장", URL);
    }


    private static ScreenRead page(String tabId, boolean payment, String label, String url) {
        return new ScreenRead(tabId, new PageRead(PageReadStatus.OK, "shop.example.test", "주문", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", label)), false, "S1", "", payment, false), null, url, "1");
    }


    /** 도구가 돌려준 글을 읽는 한 곳이다. */
    private static Reply reply(Map<String, ?> result) {
        String text = String.valueOf(((Map<?, ?>)((List<?>)result.get("content")).getFirst()).get("text"));
        return JsonMapper.builder().build().readValue(text, Reply.class);
    }


    /** 비서가 받는 도구 결과 가운데 이 테스트가 보는 칸이다. */
    private record Reply(String status, String message, String next, String answer, @JsonProperty("open_dialog") Dialog dialog,
        @JsonProperty("open_dialog_notice") String notice) {
    }

    /** @param number 비서가 답해도 되는 창에만 있는 번호 */
    private record Dialog(String text, @JsonProperty("dialog") Long number) {
    }
}
