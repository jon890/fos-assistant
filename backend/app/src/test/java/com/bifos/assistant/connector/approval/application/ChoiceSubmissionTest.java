package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.mcp.browser.application.dto.SubmitJudge;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkSubtaskStatus;
import com.bifos.assistant.mcp.tool.delegate.application.support.WorkStates;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserSeatMap;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.application.ControlPlaneApprovals;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.browser.application.port.BrowserWaitDemand;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import com.bifos.assistant.testsupport.PaymentReports;
import com.bifos.assistant.testsupport.SwitchableLoginJudgeRuns;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.application.PaymentJudgeExecutor;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import com.bifos.assistant.connector.payment.application.PaymentTodos;
import com.bifos.assistant.connector.payment.application.PaymentHandoffReminders;
import com.bifos.assistant.connector.payment.application.PaymentStartupSweep;
import com.bifos.assistant.connector.payment.application.PaymentWaitLimits;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.followup.application.FollowUpService;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.handoff.application.dto.HandoffView;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.delegate.application.DelegateToolBeans;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentStopArguments;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationStop;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffGuard;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.mcp.payment.application.port.PaymentPopupGrant;
import com.bifos.assistant.mcp.payment.application.port.PaymentPopupGrant.Decision;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentStopTool;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskStop;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.shared.contract.common.ChoiceStage;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 실제 카드와 결제 저장소를 쓰고, 격리한 브라우저 대역에 도착한 클릭만 센다. */
class ChoiceSubmissionTest extends FinancialConnectorTestBase {
    @Autowired
    ProductOfferRepository productOffers;
    @Autowired
    SubtaskOfferWaits offerWaits;
    @Autowired
    BrowserScreens browserScreens;
    @Autowired
    BrowserTurns turns;
    private CardScreen cardScreen;
    @Autowired
    ProductOffers offers;
    @Autowired
    LastChoiceOffers lastChoices;
    @Autowired
    PurchaseCandidates candidates;
    @Autowired
    PurchasePreparationGrants grants;
    @Autowired
    PurchaseSubmissions submissions;
    @Autowired
    SessionOwnerResolver owners;
    @Autowired
    SubtaskWaits waits;
    @Autowired
    DelegatedTaskStop taskStop;
    @Autowired
    WorkDelegations delegations;
    @Autowired
    BrowserWaitDemand demand;
    @Autowired
    WorkViews views;
    @Autowired
    WorkStates workStates;
    @Autowired
    EntityManager entityManager;
    @Autowired
    SubtaskScheduler scheduler;
    @Autowired
    TrackingBackgroundTasks background;
    @Autowired
    PaymentFlowCodec codec;
    @Autowired
    PaymentFlows flows;
    @Autowired
    HandoffButtons handoffButtons;
    @Autowired
    ConnectorHandoffs handoffCards;
    @Autowired
    PaymentContinuations continuations;
    @Autowired
    PaymentJudgeExecutor judges;
    @Autowired
    PaymentScreens screens;
    @Autowired
    SwitchableLoginJudgeRuns judgeRuns;
    @Autowired
    PaymentTodos todos;
    @Autowired
    PaymentHandoffReminders reminders;
    @Autowired
    PaymentStartupSweep sweep;
    @Autowired
    PaymentWaitLimits limits;
    @Autowired
    FollowUpService followUps;
    @Autowired
    PaymentHandoffs paymentHandoffs;
    @Autowired
    PaymentPopupGrant popups;
    @Autowired
    PaymentHandoffGuard heldPayments;
    @Autowired
    ControlPlaneApprovals screenApprovals;
    @Autowired
    ConnectorHandoffRepository handoffRows;

    @Autowired
    ConnectorActionBodies bodies;
    @Autowired
    PlatformTransactionManager transactionManager;
    @Autowired
    ExecutionEventRepository events;
    Long subtaskId;
    @Autowired
    AgentExecutionRepository executionRows;
    @Autowired
    ExecutionOutputs outputs;
    AgentExecution caller;
    UUID id;
    final AtomicInteger clicks = new AtomicInteger();
    /** 누른 뒤 서버가 읽을 화면이다. 비우면 요소 없는 결과 화면이다. */
    PageRead onScreen;
    /** 결제되지 않고 주문서나 옵션 창만 열렸다고 판단한 화면에서 더 누를 요소다. 비우면 확인하지 못한 것이다. */
    String stillToPress;
    /** 승인한 배송비도 합계도 모를 때 주문서만 연다고 판단한 화면이다. 바로 결제될 수 있거나 모르면 null 이다. */
    private ScreenRead judgedOpening;
    private Object closedAlerts;
    private final AtomicInteger openingAsked = new AtomicInteger();
    /** 누르기가 새로 연 탭이다. 비우면 같은 탭이다. */
    String openedTab;
    /** 누른 뒤 화면이 넘어가는 중이라 읽지 못하는 횟수다. */
    int movingReads;
    /** 누른 뒤 화면을 읽은 횟수다. */
    final AtomicInteger reads = new AtomicInteger();
    /** 사람이 넘겨받지 않았고 탭도 열려 있는가. */
    boolean tabStays = true;
    Runnable whileMoving = () -> {
    };
    Runnable whileJudging = () -> {
    };
    String status;
    /** 마지막 제출이 비서에게 알려 준 카드다. 알리지 않은 칸은 null 이다. */
    ToldCard told;
    /** 마지막 제출이 비서에게 돌려준 글이다. */
    String refusal;
    private static final String SHOWTIME = "컵 · 합성극장 별관, 화요일 14:30 2관";
    private static final LastChoice.Selection CUP = new LastChoice.Selection("cup", List.of(), 1, 0, null);
    private static final String CARD = "가족카드 •••• 1234";


    @BeforeEach
    void start() {
        doAnswer(call -> {
            ((Runnable)call.getArgument(0)).run();
            return true;
        }).when(judges).submit(any());
        doNothing().when(continuations).request(any(), any());
        linkPurchaseQuestion(session, true);
        subtaskId = inSubtask("RUNNING");
        caller = withChoice("BUY");
        id = null;
        id = openChoice(caller);
    }


    void choose(long points) {
        assertThat(candidates.report(caller, preview(id, 1))).contains("조건을 카드에");
        var card = onlyCard().lastChoice().conditions().cards().getFirst();
        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, points, points == 18900 ? null : card.id()), ChoiceIntent.BUY);
    }


    Order order(String product, long points, long total, boolean verify) {
        return new Order(id, onlyCard().lastChoice().revision(), product, "가게", List.of(), List.of(), 1, points, points == total ? null : CARD, "집", total, total - points, verify);
    }


    PaymentFlow flow() {
        var root = actions.findPaymentRoots(user.id(), conversationId()).getFirst();
        return codec.open(root).orElseThrow();
    }


    @Test
    @DisplayName("구매 가능 후보의 유일한 옵션에 추가 금액이 빠지면 카드를 만들지 않고 확인한 금액을 다시 받는다")
    void rejectsUnpricedOptionBeforeOpeningCard() {
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        var listing = (ObjectNode)cupListing();
        var candidate = (ObjectNode)listing.path("candidates").get(0);
        var option = candidate.putArray("options").addObject().put("id", "plain").put("group", "구성").put("label", "기본").put("soldOut", false);

        assertThat(candidates.receive(caller, listing)).contains("extraKrw", "0 을 넣고");
        assertThat(offers.list(user, conversationId())).isEmpty();

        option.put("extraKrw", 0);
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        assertThat(offers.list(user, conversationId())).hasSize(1);
    }


    @Test
    @DisplayName("주문서 실제 합계가 없거나 계산이 맞지 않으면 결제 가능 카드로 바꾸지 않고 할인 중복 차감 없이 확인한 합계를 표시한다")
    void verifiesReportedOrderTotal() {
        var report = preview(id, 1);
        for (String amount : List.of("shippingKrw", "discountKrw", "orderSubtotalKrw", "orderTotalKrw")) {
            var missing = report.deepCopy();
            missing.remove(amount);
            assertThat(candidates.report(caller, missing)).as(amount).contains("실제 주문 합계");
        }
        report.remove("orderSubtotalKrw");
        report.remove("orderTotalKrw");
        assertThat(candidates.report(caller, report)).contains("실제 주문 합계");
        assertThat(onlyCard().lastChoice().canCommit()).isFalse();

        report.put("orderSubtotalKrw", 18900).put("discountKrw", 2600).put("orderTotalKrw", 18900);
        assertThat(candidates.report(caller, report)).contains("실제 주문 합계와 다르다");
        assertThat(onlyCard().lastChoice().canCommit()).isFalse();

        report.put("orderSubtotalKrw", 21500);
        report.path("combinations").forEach(row -> ((ObjectNode)row).put("discountKrw", 2600));
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        assertThat(onlyCard().lastChoice().orderTotalKrw()).isEqualTo(18900L);
        assertThat(onlyCard().lastChoice().chargeKrw()).isEqualTo(18900L);
    }


    @Test
    @DisplayName("모든 조건을 읽은 보고에 빈 실패 이유가 와도 구매 가능 상태로 반영한다")
    void acceptsBlankFailureReasonWhenReady() {
        var report = preview(id, 1);
        report.put("failureReason", " ");
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        assertThat(onlyCard().lastChoice().conditions().failureReason()).isNull();
        assertThat(onlyCard().lastChoice().canCommit()).isTrue();
    }


    @Test
    @DisplayName("배송비와 할인도 확인하지 못하면 조회를 끝내고 실패 이유를 남기며 구매를 막는다")
    void returnsFromIncompletePreview() {
        var report = preview(id, 1);
        report.remove(List.of("shippingKrw", "discountKrw", "orderSubtotalKrw", "orderTotalKrw"));
        assertThat(candidates.report(caller, report)).contains("실제 주문 합계");
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.READING);

        report.put("ready", false).put("failureReason", "주문서 화면을 읽지 못했다.");
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        var choice = onlyCard().lastChoice();
        assertThat(choice.stage()).isEqualTo(ChoiceStage.READY);
        assertThat(choice.conditions().shippingKrw()).isNull();
        assertThat(choice.conditions().discountKrw()).isNull();
        assertThat(choice.conditions().failureReason()).isEqualTo("주문서 화면을 읽지 못했다.");
        assertThat(choice.canPreview()).isTrue();
        assertThat(choice.canCommit()).isFalse();
        assertThat(choice.orderTotalKrw()).isNull();
    }


    @Test
    @DisplayName("실제 주문 합계를 못 읽고 이미 반영된 할인을 보고하면 카드에 추정 주문 합계나 청구액을 표시하지 않는다")
    void hidesUnverifiedOrderTotal() {
        var report = preview(id, 1);
        report.remove("orderSubtotalKrw");
        report.remove("orderTotalKrw");
        report.put("ready", false).put("discountKrw", 8010);

        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        var choice = onlyCard().lastChoice();
        assertThat(choice.canCommit()).isFalse();
        assertThat(choice.conditions().ready()).isFalse();
        assertThat(choice.orderTotalKrw()).isNull();
        assertThat(choice.chargeKrw()).isNull();
    }


    @Test
    @DisplayName("선택한 주문 수량과 옵션이 조회 보고와 일치해야 승인할 수 있고 틀린 보고는 다시 읽도록 안내한다")
    void rejectsWrongPreviewConfiguration() {
        var report = preview(id, 1);
        report.put("quantity", 2);
        assertThat(candidates.report(caller, report)).contains("수량과 옵션이 선택과 다르거나");
        assertThat(onlyCard().lastChoice().canCommit()).isFalse();
        report.put("quantity", 1).putArray("options").add("색 파랑");
        assertThat(candidates.report(caller, report)).contains("수량과 옵션이 선택과 다르거나");
        assertThat(onlyCard().lastChoice().canCommit()).isFalse();
        report.putArray("options");
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        assertThat(onlyCard().lastChoice().canCommit()).isTrue();
    }


    @Test
    @DisplayName("실제 비교한 구성과 금액 및 적립을 카드에 전달하고 확인되지 않은 값은 비운다")
    void preservesComparisonEvidence() {
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        id = null;
        var listing = (ObjectNode)cupListing();
        var comparisons = listing.putArray("comparisons");
        comparisons.addObject().put("title", "합성 탄산수 묶음").put("store", "가게").put("configuration", "20병+20병")
            .put("unitCount", 40).put("unitLabel", "병").put("expectedTotalKrw", 20900).put("expectedRewardKrw", 5375)
            .put("conditionalRewardKrw", 418).put("rewardConditions", "등록 카드 결제 시");
        comparisons.addObject().put("title", "다른 구성").put("excludedReason", "가격 미확인");
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        var rows = onlyCard().lastChoice().comparisons();
        assertThat(rows.getFirst().expectedTotalKrw()).isEqualTo(20900L);
        assertThat(rows.getFirst().expectedRewardKrw()).isEqualTo(5375L);
        assertThat(rows.getFirst().conditionalRewardKrw()).isEqualTo(418L);
        assertThat(rows.getLast().expectedTotalKrw()).isNull();
        assertThat(rows.getLast().expectedRewardKrw()).isNull();
        assertThat(onlyCard().lastChoice().canCommit()).isFalse();
    }


    @Test
    @DisplayName("추천 후보와 옵션은 카드에 그대로 보이고 사람의 선택은 만들어지지 않는다")
    void recommendationIsOnlyDisplay() {
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        var listing = (ObjectNode)cupListing();
        listing.putObject("recommendation").put("candidateId", "missing").put("reason", "배송비 포함 최저가").putArray("optionIds");
        assertThat(candidates.receive(caller, listing)).contains("형식을 확인");
        assertThat(offers.list(user, conversationId())).isEmpty();

        ((ObjectNode)listing.path("recommendation")).put("candidateId", "cup");
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        var view = offers.list(user, conversationId()).getFirst().lastChoice();
        assertThat(view.recommendation().candidateId()).isEqualTo("cup");
        assertThat(view.recommendation().reason()).isEqualTo("배송비 포함 최저가");
        assertThat(view.candidateId()).isNull();
        assertThat(view.canCommit()).isFalse();
    }


    /** 누르는 화면의 탭. 새 탭에서 이어 가는 경우만 바꾼다. */
    String screenTab = "tab";


    boolean click(Order order, boolean auth) {
        return click(order, auth, () -> {
        });
    }


    boolean click(Order order, boolean auth, Runnable afterClick) {
        return click(order, auth, afterClick, PageActStatus.DONE);
    }


    private boolean changed(Order order) {
        return click(order, false, () -> {
        }, PageActStatus.SCREEN_CHANGED);
    }


    private ScreenRead checkoutScreen() {
        var read = new PageRead(PageReadStatus.OK, "example.org", "주문서", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "결제하기", "delegatable", true)), false, "doc");
        return new ScreenRead(screenTab, read, null, "https://example.org/checkout", "1");
    }


    private boolean click(Order order, boolean auth, Runnable afterClick, PageActStatus result) {
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var gate = new BrowserPurchaseGrant(null, grants, tabs, acts, new McpBrowserTabDefinitions(), null, submissions, new BrowserToolSites());
        var actor = new McpCaller(user, caller, new McpCallContext(session, session, "call-1"));
        var screen = checkoutScreen();
        when(tabs.screenSince(actor.browserKey())).thenReturn(Optional.of(now));
        when(tabs.stillOpen(eq(actor.browserKey()), any(), eq(now))).thenAnswer(call -> tabStays);
        when(tabs.readAssigned(any(), any(), any(), any(), any(), any())).thenReturn(screen);
        gate.remember(actor, gate.assignedRead(actor, screen, List.of(), null));
        when(acts.assigned(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            if (order != null) {
                // 넘겼던 주문서가 따로 있으면 묶음이 둘이다
                assertThat(actions.findPaymentRoots(user.id(), conversationId())).extracting(root -> codec.open(root).orElseThrow().phase()).contains(PaymentPhase.RESUBMITTING);
            }
            if (result == PageActStatus.SCREEN_CHANGED) {
                afterClick.run();
                return new PageActResult(result, 0, screenTab);
            }
            clicks.incrementAndGet();
            afterClick.run();
            return new PageActResult(PageActStatus.DONE, 1, screenTab, openedTab);
        });
        if (order == null) {
            var prepared = gate.delegated(actor, PageActScreen.seen(screen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class));
            refusal = String.valueOf(prepared.body().get("message"));
            return !prepared.refused();
        }
        var after = new PageRead(PageReadStatus.OK, "example.org", "결과", "", false, List.of(), false, "next", "", true, auth);
        var outcome = gate.submit(actor, PageActScreen.seen(screen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order,
            next -> {
                if (reads.incrementAndGet() <= movingReads) {
                    whileMoving.run();
                    return ScreenRead.failed(PageReadStatus.PAGE_CHANGED);
                }
                return new ScreenRead(next, onScreen != null ? onScreen : after, null, "https://example.org/after", "1");
            }, new SubmitJudge((before, now) -> {
                whileJudging.run();
                return Optional.ofNullable(stillToPress);
            }, (before, step) -> {
                openingAsked.incrementAndGet();
                return Optional.ofNullable(judgedOpening);
            }));
        status = String.valueOf(outcome.body().get("status"));
        told = new ToldCard(outcome.body().get("offerId"), outcome.body().get("revision"));
        refusal = String.valueOf(outcome.body().get("message"));
        closedAlerts = outcome.body().get("closed_alerts");
        return !outcome.refused();
    }


    @Test
    @DisplayName("맡긴 구매의 결제를 보내기 전에는 다른 창의 본인 인증을 결제 인증으로 보지 않고, 보낸 뒤 결과를 기다리는 동안 다른 창에 늦게 뜬 인증은 결제 인증으로 보아 같은 결제 묶음의 인증 넘기기로 넘긴다")
    void lateVerificationAfterSubmit() {
        var gate = new BrowserPurchaseGrant(null, grants, mock(BrowserTabControl.class), mock(BrowserPageActs.class), new McpBrowserTabDefinitions(), null,
            submissions, new BrowserToolSites());
        var actor = new McpCaller(user, caller, new McpCallContext(session, session, "call-2"));
        var authRead = new PageRead(PageReadStatus.OK, "card.example", "카드 인증", "", false, List.of(), false, "doc-auth", "", false, true);
        var auth = new ScreenRead("GRAND", authRead, null, "https://card.example/auth", "1");
        assertThat(gate.paymentAuthentication(actor, auth)).as("보낸 결제가 없으면 구매와 무관한 본인 인증이다").isFalse();

        choose(2000);
        var assignedAuth = new ScreenRead("tab", authRead, null, "https://example.org/adult-check", "1");
        assertThat(gate.paymentAuthentication(actor, assignedAuth)).as("결제를 보내기 전 맡긴 탭의 인증(결제 전 성인 인증 등)은 일반 넘기기다").isFalse();
        assertThat(click(order("컵", 2000, 18900, false), false)).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);

        assertThat(gate.paymentAuthentication(actor, auth)).as("결과를 기다리는 결제 뒤의 인증").isTrue();
        assertThat(gate.handChoiceVerification(actor, auth)).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.HANDED);
        var verify = handoff();
        assertThat(verify.handoff().need()).isEqualTo(HandoffNeed.PAYMENT);
        assertThat(verify.handoff().tab()).isEqualTo("GRAND");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("인증이 만료돼 다시 누른 뒤 늦게 뜬 인증 화면은 추가 인증 안내를 그대로 둔 채 새로 띄운 화면이라고 알리고, 그 인증을 마친 뒤 또 뜬 인증은 새로 띄운 화면이 아니다")
    void lateVerificationAfterRetryIsReopened() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        assertThat(handoffCards.open(user, conversationId())).singleElement().satisfies(card -> {
            assertThat(card.reopened()).isFalse();
            assertThat(card.showtime()).as("예매가 아닌 결제").isNull();
            assertThat(card.paymentSent()).as("비서가 결제를 보냈다").isTrue();
        });
        empty(expired());
        clock.advance(Duration.ofMinutes(1));
        assertThat(click(order("컵", 0, 18900, true), false)).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);

        assertThat(submissions.handVerification(caller, "LATE")).isTrue();
        assertThat(handoffCards.open(user, conversationId())).singleElement().satisfies(card -> {
            assertThat(card.reopened()).isTrue();
            assertThat(card.paymentSent()).as("늦게 뜬 인증도 보낸 결제의 화면이다").isTrue();
            assertThat(card.note()).isEqualTo("추가 인증은 직접 진행해 주세요.");
        });

        flows.finished(handoff(), true);
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED)).when(screens).judge(any(), any(), any(), any(), any());
        clock.advance(Duration.ofMinutes(1));
        assertThat(submissions.handVerification(caller, "NEXT")).isTrue();
        assertThat(handoffCards.open(user, conversationId())).singleElement().satisfies(card -> assertThat(card.reopened()).isFalse());
    }


    @Test
    @DisplayName("결제를 보낸 카드의 넘기기에는 승인한 상품 이름과 회차를 싣고, 카드를 읽지 못해도 넘기기는 회차 없이 결제를 보냈다는 표시와 함께 뜬다")
    void sentPaymentCarriesApprovedShowtime() {
        approveShowtime("BUY");
        click(order("컵", 0, 18900, true), true);
        assertThat(handedShowtimes()).containsExactly(SHOWTIME);

        jdbc.update("update product_offer set snapshot = 'broken' where public_id = ?", id);
        assertThat(handedShowtimes()).containsOnlyNulls().hasSize(1);
        assertThat(handoffCards.open(user, conversationId())).singleElement().satisfies(card -> assertThat(card.paymentSent()).isTrue());
    }


    @ParameterizedTest
    @CsvSource({"BUY,컵,false", "PREPARE,컵,false", "BUY,팝콘,false", "BUY,팝콘,true"})
    @DisplayName("결제를 보내기 전에 넘긴 주문서에는 승인한 영화든 다른 주문이든 회차도 결제를 보냈다는 표시도 싣지 않는다")
    void unsentSheetHasNoShowtime(String scope, String product, boolean differentOrder) {
        approveShowtime(scope);
        openSheet(caller, "tab", product, differentOrder);
        assertThat(handedShowtimes()).containsOnlyNulls().hasSize(1);
        assertThat(handoffCards.open(user, conversationId())).singleElement().satisfies(card -> assertThat(card.paymentSent()).isFalse());
    }


    @Test
    @DisplayName("영화 결제를 보낸 뒤 다른 탭의 다른 주문을 넘기면 영화 카드에만 회차와 결제를 보냈다는 표시를 싣는다")
    void otherSheetAfterSentPaymentHasNoShowtime() {
        approveShowtime("BUY");
        click(order("컵", 0, 18900, true), true);
        UUID sent = handoffCards.open(user, conversationId()).getFirst().handoffId();
        openSheet(conversationRun(), "other", "팝콘", true);
        assertThat(handoffCards.open(user, conversationId())).hasSize(2)
            .allSatisfy(card -> {
                assertThat(card.showtime()).isEqualTo(card.handoffId().equals(sent) ? SHOWTIME : null);
                assertThat(card.paymentSent()).isEqualTo(card.handoffId().equals(sent));
            });
    }


    @ParameterizedTest(name = "결제 확인={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("결제를 보냈지만 확인되지 않은 예매를 새 일로 다시 맡기면 승인한 회차와 달라졌다고 알리고, 결제를 확인한 예매와는 견주지 않는다")
    void newTaskComparesWithUnpaidShowtime(boolean paid) {
        approveShowtime("BUY");
        click(order("컵", 0, 18900, true), true);
        var line = seen("컵", 18900L);
        expired();
        if (paid) {
            foundOrder(line);
        }
        startsAgain();
        offerShowtime("16:00 2관");
        assertThat(offers.preview(user, id, 1, CUP).lastChoice().changedShowtime() == null).isEqualTo(paid);
    }


    /** 그 회차의 컵 후보 하나로 카드를 띄운다. */
    private void offerShowtime(String slotLabel) {
        var listing = cupListing();
        ((ObjectNode)listing.path("candidates").get(0)).put("slotGroup", "합성극장 별관, 화요일").put("slotLabel", slotLabel);
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
    }


    /** 처음 띄운 카드를 지우고 회차가 있는 카드를 승인한다. */
    private void approveShowtime(String scope) {
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        id = null;
        caller = withChoice(scope);
        offerShowtime("14:30 2관");
        if ("BUY".equals(scope)) {
            choose(0);
            return;
        }
        assertThat(candidates.report(caller, preview(id, 1))).contains("조건을 카드에");
        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 0, null), ChoiceIntent.PREPARE);
    }


    void openSheet(AgentExecution origin, String tab, String product, boolean differentOrder) {
        var opened = paymentHandoffs.open(user.id(), origin.id(), tab, PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", product, List.of(), 1, 18900L, differentOrder));
        assertThat(opened.opened()).as(opened.toString()).isTrue();
    }


    private List<String> handedShowtimes() {
        return handoffCards.open(user, conversationId()).stream().map(HandoffView::showtime).toList();
    }


    @Test
    @DisplayName("새 승인 카드를 기다리거나 다시 보내거나 다시 여는 동안과 결과가 나온 뒤에는 예전 시도 창의 인증을 결제 인증으로 보지 않고 넘기기도 거절해 묶음 상태를 바꾸지 않는다")
    void verificationOnlyWhileCheckingSentPayment() {
        var gate = new BrowserPurchaseGrant(null, grants, mock(BrowserTabControl.class), mock(BrowserPageActs.class), new McpBrowserTabDefinitions(), null,
            submissions, new BrowserToolSites());
        var actor = new McpCaller(user, caller, new McpCallContext(session, session, "call-3"));
        var authRead = new PageRead(PageReadStatus.OK, "card.example", "카드 인증", "", false, List.of(), false, "doc-auth", "", false, true);
        var auth = new ScreenRead("OLD", authRead, null, "https://card.example/auth", "1");
        choose(2000);
        assertThat(click(order("컵", 2000, 18900, false), false)).isTrue();
        var sent = flow();
        for (var waiting : List.of(sent.reapproving(), sent.retrying(PaymentPhase.RESUBMITTING), sent.retrying(PaymentPhase.REOPENING))) {
            var root = actions.findPaymentRoots(user.id(), conversationId()).getFirst();
            codec.seal(root, waiting, now);
            actions.saveAndFlush(root);
            assertThat(gate.paymentAuthentication(actor, auth)).as(waiting.phase().name()).isFalse();
            assertThat(submissions.handVerification(caller, "OLD")).as(waiting.phase().name()).isFalse();
            assertThat(flow().phase()).as("묶음 상태는 그대로다").isEqualTo(waiting.phase());
        }
        var root = actions.findPaymentRoots(user.id(), conversationId()).getFirst();
        codec.seal(root, sent, now);
        actions.saveAndFlush(root);
        flows.report(user.id(), conversationId(), caller.id(), sent.lookup().lookupId(), PaymentReports.read(false, List.of(), true, false));
        assertThat(flow().phase().ended()).as("결과가 나왔다").isTrue();
        assertThat(gate.paymentAuthentication(actor, auth)).as("결과가 나온 뒤의 인증은 일반 넘기기다").isFalse();
        assertThat(submissions.handVerification(caller, "OLD")).isFalse();
    }


    @Test
    @DisplayName("선택 전에는 누르지 않고 포인트 일부 사용은 제출을 기록한 뒤 한 번만 누른다")
    void comparesBeforeClick() {
        assertThat(click(order("컵", 2000, 18900, false), false)).isFalse();
        choose(2000);
        assertThat(clicks).hasValue(0);
        assertThat(click(order("컵", 2000, 18900, false), false)).isTrue();
        assertThat(click(order("컵", 2000, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(1);
        assertThat(flow().choice().current().chargeKrw()).isEqualTo(16900);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
    }


    @Test
    @DisplayName("합계와 결제수단을 모르는 채 승인해도 모르던 카드와 배송지가 보였다고 다시 묻지 않고, 오르면 묻고, 한 번 승인으로 한 번만 누른다")
    void submitsPartlyReadApproval() {
        var report = preview(id, 1);
        report.remove(List.of("shippingKrw", "discountKrw", "orderTotalKrw", "destination", "combinations", "options", "balanceKrw", "usableKrw"));
        report.put("pointsSupported", false).put("ready", false).put("orderSheet", false).put("failureReason", "주문서를 열지 못했어요").putArray("cards");
        report.remove("quantity");
        assertThat(candidates.report(caller, report)).contains("quantity 에 넣어 다시 보고한다");
        report.put("quantity", 1);
        assertThat(candidates.report(caller, report)).contains("사람이 승인하거나");
        var card = onlyCard().lastChoice();
        assertThat(card.canCommit()).isTrue();
        assertThat(card.conditions().ready()).isFalse();
        assertThat(card.orderTotalKrw()).isEqualTo(18900);
        assertThat(card.chargeKrw()).isEqualTo(18900);

        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 0, null), ChoiceIntent.BUY);
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).anySatisfy(input -> assertThat(input)
            .contains("주문서를 열지 못했어요", "고른 금액보다 크지 않으면 다시 묻지 않는다", "앞에서 멈춘 구매 단추를 이제 누른다", "바로 결제되는지 몰라도", "submission을 넣어", "purchase_continues"));
        assertThat(click(raised(18901, 18901, null), true)).isFalse();
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.PRICE);
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();

        assertThat(click(order("컵", 0, 18900, false), false)).isTrue();
        assertThat(click(order("컵", 0, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(1);
        assertThat(flow().choice().current().card()).isEqualTo(CARD);
        assertThat(flow().choice().current().destination()).isEqualTo("집");
    }


    /** 주문 합계가 없는 화면에서 상품 금액만 읽은 제출이다. */
    private Order itemsOnly(long itemsKrw) {
        return new Order(id, onlyCard().lastChoice().revision(), "컵", "가게", List.of(), List.of(), 1, 0, null, null, itemsKrw, itemsKrw, null, true);
    }


    /** 누르면 결제 단추가 있는 주문서만 열리고, 그것을 서버가 확인한다. */
    private void opensSheet(String tab) {
        onScreen = new PageRead(PageReadStatus.OK, "example.org", "주문서", "", false,
            List.of(Map.of("ref", "e9", "kind", "button", "label", "결제하기")), false, "sheet");
        stillToPress = "e9";
        openedTab = tab;
    }


    private void paysNow() {
        onScreen = null;
        stillToPress = null;
        openedTab = null;
    }


    @Test
    @DisplayName("바로 결제되는지 모르고 누른 단추도 시도를 남겨, 결제된 뒤에는 같은 승인으로 다시 누르지 않는다")
    void recordsPressOfUnknownButton() {
        choose(0);
        assertThat(click(itemsOnly(18900), false)).isTrue();
        assertThat(status).isEqualTo("checking_orders");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flow().choice().current().totalUnread()).isTrue();
        assertThat(flow().amountKrw()).as("모르는 합계를 승인한 금액으로 적지 않는다").isEmpty();

        assertThat(click(itemsOnly(18900), false)).isFalse();
        assertThat(click(order("컵", 0, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("주문 합계를 모르고 누를 때도 읽은 상품 금액이 승인한 금액보다 크면 누르지 않고 다시 묻고, 받으면 한 번 누른다")
    void raisedItemsWait() {
        choose(0);
        assertThat(click(itemsOnly(18901), false)).isFalse();
        assertThat(status).isEqualTo("price_confirmation_required");
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.PRICE);
        assertThat(onlyCard().lastChoice().change().totalUnread()).as("합계를 읽지 못한 금액이라고 카드에 알린다").isTrue();
        assertThat(clicks).hasValue(0);

        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();
        assertThat(click(itemsOnly(18901), false)).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("오른 합계를 수락한 뒤에는 상품 금액만으로 누르지 않고 합계를 읽게 하며, 수락한 합계면 다시 묻지 않고 한 번 누른다")
    void acceptedTotalNeedsTotal() {
        choose(0);
        assertThat(click(order("컵", 0, 21900, false), false)).isFalse();
        assertThat(onlyCard().lastChoice().change().totalUnread()).as("읽은 합계다").isNull();
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();

        assertThat(click(itemsOnly(18900), false)).isFalse();
        assertThat(status).isEqualTo("purchase_total_required");
        assertThat(clicks).hasValue(0);
        assertThat(onlyCard().lastChoice().stage()).as("승인은 그대로다").isEqualTo(ChoiceStage.CHOSEN);

        assertThat(click(order("컵", 0, 21900, false), false)).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("승인한 배송비를 모르고 합계도 없을 때 주문서만 연다고 판단하면 시도를 남기고 누르며, 열린 주문서의 합계로 같은 승인을 이어 한 번 결제한다")
    void opensSheetToReadUnknownTotal() {
        acceptTotal();
        judgedOpening = checkoutScreen();
        opensSheet(null);

        assertThat(click(itemsOnly(18900), false)).as(status).isTrue();
        assertThat(status).isEqualTo("purchase_continues");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.NOT_SENT);
        assertThat(clicks).hasValue(1);

        paysNow();
        assertThat(click(order("컵", 0, 21900, false), false)).isTrue();
        assertThat(status).isEqualTo("checking_orders");
        assertThat(clicks).hasValue(2);
        assertThat(openingAsked).as("합계가 있으면 묻지 않는다").hasValue(1);
    }


    @Test
    @DisplayName("주문서만 연다고 판단했어도 누른 뒤 주문서만 열린 것을 확인하지 못하면 시도가 남아 다시 누르지 않는다")
    void judgedOpeningStillCountsAsSent() {
        acceptTotal();
        judgedOpening = checkoutScreen();

        assertThat(click(itemsOnly(18900), false)).isTrue();
        assertThat(status).isEqualTo("checking_orders");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flow().choice().current().totalUnread()).isTrue();

        assertThat(click(itemsOnly(18900), false)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("주문서만 연다고 판단했어도 상품 금액만으로 승인한 금액보다 크면 누르지 않고 금액 확인 카드로 묻고, 판단하는 사이 화면이 바뀌었으면 시도도 남기지 않는다")
    void judgedOpeningKeepsOtherChecks() {
        acceptTotal();
        judgedOpening = ScreenRead.failed(PageReadStatus.PAGE_CHANGED).with(new PageDialogs(null, List.of(new PageDialog("alert", "품절된 상품입니다"))));
        assertThat(click(itemsOnly(18900), false)).isFalse();
        assertThat(status).isEqualTo("purchase_page_changed");
        assertThat(closedAlerts).as("화면이 바뀐 까닭").isEqualTo(List.of("품절된 상품입니다"));
        assertThat(actions.findPaymentRoots(user.id(), conversationId())).isEmpty();

        judgedOpening = checkoutScreen();
        assertThat(click(itemsOnly(21901), false)).isFalse();
        assertThat(status).isEqualTo("price_confirmation_required");
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.PRICE);
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("배송비를 모르는 승인에서 상품 금액만으로 다시 물어 수락받아도 배송비는 모르는 채라, 다음 제출도 주문서만 여는 단추인지 다시 판단하고 주문서의 합계가 더 크면 다시 묻는다")
    void acceptedItemsOnlyStillNeedsJudging() {
        acceptTotal();
        judgedOpening = checkoutScreen();
        assertThat(click(itemsOnly(22000), false)).isFalse();
        assertThat(status).isEqualTo("price_confirmation_required");
        assertThat(onlyCard().lastChoice().change().orderTotalKrw()).as("배송비를 더하지 않은 상품 금액이다").isEqualTo(22000);
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();

        judgedOpening = null;
        assertThat(click(itemsOnly(22000), false)).as("주문서만 연다는 답이 없다").isFalse();
        assertThat(status).isEqualTo("purchase_total_required");
        assertThat(openingAsked).hasValue(2);
        assertThat(clicks).hasValue(0);

        judgedOpening = checkoutScreen();
        opensSheet(null);
        assertThat(click(itemsOnly(22000), false)).as(status).isTrue();
        assertThat(status).isEqualTo("purchase_continues");
        paysNow();
        assertThat(click(order("컵", 0, 25000, false), false)).as("배송비가 든 합계는 수락한 적이 없다").isFalse();
        assertThat(status).isEqualTo("price_confirmation_required");
        assertThat(clicks).hasValue(1);
    }


    /** 화면에서 읽은 오른 합계를 수락해, 승인한 금액에 든 배송비를 모르는 승인이다. */
    private void acceptTotal() {
        choose(0);
        assertThat(click(order("컵", 0, 21900, false), false)).isFalse();
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();
    }


    @ParameterizedTest(name = "실제 금액={0}")
    @ValueSource(longs = {18900, 21900})
    @DisplayName("주문 합계를 모르고 누른 구매의 실제 금액이 승인한 금액보다 크면 완료로 닫고 실제 금액과 차이를 함께 알리게 한다. 크지 않으면 덧붙이지 않는다")
    void tellsActualAmountAboveApproval(long paid) {
        choose(0);
        assertThat(click(itemsOnly(18900), false)).isTrue();
        clock.advance(Duration.ofMinutes(1));
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"matchedSite\": null, \"reason\": \"테스트 판정\"}");
        String reply = flows.report(user.id(), conversationId(), caller.id(), flow().lookup().lookupId(), PaymentReports.read(true, List.of(
            new PaymentOrderReport.Line("컵", paid, 1, clock.instant(), null, PaymentOrderReport.Source.ORDERS, "CONFIRMED", "one", List.of(), "ORDER_TOTAL")), true, true));

        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(reply).contains("결제 완료로 닫았다");
        String over = "실제 금액은 21,900원으로, 승인한 18,900원보다 3,000원 많다";
        assertThat(reply.contains(over)).isEqualTo(paid > 18900);
        assertThat(paymentFact().contains(over)).as("이어 가는 비서가 읽는 글").isEqualTo(paid > 18900);
    }


    @ParameterizedTest(name = "새로 열린 탭={0}")
    @NullSource
    @ValueSource(strings = "SHEET")
    @DisplayName("누른 뒤 서버가 읽은 화면에서 주문서만 열린 것을 확인하면 기록을 풀고, 같은 승인으로 이어서 한 번 결제한다")
    void continuesFromOpenedSheet(String tab) {
        choose(0);
        long before = onlyCard().lastChoice().revision();
        opensSheet(tab);
        assertThat(click(itemsOnly(18900), false)).isTrue();
        assertThat(status).isEqualTo("purchase_continues");
        assertThat(told).isEqualTo(new ToldCard(id.toString(), onlyCard().lastChoice().revision()));
        assertThat(onlyCard().lastChoice().revision()).isGreaterThan(before);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.NOT_SENT);

        if (tab != null) {
            screenTab = tab;
        }
        paysNow();
        // 시도 번호의 시각이 같으면 어느 묶음이 나중인지 가릴 수 없다
        clock.advance(Duration.ofSeconds(1));
        assertThat(click(raised(18901, 18901, null), false)).as("이어 갈 때도 오르면 묻는다").isFalse();
        assertThat(status).isEqualTo("price_confirmation_required");
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();
        assertThat(click(raised(18901, 18901, null), false)).isTrue();
        assertThat(click(raised(18901, 18901, null), false)).as("결제한 뒤").isFalse();
        assertThat(clicks).as("주문서를 연 누르기와 결제").hasValue(2);
    }


    @Test
    @DisplayName("주문서가 열린 것을 확인한 뒤 승인한 금액 그대로면 다시 묻지 않고 한 번만 결제한다")
    void paysOnceFromOpenedSheet() {
        choose(0);
        opensSheet(null);
        assertThat(click(itemsOnly(18900), false)).isTrue();
        paysNow();
        clock.advance(Duration.ofSeconds(1));
        assertThat(click(order("컵", 0, 18900, false), false)).isTrue();
        assertThat(status).isEqualTo("checking_orders");
        assertThat(click(order("컵", 0, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("주문서만 열린 것을 확인한 누르기는 결제 제출로 세지 않아, 뒤에 찾은 주문을 알리는 글이 비서가 결제를 제출했다고 하지 않는다")
    void openedSheetIsNotToldAsSubmitted() {
        approvedOnTab();
        opensSheet(null);
        assertThat(click(itemsOnly(18900), false)).isTrue();
        assertThat(status).isEqualTo("purchase_continues");
        paysNow();
        clock.advance(Duration.ofMinutes(1));
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        judgeRuns.answer(FOUND_FIRST);

        assertThat(checked(true, List.of(seen("컵", 18900L)))).contains("이미 들어가 있어 결제하지 않고 마무리했다");

        assertThat(flow().settlement().submitted()).isFalse();
        assertThat(paymentFact()).contains("결제 완료로 닫았다").doesNotContain("비서가 결제를 제출한 기록은 있지만", "번 제출했다", "비서가 제출한 결제다");
        assertThat(clicks).as("주문서를 연 누르기뿐이다").hasValue(1);
    }


    @Test
    @DisplayName("누른 뒤 화면이 넘어가는 중이라 읽지 못했으면 다시 읽고, 주문서만 열렸으면 같은 승인으로 이어 간다")
    void rereadsMovingScreenAndContinues() {
        choose(0);
        opensSheet(null);
        movingReads = 1;
        whileMoving = () -> assertThat(flow().phase()).as("다시 읽는 동안에도 보낸 기록이 남아 있다").isEqualTo(PaymentPhase.RESUBMITTING);

        assertThat(click(itemsOnly(18900), false)).isTrue();

        assertThat(status).isEqualTo("purchase_continues");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.NOT_SENT);
        assertThat(clicks).as("단추는 다시 누르지 않는다").hasValue(1);
    }


    @Test
    @DisplayName("다시 읽은 화면에서 결제가 끝났으면 보낸 것으로 두고 주문 내역을 본다")
    void rereadsMovingScreenAndKeepsRecord() {
        choose(0);
        movingReads = 1;
        assertThat(click(itemsOnly(18900), false)).isTrue();
        assertThat(status).as("결제가 끝난 화면").isEqualTo("checking_orders");
        assertThat(reads).hasValue(2);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("화면이 계속 넘어가는 중이면 정한 수만 다시 읽고 보낸 것으로 둔다")
    void stopsRereadingAfterLimit() {
        choose(0);
        opensSheet(null);
        movingReads = Integer.MAX_VALUE;
        assertThat(click(itemsOnly(18900), false)).isTrue();
        assertThat(status).isEqualTo("checking_orders");
        assertThat(reads).hasValue(3);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("사람이 화면을 넘겨받았거나 탭이 닫혔으면 다시 읽지 않고 보낸 것으로 둔다")
    void doesNotRereadTakenOrClosedTab() {
        choose(0);
        opensSheet(null);
        movingReads = 1;
        tabStays = false;
        assertThat(click(itemsOnly(18900), false)).isTrue();
        assertThat(status).isEqualTo("checking_orders");
        assertThat(reads).hasValue(1);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("다시 읽거나 화면을 판단하는 사이 사용자가 그만두면 주문서가 보여도 보내지 않은 것으로 바꾸지 않는다")
    void keepsRecordWhenStoppedAfterPress(boolean moving) {
        choose(0);
        opensSheet(null);
        Runnable stop = () -> jdbc.update("update agent_execution set status = 'CANCELLED' where id = ?", caller.id());
        if (moving) {
            movingReads = 1;
            whileMoving = stop;
        } else {
            whileJudging = stop;
        }
        assertThat(click(itemsOnly(18900), false)).isTrue();
        assertThat(status).isEqualTo("checking_orders");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("누른 뒤의 화면이 결제 전인지 확인하지 못하면 결제 단추가 보여도 기록을 풀지 않고 주문 내역을 본다")
    void keepsRecordWhenUnsure() {
        choose(0);
        opensSheet(null);
        stillToPress = null;
        assertThat(click(itemsOnly(18900), false)).isTrue();
        assertThat(status).isEqualTo("checking_orders");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(click(itemsOnly(18900), false)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("누른 응답을 잃으면 기록을 풀지 않고, 다시 누르지 않고 주문 내역을 본다")
    void keepsRecordWhenResponseIsLost() {
        choose(0);
        opensSheet(null);
        var order = itemsOnly(18900);
        assertThatThrownBy(() -> click(order, false, () -> {
            throw new IllegalStateException("page act failed");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(click(itemsOnly(18900), false)).isFalse();
        assertThat(status).isEqualTo("checking_orders");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("승인과 같은 금액이어도 주문 수량이나 대조한 옵션이 다르면 제출을 기록하거나 결제 단추를 누르지 않는다")
    void rejectsWrongSubmissionConfiguration() {
        choose(0);
        long revision = onlyCard().lastChoice().revision();
        var wrongQuantity = new Order(id, revision, "컵", "가게", List.of(), List.of(), 2, 0, CARD, "집", 18900, 18900, true);
        var wrongOptions = new Order(id, revision, "컵", "가게", List.of("파란색"), List.of("색 파랑"), 1, 0, CARD, "집", 18900, 18900, true);
        assertThat(click(wrongQuantity, true)).isFalse();
        assertThat(click(wrongOptions, true)).isFalse();
        assertThat(clicks).hasValue(0);
        assertThat(actions.findPaymentRoots(user.id(), conversationId())).isEmpty();
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
    }


    @Test
    @DisplayName("모델이 같은 주문으로 판단하면 선택 문구와 달라도 화면에서 보고한 주문 조건을 그대로 기록한다")
    void recordsObservedOrder() {
        choose(2000);
        var observed = new Order(id, onlyCard().lastChoice().revision(), "컵 (화이트)", "가게 본점", List.of("흰색"), List.of(), 1,
            2000, "가족카드 1234", "집 기본", 18900, 16900, true);
        assertThat(click(observed, true)).isTrue();
        var attempt = flow().choice().current();
        assertThat(attempt.product()).isEqualTo("컵 (화이트)");
        assertThat(attempt.store()).isEqualTo("가게 본점");
        assertThat(attempt.options()).containsExactly("흰색");
        assertThat(attempt.quantity()).isEqualTo(1);
        assertThat(attempt.pointsKrw()).isEqualTo(2000);
        assertThat(attempt.card()).isEqualTo("가족카드 1234");
        assertThat(attempt.destination()).isEqualTo("집 기본");
        assertThat(clicks).hasValue(1);
    }


    /** 결제를 사람이 확정하는지에 대한 비서의 답만 바꾼 주문이다. 모르면 비운다. */
    private Order raised(long total, long charge, Boolean humanConfirms) {
        return new Order(id, onlyCard().lastChoice().revision(), "컵", "가게", List.of(), List.of(), 1, total - charge, CARD, "집", total, charge, humanConfirms);
    }


    @ParameterizedTest(name = "사람이 확정하는 결제라는 비서의 답={0}")
    @NullSource
    @ValueSource(booleans = {true, false})
    @DisplayName("첫 제출에서 1원이라도 오르면 누르지 않고 확인을 기다리며, 받으면 새 금액으로 한 번만 누른다")
    void raisedFirstSubmissionWaits(Boolean humanConfirms) {
        choose(0);
        assertThat(click(raised(18901, 18901, humanConfirms), true)).isFalse();
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.PRICE);
        assertThat(click(raised(18901, 18901, humanConfirms), true)).as("확인을 기다리는 동안").isFalse();
        assertThat(click(null, false)).as("일반 조작").isFalse();
        assertThat(clicks).hasValue(0);
        assertThat(actions.findPaymentRoots(user.id(), conversationId())).isEmpty();

        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();

        assertThat(click(raised(18901, 18901, humanConfirms), true)).isTrue();
        assertThat(click(raised(18901, 18901, humanConfirms), true)).as("이미 제출한 뒤").isFalse();
        assertThat(flow().choice().current().orderTotalKrw()).isEqualTo(18901);
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "사람이 확정하는 결제라는 비서의 답={0}")
    @NullSource
    @ValueSource(booleans = {true, false})
    @DisplayName("주문 합계는 그대로이고 청구액만 1원 올라도 확인을 기다리고, 거절하면 누르지 않는다")
    void raisedChargeOnlyWaits(Boolean humanConfirms) {
        choose(2000);
        assertThat(click(raised(18900, 16901, humanConfirms), true)).isFalse();
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.PRICE);

        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), false);

        assertThat(click(raised(18900, 16901, humanConfirms), true)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "사람이 확정하는 결제라는 비서의 답={0}")
    @NullSource
    @ValueSource(booleans = {true, false})
    @DisplayName("인증이 만료돼 다시 누를 때도 1원이라도 오르면 확인을 기다리고, 받으면 한 번만 다시 누른다")
    void raisedRetryWaits(Boolean humanConfirms) {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        empty(expired());
        assertThat(click(raised(18901, 18901, humanConfirms), true)).isFalse();
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.PRICE);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        assertThat(clicks).hasValue(1);

        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();

        assertThat(click(raised(18901, 18901, humanConfirms), true)).isTrue();
        assertThat(click(raised(18901, 18901, humanConfirms), true)).as("이미 다시 제출한 뒤").isFalse();
        assertThat(flow().choice().attempts()).extracting(a -> a.orderTotalKrw()).containsExactly(18900L, 18901L);
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("내린 금액으로 제출한 뒤 인증이 만료돼 다시 누를 때, 승인한 금액으로 돌아온 것은 묻지 않고 제출한다")
    void retryAtApprovedPriceAfterDecrease() {
        choose(0);
        assertThat(click(order("컵", 0, 18400, true), true)).isTrue();
        empty(expired());
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        assertThat(flow().choice().attempts()).extracting(a -> a.orderTotalKrw()).containsExactly(18400L, 18900L);
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("내린 금액으로 제출한 뒤 인증이 만료돼 다시 누를 때, 승인한 금액을 1원이라도 넘으면 묻고 제출하지 않는다")
    void retryAboveApprovedPriceAfterDecreaseWaits() {
        choose(0);
        assertThat(click(order("컵", 0, 18400, true), true)).isTrue();
        assertThat(onlyCard().lastChoice().chargeKrw()).as("카드에 보이는 금액").isEqualTo(18400);
        empty(expired());
        assertThat(click(order("컵", 0, 18901, true), true)).isFalse();
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.PRICE);
        assertThat(onlyCard().lastChoice().change().previousTotalKrw()).isEqualTo(18900);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("오른 금액을 거절한 뒤 카드 기한이 지나도 거절을 비서에게 한 번 알리고, 시간 지남으로 멈추거나 다시 찾기를 주지 않는다")
    void declinedPriceOutlivesDeadline() {
        choose(0);
        assertThat(click(order("컵", 0, 18901, true), true)).isFalse();
        Instant asked = clock.instant();
        clock.advance(Duration.ofMinutes(1));
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), false);
        clock.advance(Duration.ofMinutes(31));

        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.DECLINED);
        assertThat(onlyCard().lastChoice().canRetry()).as("다시 찾기").isFalse();
        var told = waits.of(subtaskId, asked);
        assertThat(told.timedOut()).isFalse();
        assertThat(told.inputs()).singleElement().asString().contains("결제하지 않고 이 구매를 마친다");
        var after = waits.of(subtaskId, clock.instant());
        assertThat(after.timedOut()).as("거절을 전한 실행이 끝난 뒤").isFalse();
        assertThat(after.inputs()).isEmpty();
        assertThat(click(order("컵", 0, 18900, true), true)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "수락한 뒤 지남={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("오른 금액에 답하지 않았거나 수락만 하고 기한이 지나면 지금처럼 시간 지남이고 제출하지 않는다")
    void unansweredOrAcceptedPriceStillExpires(boolean accepted) {
        choose(0);
        assertThat(click(order("컵", 0, 18901, true), true)).isFalse();
        if (accepted) {
            offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
            nextRun();
        }
        clock.advance(Duration.ofMinutes(31));

        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.EXPIRED);
        assertThat(waits.of(subtaskId, Instant.EPOCH).timedOut()).isTrue();
        assertThat(click(order("컵", 0, 18901, true), true)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    /** 답을 받고 이어 가는 새 실행이 부르게 한다. */
    void nextRun() {
        jdbc.update("update agent_execution set started_at = ? where id = ?", Timestamp.from(clock.instant().plusMillis(1)), caller.id());
        caller = owners.resolve(profile, session, session);
    }


    @Test
    @DisplayName("확인 카드를 띄운 실행이 끝나기 전에 수락하면 그 실행은 제출하지도 화면을 묶지도 못하고, 이어 가는 실행이 한 번만 제출한다")
    void acceptedBeforeRunEndsSubmitsOnceInNextRun() {
        choose(0);
        assertThat(click(order("컵", 0, 18901, true), true)).isFalse();
        // 실행이 시작된 뒤에 사람이 답한다. 멈춘 시계로는 두 시각이 같다
        clock.advance(Duration.ofMinutes(1));
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);

        assertThat(grants.progress(caller)).contains(PurchasePreparationGrants.ChoiceProgress.WAITING);
        assertThat(grants.bind(caller, "tab", now, "doc", true)).as("수락 전에 시작한 실행").isEmpty();
        assertThat(click(order("컵", 0, 18901, true), true)).as("수락 전에 시작한 실행").isFalse();
        assertThat(clicks).hasValue(0);

        nextScreenTurn();
        nextRun();
        assertThat(grants.progress(caller)).contains(PurchasePreparationGrants.ChoiceProgress.APPROVED);
        assertThat(click(order("컵", 0, 18901, true), true)).isTrue();
        assertThat(click(order("컵", 0, 18901, true), true)).as("이미 제출한 뒤").isFalse();
        assertThat(clicks).hasValue(1);
    }


    /** 확인 카드가 뜨면 실행이 끝나, 답을 받은 새 실행은 화면을 맡은 때를 새로 받는다. */
    void nextScreenTurn() {
        clock.advance(Duration.ofMinutes(1));
        now = clock.instant();
    }


    @Test
    @DisplayName("첫 제출에서 오른 금액을 수락한 뒤 화면을 새로 맡아도 수락한 금액으로 한 번만 제출한다")
    void acceptedPriceBindsNextScreen() {
        choose(0);
        assertThat(click(order("컵", 0, 18901, true), true)).isFalse();
        nextScreenTurn();
        assertThat(click(order("컵", 0, 18901, true), true)).as("수락하기 전").isFalse();
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();

        long accepted = onlyCard().lastChoice().revision();
        var wrongQuantity = new Order(id, accepted, "컵", "가게", List.of(), List.of(), 2, 0, CARD, "집", 18901, 18901, true);
        assertThat(click(wrongQuantity, true)).as("수량이 다른 주문서").isFalse();
        assertThat(clicks).hasValue(0);
        assertThat(click(order("컵", 0, 18901, true), true)).isTrue();

        nextScreenTurn();
        assertThat(click(order("컵", 0, 18901, true), true)).as("제출한 뒤 다시 맡은 화면").isFalse();
        assertThat(flow().choice().current().orderTotalKrw()).isEqualTo(18901);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("오른 금액을 수락하고 새로 맡은 화면에서 더 오르면 제출하지 않고 다시 묻는다")
    void acceptedPriceStaysBaselineOnNextScreen() {
        choose(0);
        assertThat(click(order("컵", 0, 18901, true), true)).isFalse();
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();
        nextScreenTurn();
        assertThat(click(order("컵", 0, 18902, true), true)).isFalse();
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.PRICE);
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("오른 금액을 거절한 승인으로는 같은 화면, 새 탭, 새로 맡은 화면 어디에서도, 금액이 처음으로 돌아와도 제출하지 않는다")
    void declinedApprovalNeverSubmits() {
        choose(0);
        assertThat(click(order("컵", 0, 18901, true), true)).isFalse();
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), false);
        long revision = onlyCard().lastChoice().revision();

        for (long total : List.of(18901L, 18900L, 18000L)) {
            assertThat(click(order("컵", 0, total, true), true)).as("거절한 화면에서 %d원", total).isFalse();
        }
        nextScreenTurn();
        nextRun();
        for (long total : List.of(18901L, 18900L, 18000L)) {
            assertThat(click(order("컵", 0, total, true), true)).as("새로 맡은 화면에서 %d원", total).isFalse();
            for (String tab : List.of("tab", "other")) {
                assertThat(grants.bind(caller, tab, now, "doc", true)).as("탭 %s", tab).isEmpty();
                var forged = new PurchasePreparationGrants.Bound(id, revision, tab, now, "doc");
                assertThatThrownBy(() -> submissions.claim(caller, forged, order("컵", 0, total, true))).isInstanceOf(RuntimeException.class);
            }
        }
        assertThatThrownBy(() -> offers.confirmPrice(user, id, revision, true)).as("거절을 수락으로 바꾸기").isInstanceOf(ApiException.class);
        assertThat(actions.findPaymentRoots(user.id(), conversationId())).isEmpty();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("인증 만료 뒤 다시 준비하다 오른 금액을 수락하고 화면을 새로 맡아도 한 번만 다시 제출한다")
    void acceptedRetryPriceBindsNextScreen() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        empty(expired());
        nextScreenTurn();
        assertThat(click(order("컵", 0, 18901, true), true)).isFalse();
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();

        nextScreenTurn();
        assertThat(click(order("컵", 0, 18901, true), true)).isTrue();
        nextScreenTurn();
        assertThat(click(order("컵", 0, 18901, true), true)).as("다시 제출한 뒤 다시 맡은 화면").isFalse();
        assertThat(flow().choice().attempts()).extracting(a -> a.orderTotalKrw()).containsExactly(18900L, 18901L);
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("지난 화면의 인증 카드가 열린 채 다시 준비하던 비서가 묻고 답을 받으면, 보던 화면 그대로 이어 가 한 번만 제출한다")
    void resumesOnSameScreenAfterQuestion() {
        askedWhileReopening();
        answered();

        assertThat(click(order("컵", 0, 18900, true), true)).as("답을 받고 이어 간 실행").isTrue();
        assertThat(click(order("컵", 0, 18900, true), true)).as("이미 다시 제출한 뒤").isFalse();
        assertThat(clicks).as("처음 제출과 다시 제출").hasValue(2);
    }


    @Test
    @DisplayName("묻고 답을 기다리는 사이 화면을 다른 일에 내줬으면, 답을 받아도 앞선 승인으로 제출하지 않는다")
    void doesNotSubmitWhenScreenPassedDuringQuestion() {
        askedWhileReopening();
        jdbc.update("update user_browser set screen_passed_at = ? where user_id = ?", Timestamp.from(clock.instant()), user.id());
        answered();

        assertThat(click(order("컵", 0, 18900, true), true)).isFalse();
        assertThat(clicks).as("처음 제출 한 번").hasValue(1);
    }


    /** 인증이 만료돼 다시 준비하던 실행이 새로 켠 브라우저의 화면을 맡은 뒤 질문을 띄우고 끝난다. 앞 화면에서 띄운 인증 카드는 열려 있다. */
    void askedWhileReopening() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        clock.advance(Duration.ofSeconds(1));
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        assertThat(handoff().handoff().closedAt()).as("앞 화면의 인증 카드").isNull();
        clock.advance(Duration.ofMinutes(1));
        browserRunning(clock.instant());
        clock.advance(Duration.ofMinutes(1));
        takeScreen();
        assertThat(grants.bind(caller, "tab", now, "doc", true)).as("묻기 전 실행이 맡은 화면").isPresent();

        clock.advance(Duration.ofMinutes(1));
        jdbc.update("update agent_execution set ask_text = '{}', asked_at = ?, status = 'SUCCEEDED' where id = ?", Timestamp.from(clock.instant()), caller.id());
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        turns.refresh(user.id());
        clock.advance(Duration.ofMinutes(1));
    }


    private void answered() {
        jdbc.update("update agent_execution set ask_answered_at = ?, status = 'RUNNING' where id = ?", Timestamp.from(clock.instant()), caller.id());
        jdbc.update("update delegated_subtask set status = 'RUNNING' where id = ?", subtaskId);
        turns.refresh(user.id());
        nextRun();
        clock.advance(Duration.ofMinutes(1));
        takeScreen();
    }


    /** 하위 작업이 브라우저 차례를 받고, 지금 화면이 시작된 시각을 읽는다. */
    private void takeScreen() {
        assertThat(turns.request(user.id(), BrowserTurnKeys.subtask(subtaskId), conversationId(), true).granted()).isTrue();
        now = jdbc.queryForObject("select greatest(started_at, coalesce(screen_passed_at, started_at)) from user_browser where user_id = ?", Timestamp.class,
            user.id()).toInstant();
    }


    @Test
    @DisplayName("클릭 직전 화면이 바뀌면 누르지 않은 시도를 남기고 새 개정에서만 한 번 제출한다")
    void changedBeforeFirstSend() {
        choose(0);
        var first = order("컵", 0, 18900, false);
        assertThat(changed(first)).isFalse();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.NOT_SENT);
        assertThat(grants.bind(caller, "other", now, "doc", true)).isEmpty();
        assertThat(click(first, false)).isFalse();
        assertThat(clicks).hasValue(0);
        clock.advance(Duration.ofMinutes(1));
        assertThat(click(order("컵", 0, 18900, false), false)).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flow().choice().attempts()).hasSize(1);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("인증 만료 뒤 재시도 직전에 화면만 바뀌면 기존 주문 내역과 한 번의 재시도 기회를 유지한다")
    void changedBeforeRetry() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var original = flow().choice().current();
        empty(expired());
        assertThat(changed(order("컵", 0, 18900, true))).isFalse();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        assertThat(flow().choice().attempts()).containsExactly(original.unpaid(true));
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        assertThat(flow().retried()).isTrue();
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("포인트 전액 사용은 카드 없이 한 번만 누르고 인증 화면을 같은 결제 묶음에 붙인다")
    void fullPoints() {
        choose(18900);
        assertThat(click(order("컵", 18900, 18900, true), true)).isTrue();
        assertThat(flow().choice().current().chargeKrw()).isZero();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.HANDED);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("전액 포인트로 고른 뒤 주문 합계가 내려가면 새 합계까지만 쓰고 카드 없이 한 번 누른다")
    void fullPointsAfterDiscount() {
        choose(18900);
        assertThat(click(order("컵", 18400, 18400, false), false)).isTrue();
        var attempt = flow().choice().current();
        assertThat(attempt.pointsKrw()).isEqualTo(18400);
        assertThat(attempt.card()).isNull();
        assertThat(attempt.chargeKrw()).isZero();
        assertThat(onlyCard().lastChoice().pointsKrw()).isEqualTo(18400);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("금액이 오른 뒤 다시 오르면 또 확인받고 거절하면 제출하지 않는다")
    void immediateIncrease() {
        choose(0);
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        offers.confirmPrice(user, id, 5, true);
        nextRun();
        assertThat(click(order("컵", 0, 19500, false), false)).isFalse();
        offers.confirmPrice(user, id, 7, false);
        assertThat(click(order("컵", 0, 19500, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("금액이 내려가면 확인을 묻지 않고 안내를 저장한 뒤 한 번 누른다")
    void decrease() {
        choose(0);
        assertThat(click(order("컵", 0, 18400, false), false)).isTrue();
        assertThat(onlyCard().lastChoice().change()).isNotNull();
        assertThat(flow().choice().current().orderTotalKrw()).isEqualTo(18400);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("두 요청이 같은 개정을 동시에 제출해도 결제 묶음과 전송은 하나뿐이다")
    void concurrentClaim() throws Exception {
        choose(0);
        var order = order("컵", 0, 18900, true);
        var start = new CyclicBarrier(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Boolean> attempt = () -> {
                start.await(10, TimeUnit.SECONDS);
                try {
                    return click(order, true);
                } catch (ApiException stale) {
                    return false;
                }
            };
            var one = executor.submit(attempt);
            var two = executor.submit(attempt);
            assertThat(List.of(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
        assertThat(clicks).hasValue(1);
        assertThat(actions.findPaymentRoots(user.id(), conversationId())).hasSize(1);
    }


    @Test
    @DisplayName("결제 전에 넘겼던 화면을 마쳤다고 한 뒤 새로 승인한 구매는 같은 탭에서 옛 정리 기록에 막히지 않는다")
    void approvedPurchaseComesBeforeOldWrapping() {
        wrapped();
        assertThat(popup("tab")).as("승인 전에는 정리 중인 탭이다").isEqualTo(Decision.REFUSE);
        clock.advance(Duration.ofMinutes(1));
        choose(0);
        assertThat(popup("tab")).as("승인했어도 맡은 탭이 정해지기 전이다").isEqualTo(Decision.REFUSE);

        assertThat(grants.bind(caller, "tab", now, "doc", true)).isPresent();

        assertThat(popup("tab")).isEqualTo(Decision.NONE);
    }


    @Test
    @DisplayName("새로 승인한 구매가 다른 탭을 맡았으면 옛 정리 중인 탭은 그대로 거절 단추만 받는다")
    void approvedPurchaseOnAnotherTabKeepsOldWrapping() {
        wrapped();
        clock.advance(Duration.ofMinutes(1));
        choose(0);
        assertThat(grants.bind(caller, "other", now, "doc", true)).isPresent();

        assertThat(popup("tab")).isEqualTo(Decision.REFUSE);
    }


    @Test
    @DisplayName("승인한 구매를 진행하다 넘긴 화면을 사람이 마쳤다고 하면 이미 결제했을 수 있어 그 승인으로 더 누르지 않는다")
    void approvalBeforeWrappingDoesNotOpenPaidScreen() {
        choose(0);
        assertThat(grants.bind(caller, "tab", now, "doc", true)).isPresent();
        clock.advance(Duration.ofMinutes(1));
        wrapped();

        assertThat(popup("tab")).isEqualTo(Decision.REFUSE);
    }


    void approvedOnTab() {
        choose(0);
        assertThat(grants.bind(caller, "tab", now, "doc", true)).isPresent();
        clock.advance(Duration.ofMinutes(1));
    }


    boolean pay() {
        return click(order("컵", 0, 18900, false), false);
    }


    @Test
    @DisplayName("서버가 다시 뜬 뒤의 점검이 지킬 탭에 사람에게 넘긴 주문서가 들고, 결제가 아닌 단추 앞에서 넘긴 탭과 닫힌 주문서는 들지 않는다")
    void keepsHandedSheetTab() {
        assertThat(screenApprovals.handOffBrowser(user, caller.id(), "post-tab")).isTrue();
        handStep("sheet-tab");
        assertThat(handoffRows.findOpenPaymentTabs(user.id())).containsExactly("sheet-tab");

        jdbc.update("update connector_action set handoff_closed_at = CURRENT_TIMESTAMP where handoff_tab = 'sheet-tab' and user_id = ?", user.id());
        assertThat(handoffRows.findOpenPaymentTabs(user.id())).isEmpty();
    }


    @Test
    @DisplayName("승인 뒤 넘긴 주문서에서 사람이 직접 결제하고 다 했다고 하면 같은 승인으로 두 번째 결제를 보내지 않는다")
    void doesNotPayAgainAfterHandedSheetFinished() {
        approvedOnTab();
        wrapped();

        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("화면 조작이 사람 몫 단추 앞에서 멈춰 넘긴 주문서도 화면의 금액이 승인한 금액과 다르면 카드에 두 금액을 적는다")
    void tellsAmountDifferentOnStoppedStep() {
        approvedOnTab();

        handStep(caller, "tab", new PaymentHandoffs.Order("가게", "컵", List.of(), 1, 18901L));

        assertThat(handoffRows.findOpenPaymentTabs(user.id())).containsExactly("tab");
        assertThat(bodies.handoffNote(actions.findPaymentRoots(user.id(), conversationId()).getLast()))
            .isEqualTo("화면에서 읽은 금액 18,901원이 승인하신 18,900원과 달라요.");
    }


    @Test
    @DisplayName("승인한 구매의 주문서를 사용자에게 넘기면 남은 승인을 거두고, 그 승인으로는 화면을 맡지도 결제하지도 못한다")
    void withdrawsApprovalWhenSheetHanded() {
        approvedOnTab();

        handStep("tab");

        assertThat(cardStatus()).isEqualTo("RETRIED");
        assertThat(grants.bind(caller, "tab", now, "doc", true)).isEmpty();
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("승인한 구매의 주문서를 넘긴 뒤 사용자가 결제를 그만두고 다시 부탁하면, 앞 결제를 알린 새 결제 카드를 받아 새로 승인한 결제를 한 번 한다")
    void takesNewCardAfterHandedSheetStopped() {
        approvedOnTab();
        handStep("tab");
        flows.finished(handoff(), false);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.STOPPED);
        askedAgain();
        clock.advance(Duration.ofMinutes(1));

        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
        assertThat(onlyCard().lastChoice().closedNote()).contains("그만두셨어요");
        clock.advance(Duration.ofMinutes(1));
        approvedOnTab();

        assertThat(pay()).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("승인한 구매의 주문서를 넘긴 뒤 사용자가 결제했다고 하면, 내역을 확인하는 동안과 결과를 모르는 채 닫힌 뒤 모두 다른 주문이라고 밝혀도 새 결제 카드를 받지 않는다")
    void refusesNewCardAfterHandedSheetPaid() {
        approvedOnTab();
        handSheet(PaymentJudgement.Screen.UNREADABLE);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        cardMadeByEarlierRun();
        assertThat(candidates.receive(caller, ((ObjectNode)cupListing()).put("differentOrder", true))).as("내역 확인 중").contains("이미 사람에게 넘겼다")
            .doesNotContain("사람이 고를 카드");

        flows.report(user.id(), conversationId(), caller.id(), flow().lookup().lookupId(), PaymentReports.read(false, List.of(), true, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(candidates.receive(caller, ((ObjectNode)cupListing()).put("differentOrder", true))).as("결과 모름").contains("이미 사람에게 넘겼다")
            .doesNotContain("사람이 고를 카드");
        assertThat(cardStatus()).isEqualTo("RETRIED");
    }


    private String cardStatus() {
        return jdbc.queryForObject("select status from product_offer where user_id = ?", String.class, user.id());
    }


    /** 그만두면 하위 작업도 멈춘다. 다시 부탁한 구매는 새 하위 작업의 새 실행이 맡고, 앞 카드는 앞 실행에 남는다. */
    private void askedAgain() {
        cardMadeByEarlierRun();
        jdbc.update("update agent_execution set status = 'RUNNING', finished_at = null where hermes_session_id = ?", session);
        subtaskId = inSubtask("RUNNING");
        caller = withChoice("BUY");
    }


    /** 카드를 만든 실행은 끝났고, 승인을 받아 이어 간 실행이 지금 돈다. */
    private void cardMadeByEarlierRun() {
        jdbc.update("update product_offer set origin_execution_id = ? where user_id = ?", conversationRun().id(), user.id());
    }


    @Test
    @DisplayName("승인 뒤 넘긴 주문서의 내역을 확인하는 동안과 결제 결과를 모르는 채 닫힌 뒤에는 같은 승인으로 결제를 보내지 않는다")
    void doesNotPayWhileResultUnknown() {
        approvedOnTab();
        handSheet(PaymentJudgement.Screen.UNREADABLE);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(pay()).as("내역 확인 중").isFalse();

        flows.report(user.id(), conversationId(), caller.id(), flow().lookup().lookupId(), PaymentReports.read(false, List.of(), true, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(pay()).as("결과 모름").isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("승인 뒤 넘긴 주문서를 사람이 아직 돌려주지 않았으면 다른 실행 트리에서 이어 가도 결제를 보내지 않는다")
    void doesNotPayBeforeSheetReturned() {
        approvedOnTab();
        handStep("tab");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.HANDED);
        assertThat(heldPayments.open(caller.treeRootId() == null ? caller.id() : caller.treeRootId())).as("같은 실행 트리의 누르기는 도구가 막는다").isTrue();

        assertThat(pay()).as("도구의 트리 확인을 지나온 제출").isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("주문서를 돌려받은 뒤 정리가 끝나지 않았으면 새로 승인해도 결제하지 않고, 사용자가 그만둔 결제를 알린 새 카드를 승인하면 한 번 결제한다")
    void paysOnlyWithCardThatToldClosedPayment() {
        wrapped();
        clock.advance(Duration.ofMinutes(1));
        approvedOnTab();
        assertThat(pay()).as("정리 중").isFalse();
        assertThat(clicks).hasValue(0);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var first = actions.findPaymentRoots(user.id(), conversationId()).getFirst();
            codec.seal(first, codec.open(first).orElseThrow().stopped(clock.instant()), null);
        });
        assertThat(pay()).as("그만둔 결제를 알리지 않은 카드").isFalse();
        assertThat(clicks).hasValue(0);
        clock.advance(Duration.ofMinutes(1));

        jdbc.update("delete from product_offer where user_id = ?", user.id());
        assertThat(candidates.receive(caller, cupListing())).as("같은 주문인지 밝히지 않음").contains("사용자가 닫은 결제").doesNotContain("사람이 고를 카드");
        assertThat(candidates.receive(caller, ((ObjectNode)cupListing()).put("differentOrder", true))).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
        assertThat(onlyCard().lastChoice().closedNote()).contains("그만두셨어요");
        clock.advance(Duration.ofMinutes(1));
        approvedOnTab();

        assertThat(pay()).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("승인 뒤 결제로 표시되지 않은 화면을 일반 카드로 넘겼다가 돌려받으면 사람이 거기서 결제했을 수 있어 주문 내역을 확인하기 전에는 누르지 않는다")
    void doesNotPayAgainAfterPlainScreenHandoff() {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);

        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("[없음] 돌려받은 뒤 주문 내역에 이 주문이 없으면 다시 승인받지 않고 한 번 결제한다")
    void paysOnceAfterOrdersAbsent() {
        approvedOnTab();
        plainReturned(HandoffNeed.LOGIN);
        assertThat(pay()).as("확인하기 전").isFalse();

        // 결제 내역이 없는 사이트도 있어 주문 내역만 읽었으면 충분하다
        assertThat(checked(true, List.of())).contains("이 주문이 없다", "다시 승인받지 않는다");

        assertThat(pay()).isTrue();
        assertThat(clicks).hasValue(1);
        assertThat(onlyCard().offerId()).as("같은 카드의 승인").isEqualTo(id);
    }


    @Test
    @DisplayName("[모름] 결제 전 확인은 하루 앞선 줄부터 빼지 않고 적게 하고, 금액이 같은 주문이 9시간 앞선 시각으로 보이면 판정 모델이 없음으로 답해도 결제하지 않으며 주문되지 않았다는 이유를 전하지 않는다")
    void sameAmountHoursEarlierDoesNotPay() {
        approvedOnTab();
        plainReturned(HandoffNeed.LOGIN);
        assertThat(pay()).as("확인하기 전").isFalse();
        assertThat(refusal).contains("+09:00 이고, 그보다 하루 앞선 줄부터 지금까지의 줄은 이번 주문이 아니라고 생각해도 빼지 않고 적는다. 작업 지식에 적힌 기간과 다르면 이 기간을 따른다", "하루 앞선 때부터 지금까지 줄이 없는 것을 본 때만");
        judgeRuns.answer("{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"일치하는 주문이 없다\"}");
        var earlier = new PaymentHandoffs.Line("컵", 18900L, 1, clock.instant().minus(Duration.ofHours(9)), null, "ORDERS", "CONFIRMED", "one", List.of(), "ORDER_TOTAL");

        assertThat(checked(true, List.of(earlier))).contains("화면을 처음 넘기기 하루 전부터의 내역", "이번 확인에서는 결제를 보내지 않았다")
            .doesNotContain("일치하는 주문이 없다", "다시 승인받지 않는다", "결제를 보내기 하루 전");

        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("[있음] 돌려받은 뒤 주문 내역에 이 주문이 있으면 결제하지 않고 이미 주문됐다고 알리며 완료로 마무리한다")
    void finishesWhenAlreadyOrdered() {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");

        assertThat(checked(true, List.of(seen("컵", 18900L)))).contains("이미 주문됐다고 알린다");

        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(waits.noRetryReason(subtaskId, Instant.EPOCH)).hasValueSatisfying(reason -> assertThat(reason).contains("다시 결제하거나 구매하지 않는다"));
        assertThat(reached("example.com")).as("사람이 직접 냈어도 그 사이트에서 결제됐다").isEqualTo("PAID");
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("결제 전 확인의 판정을 다시 묻는 사이 그 구매를 그만두면, 늦은 있음 답으로 완료하거나 승인을 거두지 않고 결제도 하지 않는다")
    void stoppedWhileJudgingBeforePaymentChangesNothing() {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        var asked = new AtomicInteger();
        judgeRuns.answer(run -> {
            if (asked.incrementAndGet() == 1) {
                return null;
            }
            jdbc.update("update delegated_subtask set status = 'STOPPED' where id = ?", subtaskId);
            return "{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}";
        });

        assertThat(checked(true, List.of(seen("컵", 18900L)))).contains("멈춰 보고를 반영하지 않았다");

        assertThat(asked).hasValue(2);
        assertThat(reached("example.com")).isNotEqualTo("PAID");
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "승인 뒤 화면을 도운 적이 있음={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("승인한 선택으로 비서가 제출한 결제가 내역에서 확인되면, 결과를 전하는 비서에게 비서가 제출한 결제라는 사실과 금액을 준다")
    void tellsAssistantPaid(boolean helped) {
        approvedOnTab();
        if (helped) {
            plainReturned(HandoffNeed.LOGIN);
            assertThat(pay()).isFalse();
            assertThat(checked(true, List.of())).contains("이 주문이 없다");
        }
        assertThat(pay()).isTrue();
        foundOrder(seen("컵", 18900L));

        assertThat(paymentFact()).contains("결제 완료로 닫았다", "사람이 승인한 대로 비서가 제출한 결제다", "18,900원").doesNotContain("알 수 없다", "사람이 넘겨받은");
    }


    @Test
    @DisplayName("비서가 제출한 뒤 사람이 다른 화면도 넘겨받았고 내역에 주문 시각이 없으면, 비서가 제출한 기록이 있다는 것만 적고 누가 냈는지는 모른다고 적는다")
    void tellsUnknownPayerAfterSubmission() {
        approvedOnTab();
        assertThat(pay()).isTrue();
        clock.advance(Duration.ofMinutes(1));
        otherScreenReturned();
        foundOrder(new PaymentHandoffs.Line("컵", 18900L, 1, null, null, "ORDERS", "CONFIRMED", "one", List.of(), "ORDER_TOTAL"));

        assertThat(paymentFact()).contains("비서가 결제를 제출한 기록은 있지만", "기록으로 알 수 없다", "짐작해서 전하지 않는다").doesNotContain("비서가 제출한 결제다");
    }


    @ParameterizedTest(name = "내역의 주문 시각이 {0}초 전")
    @CsvSource({"90,true", "0,false"})
    @DisplayName("비서가 제출하기 전에 찾은 주문은, 주문 시각이 사람이 화면을 넘겨받은 동안이면 사람이 낸 결제라고 적고 아니면 누가 냈는지 모른다고 적는다")
    void tellsPersonPaidOnlyWhileHanded(int secondsAgo, boolean person) {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        judgeRuns.answer(FOUND_FIRST);
        assertThat(checked(true, List.of(new PaymentHandoffs.Line("컵", 18900L, 1, clock.instant().minusSeconds(secondsAgo), null, "ORDERS", "CONFIRMED", "one",
            List.of(), "ORDER_TOTAL")))).contains("이미 주문됐다고 알린다");

        assertThat(paymentFact()).contains("결제 완료로 닫았다", "18,900원", person ? "사람이 넘겨받은 화면에서 낸 결제" : "기록으로 알 수 없다")
            .doesNotContain("비서가 제출한 결제다", "제출한 기록은 있지만", person ? "기록으로 알 수 없다" : "사람이 넘겨받은");
        assertThat(clicks).hasValue(0);
    }


    static final String FOUND_FIRST = "{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}";


    /** 결제를 보낸 뒤의 내역 확인에서 그 주문을 찾는다. */
    void foundOrder(PaymentHandoffs.Line line) {
        judgeRuns.answer(FOUND_FIRST);
        paymentHandoffs.report(user.id(), caller.id(), flow().lookup().lookupId(), PaymentReports.handed(true, List.of(line), true, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
    }


    String paymentFact() {
        return waits.paymentFacts(subtaskId, null).map(Object::toString).orElseThrow();
    }


    /** 결제를 보낸 뒤 인증이 만료돼 다시 준비하다가 다른 화면을 넘기고 돌려받는다. 앞서 보낸 결제의 주문은 화면을 넘기기 10분쯤 전에 들어갔다. */
    private PaymentHandoffs.Line paidBeforeHandoff() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        var late = seen("컵", 18900L);
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        clock.advance(Duration.ofMinutes(10));
        otherScreenReturned();
        assertThat(pay()).as("내역을 확인하기 전").isFalse();
        return late;
    }


    /** 인증 카드가 남은 탭과 겹치지 않게 다른 탭을 일반 카드로 넘겼다가 돌려받는다. */
    void otherScreenReturned() {
        screenApprovals.handOffScreen(user, caller.id(), "other", HandoffNeed.UNEXPECTED_PAGE, "화면을 확인해 주세요", null, true);
        var card = actions.findAll().stream().filter(row -> row.handoff() != null && "other".equals(row.handoff().tab())).findFirst().orElseThrow();
        clock.advance(Duration.ofMinutes(1));
        handoffCards.close(card, false, HandoffOutcome.DONE);
        clock.advance(Duration.ofMinutes(1));
    }


    @Test
    @DisplayName("결제를 보낸 뒤 만료로 다시 준비하던 중 다른 화면을 돌려받았으면, 넘기기 전에 보낸 결제의 주문을 앞선 주문이라고 버리지 않고 다시 결제하지 않는다")
    void earlierPaymentIsNotDroppedAsOldOrder() {
        var late = paidBeforeHandoff();
        judgeRuns.answer("{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");

        assertThat(checked(true, List.of(late))).contains("앞선 승인을 거뒀다");

        assertThat(pay()).isFalse();
        assertThat(clicks).as("처음 보낸 결제 한 번").hasValue(1);
    }


    @Test
    @DisplayName("보낸 결제가 만료된 뒤 읽은 내역에 이번 주문인지 애매한 줄이 있으면, 화면을 다시 읽거나 일을 이어 갈 때도 주문이 없다며 새 카드를 열라고 하지 않고 먼저 묻게 하며, 새 카드를 열면 그 글을 거둔다")
    void asksFirstWhileReselectingAfterAmbiguousOrder() {
        var late = paidBeforeHandoff();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        assertThat(checked(true, List.of(late))).contains("ask_user 로 한 번 묻는다");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);

        assertThat(List.of(screenNext(), continuations.of(caller.subtaskId()).orElseThrow().input())).allSatisfy(text -> assertThat(text)
            .contains("ask_user 로 한 번 묻고", "답을 받기 전에는 purchase_candidates 로 새 카드를 열지 않는다").doesNotContain("내역에 없어", "내역에 이 주문이 없어"));

        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        assertThat(screenNext()).contains("사람의 선택을 기다린다").doesNotContain("ask_user");
        assertThat(clicks).as("처음 보낸 결제 한 번").hasValue(1);
    }


    @Test
    @DisplayName("다시 준비하던 중 다른 화면을 돌려받고 확인한 내역에서 앞서 보낸 결제의 주문을 찾으면 완료로 마무리하고 다시 결제하지 않는다")
    void earlierPaymentFoundAfterHandoffCompletes() {
        var late = paidBeforeHandoff();
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");

        assertThat(checked(true, List.of(late))).contains("이미 주문됐다고 알린다");

        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(reached("example.com")).isEqualTo("PAID");
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(1);
    }


    /** 인증이 만료돼 같은 승인으로 다시 준비하던 일이 로그인 카드를 띄우고, 사람이 그 카드의 화면을 열었다 닫는다. 카드는 열려 있다. */
    ConnectorAction loginCardViewedWhileReopening() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        empty(expired());
        clock.advance(Duration.ofMinutes(1));
        screenApprovals.handOffScreen(user, caller.id(), "other", HandoffNeed.LOGIN, "로그인해 주세요", null, true);
        var card = actions.findAll().stream().filter(row -> row.handoff() != null && "other".equals(row.handoff().tab())).findFirst().orElseThrow();
        openScreen(card.publicId());
        assertThat(pay()).as("화면을 보는 동안").isFalse();
        clock.advance(Duration.ofMinutes(1));
        closeScreen();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        return card;
    }


    /** 로그인 카드의 다 했어요다. */
    void loginCardDone(ConnectorAction card) {
        assertThat(handoffCards.close(card, false, HandoffOutcome.DONE)).isTrue();
        clock.advance(Duration.ofMinutes(1));
        assertThat(pay()).as("내역을 새로 읽기 전").isFalse();
        assertThat(clicks).as("처음 보낸 결제 한 번").hasValue(1);
    }


    @Test
    @DisplayName("다시 준비하던 중 띄운 로그인 카드를 마친 뒤 새로 읽은 내역에 이 주문이 있으면, 다시 제출하지 않고 결제 완료로 끝낸다")
    void orderFoundAfterLoginCardWhileReopeningCompletes() {
        loginCardDone(loginCardViewedWhileReopening());
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");

        assertThat(checked(true, List.of(seen("컵", 18900L)))).contains("이미 주문됐다고 알린다");

        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("다시 준비하던 중 띄운 로그인 카드의 화면만 닫고 카드가 열려 있으면, 제출하지 않고 내역 확인도 시작하지 않고 기다린다")
    void openLoginCardWhileReopeningHoldsSubmission() {
        loginCardViewedWhileReopening();

        assertThat(pay()).isFalse();
        assertThat(refusal).contains("기다린다").doesNotContain("lookupId");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("다시 준비하던 중 띄운 로그인 카드에서 로그인만 하고 돌아왔고 새로 읽은 내역에 이 주문이 없으면, 다시 승인받지 않고 한 번만 결제한다")
    void paysOnceAfterLoginCardWhileReopening() {
        loginCardDone(loginCardViewedWhileReopening());

        assertThat(checked(true, List.of())).contains("이 주문이 없다", "다시 승인받지 않는다");

        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).as("돌아온 뒤 한 번").hasValue(2);
        assertThat(onlyCard().offerId()).as("같은 카드의 승인").isEqualTo(id);
        assertThat(pay()).as("보낸 뒤").isFalse();
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("다른 사이트에서 다시 고른 뒤 화면을 돌려받고 찾은 주문이 어느 사이트의 것인지 가리지 못하면, 완료로 마무리하고 실제 결제는 어느 사이트에도 남기지 않는다")
    void skipsPaidSiteOfFoundOrderWhenUnclear() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        clock.advance(Duration.ofMinutes(30));
        empty(expired());
        assertThat(candidates.receive(caller, JSON.readTree(cupListing().toString().replace("example.com", "example.net")))).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
        choose(0);
        clock.advance(Duration.ofMinutes(1));
        otherScreenReturned();
        assertThat(pay()).isFalse();
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 2, \"matchedSite\": null, \"reason\": \"테스트 판정\"}");

        assertThat(checked(true, List.of(seen("컵", 18900L)))).contains("이미 주문됐다고 알린다");

        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(reached("example.com")).isEqualTo("PAY_CARD");
        assertThat(reached("example.net")).isEqualTo("PAY_CARD");
    }


    @ParameterizedTest(name = "구매를 맡은 하위 작업={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("구매 단계와 일반 단계가 섞인 계획에서 승인한 카드가 없는 하위 작업이 내역을 보고해도, 오류 없이 그 번호를 기다리는 결제 묶음이 받는다")
    void reportWithoutApprovalReachesPaymentFlow(boolean purchase) {
        handSheet(PaymentJudgement.Screen.UNREADABLE);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        var lookup = flow().lookup().lookupId();
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        if (!purchase) {
            jdbc.update("update delegated_subtask set purchase_question_id = null, purchase_scope = null where id = ?", subtaskId);
        }

        paymentHandoffs.report(user.id(), caller.id(), lookup, PaymentReports.handed(true, List.of(), true, true));

        assertThat(flow().phase()).as("보고를 받아 닫았다").isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("[못 읽음] 돌려받은 뒤 주문 내역을 읽지 못하면 앞선 승인을 거두고 새로 승인받은 뒤에만 결제한다")
    void asksApprovalAgainWhenOrdersUnreadable() {
        approvedOnTab();
        plainReturned(HandoffNeed.DEVICE_CHECK);
        assertThat(pay()).isFalse();

        assertThat(checked(false, List.of())).as("읽지 못했으면 물을 주문이 없다").contains("앞선 승인을 거뒀다", "purchase_candidates", "주문 내역을 직접 확인해 달라고 알리고")
            .doesNotContain("ask_user");
        assertThat(screenNext()).contains("선택부터 받는다").doesNotContain("ask_user");

        assertThat(pay()).as("거둔 승인").isFalse();
        assertThat(clicks).hasValue(0);
        approvesAgain();
        assertThat(pay()).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("[다시 고른 구매] 인증이 만료돼 다시 고른 뒤 10분 넘게 지나 내역을 읽지 못해 승인을 거둬도, 앞선 결제 묶음이 바로 닫히지 않아 새 카드로 승인하면 한 번 결제한다")
    void keepsPaymentOpenForNewCardAfterWithdrawingFreshSelection() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        clock.advance(Duration.ofMinutes(30));
        empty(expired());
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
        choose(0);
        clock.advance(Duration.ofMinutes(11));
        otherScreenReturned();
        assertThat(pay()).isFalse();

        assertThat(checked(false, List.of())).contains("앞선 승인을 거뒀다");
        assertThat(screenNext()).contains("새 후보 카드를 띄우고").doesNotContain("ask_user");
        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).as("새 카드를 열 시간을 준다").isEqualTo(PaymentPhase.REAPPROVING);
        assertThat(pay()).as("거둔 승인").isFalse();
        assertThat(clicks).as("처음 보낸 결제 한 번").hasValue(1);
        clock.advance(Duration.ofMinutes(1));
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
        choose(0);
        assertThat(pay()).isTrue();
        assertThat(clicks).hasValue(2);
        assertThat(actions.findPaymentRoots(user.id(), conversationId())).as("같은 결제 묶음").hasSize(1);
    }


    @Test
    @DisplayName("[애매함] 이번 주문인지 가릴 수 없는 줄이 있으면 판정 모델이 없다고 해도 승인을 거두고 새 카드보다 먼저 이번 주문이 맞는지 묻게 하며, 10분 넘게 지나 다른 주문이라고 답해도 새 카드로 승인받아야 한 번 결제한다")
    void asksPersonFirstWhenOrdersAmbiguous() {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        // 판정 모델이 없다고 해도 넘긴 뒤의 같은 금액 줄은 이번 주문일 수 있다
        judgeRuns.answer("{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");

        assertThat(checked(true, List.of(seen("다른 이름", 18900L)))).contains("앞선 승인을 거뒀다", "이번 주문이 맞는지 ask_user 로 한 번 묻는다",
            "답을 받기 전에는 purchase_candidates 로 새 카드를 열지 않는다", "결제 승인이 아니다", "결제되지 않았다고 전하지 않는다");

        assertThat(screenNext()).as("화면을 다시 읽어도 먼저 묻게 한다").contains("ask_user 로 한 번 묻고", "이미 물었으면 다시 묻지 않는다").doesNotContain("선택부터 받는다");
        clock.advance(Duration.ofMinutes(11));
        limits.closeOverdue(clock.instant());
        assertThat(pay()).as("거둔 승인").isFalse();
        assertThat(clicks).hasValue(0);
        approvesAgain();
        assertThat(screenNext()).as("새 카드로 승인한 뒤").doesNotContain("ask_user");
        assertThat(pay()).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("[애매함] 판정 모델이 가리지 못한 줄이 주문 내역의 것이면 이번 주문이 맞는지 먼저 묻게 하고, 결제 내역의 줄뿐이면 보일 주문이 없어 읽지 못했을 때와 같은 글을 준다")
    void asksPersonOnlyAboutOrderLines() {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"수량이 보이지 않는다\"}");
        assertThat(checked(true, List.of(seen("컵", 17000L)))).contains("ask_user 로 한 번 묻는다", "수량이 보이지 않는다").doesNotContain("직접 확인해 달라고");

        approvesAgain();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        var payment = new PaymentHandoffs.Line("컵", 18900L, 1, clock.instant(), null, "PAYMENTS", "결제완료", "one", List.of(), "CHARGE");
        assertThat(checked(true, List.of(payment))).contains("주문 내역을 직접 확인해 달라고 알리고").doesNotContain("ask_user");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("[확인 뒤 다시 넘김] 내역을 확인한 뒤 화면을 다시 넘겼다가 돌려받으면 앞선 확인으로 결제하지 않고 새로 확인한다")
    void checksAgainAfterAnotherHandoff() {
        approvedOnTab();
        plainReturned(HandoffNeed.LOGIN);
        assertThat(pay()).isFalse();
        String first = checkId();
        assertThat(checked(true, List.of())).contains("이 주문이 없다");
        clock.advance(Duration.ofMinutes(1));
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);

        assertThat(pay()).as("앞선 확인").isFalse();
        assertThat(checkId()).isNotEqualTo(first);
        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(pay()).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("내역을 확인하는 사이에 화면을 넘겼다가 돌려받았으면 그 확인이 없음으로 끝나도 결제하지 않고 다시 확인한다")
    void checkStartedBeforeReturnIsNotEnough() {
        approvedOnTab();
        plainReturned(HandoffNeed.LOGIN);
        assertThat(pay()).isFalse();
        plainReturned(HandoffNeed.LOGIN);
        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("승인 뒤 넘긴 주문서가 만료돼 비서가 그 탭에서 주문 내역을 읽게 된 뒤에도, 카드가 열려 있으면 앞선 승인으로 결제하지 않는다")
    void readingOrdersNeverAllowsPayment() {
        approvedOnTab();
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED)).when(screens).judge(any(), any(), any(), any(), any());
        handStep(caller, "tab");
        flows.view(user.id(), caller.conversationId(), handoff().publicId(), true);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        popups.opened(caller, "tab", "https://shop.example/order/1", "https://shop.example/orders", "https://shop.example/orders");

        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("일반 카드로 넘긴 화면을 아직 돌려받지 않았으면 결제하지 않고 내역 확인도 시작하지 않고 기다린다")
    void waitsForPlainScreenReturn() {
        approvedOnTab();
        screenApprovals.handOffScreen(user, caller.id(), "tab", HandoffNeed.UNEXPECTED_PAGE, "화면을 확인해 주세요", null, true);

        assertThat(pay()).isFalse();
        assertThat(refusal).contains("기다린다").doesNotContain("lookupId");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("대화 밖에서 돈 실행이 같은 탭을 넘긴 채 남았으면 돌려줄 카드가 없으므로 기다리지 않고 승인한 구매를 한 번 결제한다")
    void ignoresHandoffWithoutConversation() {
        approvedOnTab();
        screenApprovals.handOffScreen(user, conversationRun().id(), "tab", HandoffNeed.UNEXPECTED_PAGE, "화면을 확인해 주세요", null, true);
        assertThat(jdbc.update("update connector_action set conversation_id = null where user_id = ? and handoff_tab = 'tab' and handoff_closed_at is null",
            user.id())).isEqualTo(1);

        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("승인하기 전에 넘겼다가 돌려받은 로그인은 주문 내역을 확인하지 않고 한 번 결제한다")
    void handoffBeforeApprovalNeedsNoCheck() {
        plainReturned(HandoffNeed.LOGIN);
        approvedOnTab();

        assertThat(pay()).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("내역을 확인하는 사이 결제 카드로 주문서를 넘겼으면 남은 승인을 거뒀으므로, 내역에 없다는 보고가 와도 앞선 승인으로 결제하라고 하지 않는다")
    void checkDoesNotClearHandedSheet() {
        approvedOnTab();
        plainReturned(HandoffNeed.LOGIN);
        assertThat(pay()).isFalse();
        String lookup = checkId();
        wrapped();
        clock.advance(Duration.ofMinutes(1));
        assertThat(report(lookup, true, List.of())).doesNotContain("이 주문이 없다");

        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("결제 전 확인에서 비었다고 본 근거 없이 줄이 없다고만 보고하면 주문이 없다고 보지 않고 앞선 승인을 거둬 내역 확인을 안내한다")
    void checkNeedsGroundForEmptyOrders() {
        approvedOnTab();
        plainReturned(HandoffNeed.LOGIN);
        assertThat(pay()).isFalse();

        assertThat(paymentHandoffs.report(user.id(), caller.id(), UUID.fromString(checkId()), new PaymentHandoffs.Report(false, List.of(), true, false, List.of())))
            .contains("확인하지 못해 앞선 승인을 거뒀다", "주문 내역을 직접 확인").doesNotContain("이 주문이 없다");

        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    /** 앞선 거절이 준 번호다. */
    String checkId() {
        int start = refusal.indexOf("lookupId=") + "lookupId=".length();
        assertThat(start).as(refusal).isGreaterThan("lookupId=".length());
        return refusal.substring(start, start + 36);
    }


    /** 비서가 주문 내역만 읽어 보고한다. */
    String checked(boolean ordersReadable, List<PaymentHandoffs.Line> lines) {
        return report(checkId(), ordersReadable, lines);
    }


    private String report(String lookup, boolean ordersReadable, List<PaymentHandoffs.Line> lines) {
        return paymentHandoffs.report(user.id(), caller.id(), UUID.fromString(lookup), PaymentReports.handed(false, lines, ordersReadable, false));
    }


    PaymentHandoffs.Line seen(String product, long amount) {
        return new PaymentHandoffs.Line(product, amount, 1, clock.instant(), null, "ORDERS", "CONFIRMED", "one", List.of(), "ORDER_TOTAL");
    }


    /** 비서가 결제 화면을 읽거나 누를 때 받는 다음 할 일이다. */
    String screenNext() {
        var gate = new BrowserPurchaseGrant(null, grants, mock(BrowserTabControl.class), mock(BrowserPageActs.class), new McpBrowserTabDefinitions(), null,
            submissions, new BrowserToolSites());
        return gate.paymentScreenNext(new McpCaller(user, caller, new McpCallContext(session, session, "call-next"))).orElseThrow();
    }


    /** 새 카드를 열어 다시 고른다. */
    void approvesAgain() {
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
        approvedOnTab();
    }


    /** 결제로 표시하지 않은 화면을 일반 카드로 넘겼다가 1분 뒤 돌려받는다. */
    void plainReturned(HandoffNeed need) {
        plainReturned(caller, need);
    }


    private void plainReturned(AgentExecution origin, HandoffNeed need) {
        screenApprovals.handOffScreen(user, origin.id(), "tab", need, "화면을 확인해 주세요", null, true);
        var card = actions.findAll().stream().filter(row -> row.handoff() != null && "tab".equals(row.handoff().tab()) && row.handoff().closedAt() == null)
            .findFirst().orElseThrow();
        clock.advance(Duration.ofMinutes(1));
        handoffCards.close(card, false, HandoffOutcome.DONE);
        clock.advance(Duration.ofMinutes(1));
    }


    /** submission 없이 purchase=true 로 같은 단추를 누른다. */
    private boolean pressWithoutSubmission() {
        return click(null, false);
    }


    @Test
    @DisplayName("승인 뒤 넘긴 주문서를 돌려받았으면 제출 표시 없이 purchase=true 로 단추를 눌러도 결제를 보내지 않는다")
    void doesNotPressWithoutSubmissionAfterSheetReturned() {
        approvedOnTab();
        wrapped();

        assertThat(pressWithoutSubmission()).isFalse();
        assertThat(refusal).as("거둔 승인으로는 누를 화면이 없어 다시 읽게 한다").contains("다시 읽");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("승인 뒤 일반 카드로 넘긴 화면을 돌려받았으면 제출 표시 없는 조작도 내역을 확인한 뒤에만 이어 간다")
    void checksOrdersBeforePressingWithoutSubmission() {
        approvedOnTab();
        plainReturned(HandoffNeed.LOGIN);

        assertThat(pressWithoutSubmission()).isFalse();
        assertThat(clicks).hasValue(0);
        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(pressWithoutSubmission()).isTrue();
    }


    @Test
    @DisplayName("돌려받은 주문서가 정리되기 전에 승인한 구매는 제출 표시 없이 purchase=true 로 눌러도 결제를 보내지 않는다")
    void doesNotPressWithNewApprovalBeforeSheetSettled() {
        wrapped();
        clock.advance(Duration.ofMinutes(1));
        approvedOnTab();

        assertThat(pressWithoutSubmission()).isFalse();
        assertThat(refusal).contains("이미 결제했을 수 있어", "내역을 한 번 더 확인");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("누르지 못해 서버가 다시 준비한 구매는 새 승인이 아니어서 그 사이 돌려받은 주문서가 있으면 결제하지 않는다")
    void preparingAgainIsNotApproval() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 18900, false), false, () -> {
            // 결제를 보내는 동안 구매 하위 작업의 주문서 넘기기는 거절되므로, 같은 탭을 대화의 비서가 넘긴다
            wrapped(conversationRun());
            clock.advance(Duration.ofMinutes(1));
        }, PageActStatus.SCREEN_CHANGED)).isFalse();
        clock.advance(Duration.ofMinutes(1));

        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("인증이 만료되고 내역에 주문이 없어도 그 사이 돌려받은 주문서가 있으면 앞선 승인으로 다시 열지 않고 새 선택을 받는다")
    void doesNotReopenAfterSheetReturned() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        var sent = handoff();
        // 결제를 보낸 하위 작업은 주문서를 넘기지 못하므로, 구매가 맡은 탭을 대화의 비서가 넘긴다
        handStep(conversationRun(), "tab");
        assertThat(handoff().id()).isNotEqualTo(sent.id());
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.UNREADABLE)).when(screens).judge(any(), any(), any(), any(), any());
        flows.finished(handoff(), true);
        clock.advance(Duration.ofMinutes(1));
        doReturn(new PaymentJudgement(PaymentJudgement.Screen.EXPIRED, false, null, null)).when(screens).judge(any(), any(), any(), any(), any());
        flows.view(user.id(), conversationId(), sent.publicId(), true);

        empty(sentFlow(sent).lookup().lookupId());

        assertThat(sentFlow(sent).phase()).isEqualTo(PaymentPhase.REAPPROVING);
        assertThat(pay()).isFalse();
        assertThat(clicks).as("처음 제출 한 번").hasValue(1);
    }


    private PaymentFlow sentFlow(ConnectorAction row) {
        return codec.open(actions.findById(row.paymentRootId()).orElseThrow()).orElseThrow();
    }


    @Test
    @DisplayName("주문서를 돌려받은 때와 승인한 때가 같으면 어느 쪽이 먼저인지 몰라 결제하지 않는다")
    void sameInstantIsNotNewApproval() {
        wrapped();
        approvedOnTab();

        assertThat(popup("tab")).isEqualTo(Decision.REFUSE);
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("돌려받은 화면을 판단하는 사이에 새로 승인한 구매는 팝업 정리로 다루지 않되, 그 주문서가 정리되기 전에는 결제하지 않는다")
    void approvalWhileJudgingIsNew() {
        doNothing().when(continuations).wrapUp(any());
        doReturn(Optional.empty()).when(screens).declineTarget(any(), any(), any());
        doAnswer(call -> {
            clock.advance(Duration.ofMinutes(1));
            choose(0);
            clock.advance(Duration.ofMinutes(1));
            return PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE);
        }).when(screens).judge(any(), any(), any(), any(), any());
        handStep("tab");
        flows.finished(handoff(), true);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.WRAPPING);
        assertThat(grants.bind(caller, "tab", now, "doc", true)).isPresent();

        assertThat(popup("tab")).isEqualTo(Decision.NONE);
        var nextMessage = mock(AgentExecution.class);
        when(nextMessage.id()).thenReturn(-1L);
        when(nextMessage.treeRootId()).thenReturn(-1L);
        when(nextMessage.userId()).thenReturn(user.id());
        when(nextMessage.conversationId()).thenReturn(conversationId());
        when(nextMessage.questionMessageId()).thenReturn(-1L);
        assertThat(popup(nextMessage, "tab")).as("새로 승인하지 않은 다음 말의 조작").isEqualTo(Decision.REFUSE);
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("승인한 구매의 탭을 하위 작업 밖의 비서가 주문서로 넘겼다가 돌려받아도 앞선 승인으로 결제하지 않는다")
    void sheetHandedByConversationAssistantCounts() {
        approvedOnTab();
        handStep(conversationRun(), "tab");
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.UNREADABLE)).when(screens).judge(any(), any(), any(), any(), any());
        flows.finished(handoff(), true);
        clock.advance(Duration.ofMinutes(1));

        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest
    @EnumSource(value = PaymentJudgement.Screen.class, names = {"UNREADABLE", "ACTIVE"})
    @DisplayName("금액 확인을 기다리는 사이 대화의 비서가 넘긴 주문서를 돌려받았으면, 오른 금액을 수락해도 그 주문서가 정리 중이든 결과 모름이든 내역에 주문이 없다고 확인한 뒤에도 결제하지 않는다")
    void acceptingPriceDoesNotPaySheetHandedByConversationAssistant(PaymentJudgement.Screen seen) {
        approvedOnTab();
        assertThat(click(order("컵", 0, 19400, false), false)).as("오른 금액 확인").isFalse();
        doNothing().when(continuations).wrapUp(any());
        doReturn(Optional.empty()).when(screens).declineTarget(any(), any(), any());
        doReturn(PaymentJudgement.of(seen)).when(screens).judge(any(), any(), any(), any(), any());
        handStep(conversationRun(), "tab");
        flows.finished(handoff(), true);
        clock.advance(Duration.ofMinutes(1));
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextScreenTurn();
        nextRun();

        // 내역에 늦게 나타나는 주문일 수 있어 "없음" 을 확인해도 풀리지 않는다
        refusal = submissions.checkOrders(caller, null);
        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(click(order("컵", 0, 19400, false), false)).as("제출").isFalse();
        assertThat(pressWithoutSubmission()).as("제출 표시 없는 조작").isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("금액 확인을 기다리는 사이 대화의 비서가 넘긴 주문서를 돌려받았으면, 오른 금액을 수락하고 새 탭에서 주문서를 다시 열어도 결제하지 않는다")
    void acceptingPriceThenNewTabDoesNotPayHandedSheet() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 19400, false), false)).as("오른 금액 확인").isFalse();
        clock.advance(Duration.ofMinutes(1));
        conversationSheetReturned();
        acceptAndOpenNewTab();

        assertThat(click(order("컵", 0, 19400, false), false)).as("새 탭의 제출").isFalse();
        assertThat(pressWithoutSubmission()).as("제출 표시 없는 조작").isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("그대로 쓸 수 있는 승인이 있어 새 카드를 만들지 않았으면, 카드를 표시했다고 하지 않고 만들지 않은 까닭을 비서에게 준다")
    void doesNotClaimNewCardWhenAlreadyApproved() {
        approvedOnTab();

        assertThat(candidates.receive(caller, cupListing())).contains("이미 승인한 카드", "새 카드를 만들지 않았다").doesNotContain("를 표시했다");

        assertThat(onlyCard().lastChoice().stage()).as("승인한 카드는 그대로다").isEqualTo(ChoiceStage.CHOSEN);
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("주문서 준비만 맡긴 카드가 있어 새 카드를 만들지 않았으면, 구매를 승인했다고 하지 않고 준비만 맡겼다고 답한다")
    void preparedCardIsNotCalledApproved() {
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        caller = withChoice("PREPARE");
        id = null;
        id = openChoice(caller);
        assertThat(candidates.report(caller, preview(id, 1))).contains("조건을 카드에");
        offers.commitChoice(user, id, 3, CUP, ChoiceIntent.PREPARE);

        assertThat(candidates.receive(caller, cupListing())).contains("주문서 준비만 맡긴", "새 카드를 만들지 않았다").doesNotContain("이미 승인한", "를 표시했다");
    }


    @Test
    @DisplayName("이미 결제를 보낸 카드가 있어 새 카드를 만들지 않았으면, 그 승인으로 이어 가라고 하지 않고 주문 내역부터 확인하라고 답한다")
    void submittedCardAsksForOrdersFirst() {
        approvedOnTab();
        assertThat(pay()).as(refusal).isTrue();

        assertThat(candidates.receive(caller, cupListing())).contains("이미 결제를 보냈", "주문 내역", "새 카드를 만들지 않았다").doesNotContain("이미 승인한", "를 표시했다");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("승인한 뒤 주문서를 돌려받은 구매는 내역에 주문이 없고 사용자가 질문에 답한 뒤에만 새 카드를 열고, 새로 승인한 카드로 한 번만 결제한다")
    void opensNewCardAfterOrderCheckAndAnswer() {
        acceptedAfterSheetReturned();

        assertThat(candidates.receive(caller, cupListing())).as("내역을 확인하기 전").contains("lookupId").doesNotContain("를 표시했다");
        refusal = submissions.checkOrders(caller, null);
        assertThat(checked(true, List.of())).contains("이 주문이 없다", "ask_user").doesNotContain("앞선 승인 그대로");
        assertThat(candidates.receive(caller, cupListing())).as("답을 받기 전").contains("ask_user", "새 카드를 만들지 않았다").doesNotContain("를 표시했다");
        assertThat(click(order("컵", 0, 19400, false), false)).as("앞 승인으로 제출").isFalse();

        answered(clock.instant());
        var before = id;
        assertThat(candidates.receive(caller, cupListing())).as("내역에 없고 답도 받음").contains("를 표시했다");

        id = offers.list(user, conversationId()).getLast().offerId();
        assertThat(id).as("새 카드").isNotEqualTo(before);
        assertThat(jdbc.queryForList("select status from product_offer order by id", String.class)).as("앞 승인은 거뒀다").containsExactly("RETRIED", "OPEN");
        assertThat(clicks).as("새로 승인하기 전").hasValue(0);

        choose(0);
        nextScreenTurn();
        nextRun();
        screenTab = "new-tab";
        assertThat(pay()).as(refusal).isTrue();
        assertThat(pay()).as("두 번째 제출").isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("주문서를 돌려받기 전에 답한 질문은 결제하지 않았다는 답으로 세지 않아 새 카드를 열지 않는다")
    void answerBeforeReturnDoesNotOpenNewCard() {
        approvedOnTab();
        answered(clock.instant());
        clock.advance(Duration.ofMinutes(1));
        acceptedAfterSheetReturnedFromApproved();
        refusal = submissions.checkOrders(caller, null);
        checked(true, List.of());

        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 만들지 않았다").doesNotContain("를 표시했다");
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "앞에서 넘긴 화면={0}, 다시 승인받는 길={1}")
    @CsvSource({"일반 화면, 다시 찾기", "일반 화면, 다시 찾기 두 번", "일반 화면, 로그인을 다시 엶", "주문서, 다시 찾기", "주문서, 다시 찾기 두 번",
        "일반 화면, 확인을 마치기 전에 승인을 거둠"})
    @DisplayName("승인을 다시 받아도 앞에서 넘긴 화면을 기억해, 주문 내역에 이 주문이 없는 것을 확인한 뒤에만 한 번 결제한다")
    void newApprovalChecksOrdersForEarlierScreens(String screen, String way) throws Exception {
        approvedOnTab();
        handedAndReturned(screen);
        if (way.startsWith("확인을 마치기 전")) {
            assertThat(submissions.checkOrders(caller, null)).contains("lookupId=");
        }
        approvedAnew(way);

        assertThat(pay()).as("내역을 확인하기 전").isFalse();
        assertThat(clicks).hasValue(0);
        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "앞에서 넘긴 화면={0}")
    @ValueSource(strings = {"일반 화면", "주문서"})
    @DisplayName("앞에서 넘긴 화면에서 이미 주문된 구매는 승인을 다시 받아도 내역에서 그 주문을 찾아 다시 결제하지 않는다")
    void newApprovalFindsOrderFromEarlierScreen(String screen) throws Exception {
        approvedOnTab();
        handedAndReturned(screen);
        var ordered = seen("컵", 18900L);
        approvedAnew("다시 찾기");
        assertThat(pay()).isFalse();
        judgeRuns.answer(FOUND_FIRST);

        assertThat(checked(true, List.of(ordered))).doesNotContain("이 주문이 없다");

        assertThat(pay()).isFalse();
        assertThat(clicks).as("한 번도 누르지 않는다").hasValue(0);
    }


    @ParameterizedTest(name = "다시 승인받는 길={0}")
    @ValueSource(strings = {"다시 찾기", "다시 찾기 두 번", "로그인을 다시 엶"})
    @DisplayName("화면을 넘긴 적이 없는 구매는 승인을 다시 받으면 전과 같이 바로 한 번 결제한다")
    void newApprovalWithoutScreensPaysAtOnce(String way) throws Exception {
        approvedOnTab();
        approvedAnew(way);

        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("앞 카드에서 이미 내역을 확인한 화면은 승인을 다시 받은 뒤 또 확인하게 하지 않는다")
    void newApprovalSkipsScreensAlreadyChecked() throws Exception {
        approvedOnTab();
        handedAndReturned("일반 화면");
        assertThat(pay()).isFalse();
        assertThat(checked(true, List.of())).contains("이 주문이 없다");
        clock.advance(Duration.ofMinutes(1));
        approvedAnew("다시 찾기 두 번");

        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "앞 카드가 끝난 까닭={0}")
    @ValueSource(strings = {"다시 고름", "금액이 적힌 새 카드로 바뀌어 접힘"})
    @DisplayName("앞 카드가 취소되거나 접힌 구매도 넘긴 화면이 없으면 새 카드를 승인한 뒤 바로 한 번 결제한다")
    void newApprovalPaysAfterEarlierCardEnded(String ended) {
        choose(0);
        UUID first = id;
        var report = preview(first, onlyCard().lastChoice().revision());
        id = offers.list(user, conversationId()).getLast().offerId();
        assertThat(id).as("새 카드").isNotEqualTo(first);
        assertThat(candidates.report(caller, report.put("offerId", id.toString()))).contains("조건을 카드에");
        if (!"다시 고름".equals(ended)) {
            jdbc.update("update product_offer set status = 'FOLDED' where user_id = ? and status = 'CANCELLED'", user.id());
        }
        var last = offers.list(user, conversationId()).getLast().lastChoice();
        offers.commitChoice(user, id, last.revision(), new LastChoice.Selection("cup", List.of(), 1, 0, last.conditions().cards().getFirst().id()), ChoiceIntent.BUY);
        assertThat(grants.bind(caller, "tab", now, "doc", true)).isPresent();
        clock.advance(Duration.ofMinutes(1));

        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("앞 카드에서 확인한 금액과 다른 금액으로 새로 승인했으면, 그 금액으로 내역을 다시 확인한 뒤에만 결제한다")
    void newApprovalAtOtherPriceChecksOrdersAgain() throws Exception {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        noneJudged();
        var ordered = seen("컵", 19400L);
        assertThat(checked(true, List.of(ordered))).as("앞 카드의 금액과 대조").contains("이 주문이 없다");
        clock.advance(Duration.ofMinutes(1));
        approvedAnew("다시 찾기");

        assertThat(click(order("컵", 0, 19400, false), false)).as("오른 금액 확인").isFalse();
        acceptAndOpenNewTab();
        assertThat(click(order("컵", 0, 19400, false), false)).as("오른 금액으로 내역을 확인하기 전").isFalse();
        judgeRuns.answer(FOUND_FIRST);
        assertThat(checked(true, List.of(ordered))).doesNotContain("이 주문이 없다");

        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        assertThat(clicks).as("한 번도 누르지 않는다").hasValue(0);
    }


    void handedAndReturned(String screen) {
        if ("주문서".equals(screen)) {
            conversationSheetReturned();
        } else {
            plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        }
    }


    /** 승인의 기한이 지난 뒤 새 실행이 새 카드를 띄우고 사람이 다시 승인한다. */
    void approvedAnew(String way) throws Exception {
        for (int turn = 0; turn < ("다시 찾기 두 번".equals(way) ? 2 : 1); turn++) {
            clock.advance(Duration.ofMinutes(61));
            boolean withdrawn = way.startsWith("확인을 마치기 전");
            if (withdrawn) {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> lastChoices.approved(caller).ifPresent(lastChoices::withdraw));
            }
            // 화면을 돌려받거나 승인을 거두면 멈춘 하위 작업을 뒤에서 다시 시작한다. 아래에서 만드는 실행과 겹치지 않게 그 요청이 끝난 뒤에 멈춘다
            background.awaitIdle(Duration.ofSeconds(20));
            jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
            if (withdrawn) {
                assertThat(productOffers.findByPublicIdAndUserId(id, user.id()).orElseThrow().status()).as("거둔 카드").isEqualTo(OfferStatus.RETRIED);
            } else if ("로그인을 다시 엶".equals(way)) {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> offerWaits.releaseExpiredChoice(user.id(), subtaskId, clock.instant()));
            } else {
                // 다시 찾기 단추는 뒤에서 그 일을 다시 시작한다. 아래에서 만드는 실행과 겹치지 않게 카드만 끝낸다
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> productOffers.findByPublicIdAndUserIdForUpdate(id, user.id()).orElseThrow()
                    .retry("{\"retried_at\":\"" + clock.instant() + "\"}"));
            }
            jdbc.update("update agent_execution set status = 'SUCCEEDED', finished_at = ? where id = ?", Timestamp.from(clock.instant()), caller.id());
            var next = executionRows.saveAndFlush(AgentExecution.builder().userId(user.id()).agentId(caller.agentId()).conversationId(conversationId()).profileName(caller.profileName())
                .hermesSessionId(session).costMode(caller.costMode()).status(ExecutionStatus.RUNNING).startedAt(clock.instant()).build());
            jdbc.update("update agent_execution set last_choice = true, purchase_registered = true, question_message_id = ?, subtask_id = ? where id = ?", caller.questionMessageId(), subtaskId, next.id());
            jdbc.update("update delegated_subtask set status = 'RUNNING', current_execution_id = ? where id = ?", next.id(), subtaskId);
            caller = owners.resolve(profile, session, session);
            if (!"다시 찾기만".equals(way)) {
                approvesAgain();
            }
        }
    }


    @ParameterizedTest(name = "내역을 읽음={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("서버가 내역을 읽지 못했거나 이번 주문인지 가리지 못해 승인을 거뒀으면, 새 카드를 띄운 답에서도 결제됐는지 모른다고 비서에게 알린다")
    void tellsUnknownPaymentAfterUndecidedCheck(boolean readable) {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        if (readable) {
            judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        }
        assertThat(checked(readable, readable ? List.of(seen("컵", 18900L)) : List.of())).contains("앞선 승인을 거뒀다");

        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드", "이미 결제했을 수 있고 결과를 아직 모른다");
    }


    @Test
    @DisplayName("합계를 모르고 보낸 결제의 내역에 주문이 없었으면, 금액이 없어도 확인한 때와 주문이 없다는 결과를 남겨 새 카드에서 결제 결과를 모른다고 하지 않는다")
    void remembersAbsenceWithoutPrice() {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        assertThat(checked(true, List.of())).contains("이 주문이 없다");
        clock.advance(Duration.ofMinutes(1));
        assertThat(click(itemsOnly(18900), true)).as(refusal).isTrue();
        clock.advance(Duration.ofMinutes(30));
        UUID lookup = expired();
        Instant startedAt = flow().lookup().startedAt();
        empty(lookup);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);

        assertThat(lastChoices.pickedChoices(subtaskId)).singleElement().satisfies(earlier -> {
            assertThat(earlier.checkedAt()).isEqualTo(startedAt);
            assertThat(earlier.checkedPrice()).isNull();
            assertThat(earlier.absent()).isTrue();
        });
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드").doesNotContain("이미 결제했을 수 있고 결과를 아직 모른다");
    }


    @ParameterizedTest(name = "앞에서 넘긴 화면={0}")
    @ValueSource(strings = {"일반 화면", "주문서", "비서가 내역을 읽었지만 보이지 않음", "없음", "이미 확인함"})
    @DisplayName("다시 찾기 뒤의 지시와 새 카드, 조건 보고의 답은, 확인하지 않은 앞 화면이 남아 있을 때만 결제됐는지 모른다고 비서에게 알린다")
    void tellsUnknownPaymentWhileSearchingAgain(String screen) throws Exception {
        String unknown = "이미 결제했을 수 있고 결과를 아직 모른다";
        approvedOnTab();
        if (!"없음".equals(screen)) {
            handedAndReturned("주문서".equals(screen) ? screen : "일반 화면");
        }
        if ("이미 확인함".equals(screen)) {
            assertThat(pay()).isFalse();
            assertThat(checked(true, List.of())).contains("이 주문이 없다");
            clock.advance(Duration.ofMinutes(1));
        }
        if (screen.startsWith("비서가 내역을")) {
            // 서버가 시킨 확인이 아니라 결과를 정하지 않는다
            flows.report(user.id(), conversationId(), caller.id(), null, PaymentReports.read(true, List.of(), true, true));
        }
        approvedAnew("다시 찾기만");

        String asked = String.join("\n", offerWaits.of(subtaskId, null).inputs());
        String shown = candidates.receive(caller, cupListing());
        id = offers.list(user, conversationId()).getLast().offerId();
        String reported = candidates.report(caller, preview(id, onlyCard().lastChoice().revision()));

        assertThat(asked).contains("사용자가 다시 찾기를 눌렀다");
        assertThat(shown).contains("사람이 고를 카드");
        assertThat(reported).contains("조건을 카드에 표시했다");
        for (String told : List.of(asked, shown, reported)) {
            if (List.of("없음", "이미 확인함").contains(screen)) {
                assertThat(told).doesNotContain(unknown);
            } else {
                assertThat(told).containsOnlyOnce(unknown).contains("결제됐다거나 안 됐다고 말하지 않는다", "아직 보이지 않는다고만 말한다");
            }
        }
    }


    @ParameterizedTest(name = "앞에서 넘긴 화면={0}")
    @ValueSource(strings = {"일반 화면", "주문서"})
    @DisplayName("결제 화면을 돌려받은 뒤 카드의 기한이 지나면, 상태 안내가 결제 결과를 모른다는 사실과 주문 내역 확인을 알리고 새로 부탁하라고 하지 않는다")
    void expiredAfterReturnedScreenPointsToOrderHistory(String screen) throws Exception {
        approvedOnTab();
        handedAndReturned(screen);

        assertThat(noteAfterExpiry()).startsWith("카드의 기한이 지나 멈췄다.").contains("결제", "사용자의 다음 행동: 주문 내역에서 이번 결제가 있는지 확인하기", "새 일로 맡기지도 않는다")
            .doesNotContain("새로 부탁해도 된다", "새 일로 바로 맡긴다");
    }


    @Test
    @DisplayName("돌려받은 화면의 주문이 내역에 없다고 확인한 뒤 카드의 기한이 지나면, 상태 안내가 다시 찾기와 새로 부탁하기를 알린다")
    void expiredAfterOrderRuledOutAllowsAskingAgain() throws Exception {
        approvedOnTab();
        handedAndReturned("일반 화면");
        assertThat(pay()).isFalse();
        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(noteAfterExpiry()).startsWith("카드의 기한이 지나 멈췄다.").contains("「다시 찾기」를 누르면 이어 가고", "새로 부탁해도 된다").doesNotContain("주문 내역");
    }


    /** 카드의 기한이 지난 뒤 맡은 실행이 답을 내고 끝났을 때, 비서가 상태 조회에서 받는 안내다. */
    private String noteAfterExpiry() throws Exception {
        clock.advance(Duration.ofMinutes(61));
        jdbc.update("update agent_execution set status = 'SUCCEEDED', finished_at = ? where id = ?", Timestamp.from(clock.instant()), caller.id());
        scheduler.onDelegationFinished(new DelegationFinished(conversationId(), caller.id()));
        background.awaitIdle(Duration.ofSeconds(20));
        var row = jdbc.queryForMap("select work_id, status from delegated_subtask where id = ?", subtaskId);
        assertThat(row.get("status")).isEqualTo("PAUSED");
        var line = workStates.subtasks(views.work(user.id(), conversationId(), ((Number)row.get("work_id")).longValue(), 0).orElseThrow()).getFirst();
        assertThat(line.status()).isEqualTo(WorkSubtaskStatus.TIMED_OUT);
        return line.note();
    }


    @ParameterizedTest(name = "내역을 보고하기 전에 돌려받음={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("내역 확인을 시작한 뒤 주문서를 다시 넘겨 돌려받았으면, 앞선 내역에 주문이 없고 사용자가 답했어도 새 카드를 열지 않고 내역을 새로 읽게 한다")
    void oldOrderCheckDoesNotOpenNewCard(boolean beforeReport) {
        acceptedAfterSheetReturned();
        refusal = submissions.checkOrders(caller, null);
        var old = checkId();
        if (!beforeReport) {
            checked(true, List.of());
        }
        clock.advance(Duration.ofMinutes(1));
        conversationSheetReturned();
        if (beforeReport) {
            checked(true, List.of());
        }
        clock.advance(Duration.ofMinutes(1));
        answered(clock.instant());

        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 만들지 않았다", "먼저 주문 내역을 확인한다", "lookupId=").doesNotContain("를 표시했다", old);

        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "내역을 읽음={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("승인한 뒤 주문서를 돌려받은 구매는 내역이 애매하거나 읽지 못했으면 사용자가 답했어도 새 카드를 열지 않는다")
    void unclearOrdersDoNotOpenNewCard(boolean readable) {
        acceptedAfterSheetReturned();
        answered(clock.instant());
        noneJudged();
        refusal = submissions.checkOrders(caller, null);
        assertThat(checked(readable, readable ? List.of(seen("컵", 19400L)) : List.of())).contains("새 카드를 열지 않는다").doesNotContain("purchase_candidates");

        assertThat(candidates.receive(caller, cupListing())).doesNotContain("를 표시했다");
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "주문 줄={0}, 주문 내역을 읽음={1}")
    @CsvSource({"true, true", "false, true", "false, false"})
    @DisplayName("내역으로 이번 주문인지 가리지 못한 구매는 그 뒤에 무엇을 보고해도 새 카드를 열지 않는다")
    void undecidedOrdersStayUndecided(boolean orderLine, boolean ordersReadable) {
        acceptedAfterSheetReturned();
        answered(clock.instant());
        noneJudged();
        refusal = submissions.checkOrders(caller, null);
        var lookup = checkId();
        var line = seen("컵", 19400L);
        assertThat(report(lookup, ordersReadable, List.of(orderLine ? line : paymentOnly(19400L)))).contains("새 카드를 열지 않는다");

        report(lookup, true, List.of());

        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 열지 않는다").doesNotContain("를 표시했다", "lookupId=");
        assertThat(submissions.checkOrders(caller, null)).contains("새 카드를 열지 않는다").doesNotContain("lookupId=");
        clock.advance(Duration.ofMinutes(1));
        conversationSheetReturned();
        clock.advance(Duration.ofMinutes(1));
        answered(clock.instant());
        assertThat(candidates.receive(caller, cupListing())).as("다시 돌려받은 뒤").contains("새 카드를 열지 않는다").doesNotContain("를 표시했다", "lookupId=");
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("내역을 읽지 못했던 구매는 내역을 다시 읽어 주문이 없는 것을 확인하면 새 카드를 연다")
    void readableAgainOpensNewCard() {
        acceptedAfterSheetReturned();
        answered(clock.instant());
        refusal = submissions.checkOrders(caller, null);
        assertThat(checked(false, List.of())).contains("새 카드를 열지 않는다", "다시 열어 읽고");
        assertThat(candidates.receive(caller, cupListing())).as("읽지 못함").contains("lookupId=").doesNotContain("를 표시했다");

        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(candidates.receive(caller, cupListing())).contains("를 표시했다");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("고를 수 있는 값이 없는 후보는 앞 승인을 거두기 전에 거절해, 후보를 고쳐 보내면 새 카드가 열린다")
    void rejectedCandidatesKeepApproval() {
        acceptedAfterSheetReturned();
        refusal = submissions.checkOrders(caller, null);
        checked(true, List.of());
        answered(clock.instant());
        var unselectable = JSON.readTree("""
            {"candidates":[{"id":"cup","title":"컵","store":"가게","url":"https://example.com/cup","priceKrw":18900,"available":true,
            "options":[{"id":"red","group":"색","label":"빨강","extraKrw":null,"soldOut":false}]}]}
            """);

        assertThat(candidates.receive(caller, unselectable)).contains("고를 수 있는 값이 없다");
        assertThat(jdbc.queryForList("select status from product_offer order by id", String.class)).as("앞 승인은 그대로다").containsExactly("CHOSEN");

        assertThat(candidates.receive(caller, cupListing())).contains("를 표시했다");
        assertThat(clicks).hasValue(0);
    }


    /** 주문 내역에는 줄이 없고 결제 내역에만 있는 줄이다. */
    private PaymentHandoffs.Line paymentOnly(long amount) {
        return new PaymentHandoffs.Line("컵", amount, 1, clock.instant(), null, "PAYMENTS", "CONFIRMED", "one", List.of(), "CHARGE");
    }


    @ParameterizedTest(name = "빈 내역의 근거를 적음={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("승인한 뒤 주문서를 돌려받은 구매는 줄이 없는 내역의 근거가 모자라면 새 카드를 열지 않고 다시 읽게 하고, 다시 읽어 주문이 없는 것을 확인하면 새 카드를 연다")
    void emptyOrdersWithoutEnoughGroundAreReadAgain(boolean grounded) {
        acceptedAfterSheetReturned();
        answered(clock.instant());
        refusal = submissions.checkOrders(caller, null);
        var lookup = checkId();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"본 기간이 이번 결제를 덮는지 모른다\"}");
        String reply = grounded ? report(lookup, true, List.of())
            : paymentHandoffs.report(user.id(), caller.id(), UUID.fromString(lookup), new PaymentHandoffs.Report(false, List.of(), true, false, List.of()));

        assertThat(reply).contains("새 카드를 열지 않는다", "다시 열어 읽고").doesNotContain("purchase_candidates");
        assertThat(candidates.receive(caller, cupListing())).as("근거가 모자람").contains("lookupId=" + lookup).doesNotContain("를 표시했다");

        noneJudged();
        assertThat(report(lookup, true, List.of())).contains("이 주문이 없다");

        assertThat(candidates.receive(caller, cupListing())).contains("를 표시했다");
        assertThat(clicks).hasValue(0);
    }


    /** 금액 확인을 기다리는 사이 대화의 비서가 넘긴 주문서를 돌려받고, 사람이 오른 금액을 수락했다. */
    void acceptedAfterSheetReturned() {
        approvedOnTab();
        acceptedAfterSheetReturnedFromApproved();
    }


    private void acceptedAfterSheetReturnedFromApproved() {
        assertThat(click(order("컵", 0, 19400, false), false)).as("오른 금액 확인").isFalse();
        clock.advance(Duration.ofMinutes(1));
        conversationSheetReturned();
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextScreenTurn();
        nextRun();
        clock.advance(Duration.ofMinutes(1));
    }


    /** 이 하위 작업의 질문에 사용자가 답했다. */
    void answered(Instant at) {
        jdbc.update("update agent_execution set ask_text = '{}', asked_at = ?, ask_answered_at = ? where id = ?", Timestamp.from(at), Timestamp.from(at), caller.id());
    }


    @Test
    @DisplayName("승인한 카드의 기한이 지났어도 새 카드를 만들지 않았으면 카드를 표시했다고 하지 않고, 오른 금액의 확인을 기다리는 카드는 표시했다고 답한다")
    void tellsWhetherApprovedCardStillNeedsPerson() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 19400, false), false)).as("오른 금액 확인").isFalse();
        assertThat(candidates.receive(caller, cupListing())).contains("를 표시했다");
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);

        clock.advance(Duration.ofHours(2));

        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 만들지 않았다").doesNotContain("를 표시했다");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("금액 확인을 기다리는 사이 대화의 비서가 일반 카드로 넘긴 화면을 돌려받았으면, 오른 금액을 수락하고 새 탭에서 이어도 내역을 확인한 뒤에만 결제한다")
    void acceptingPriceThenNewTabChecksOrdersFirst() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 19400, false), false)).as("오른 금액 확인").isFalse();
        clock.advance(Duration.ofMinutes(1));
        plainReturned(conversationRun(), HandoffNeed.UNEXPECTED_PAGE);
        acceptAndOpenNewTab();

        assertThat(click(order("컵", 0, 19400, false), false)).as("내역을 확인하기 전").isFalse();
        assertThat(clicks).hasValue(0);
        assertThat(checked(true, List.of())).contains("이 주문이 없다");
        assertThat(click(order("컵", 0, 19400, false), false)).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("승인한 금액으로 내역에 주문이 없다고 확인했어도, 오른 금액을 수락하면 그 금액으로 다시 확인해 사람이 오른 금액으로 직접 낸 주문을 두 번 결제하지 않는다")
    void acceptingPriceDiscardsOlderOrderCheck() {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        judgeRuns.answer("{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        var paidByHand = seen("컵", 19400L);
        assertThat(checked(true, List.of(paidByHand))).as("오르기 전 금액과 대조").contains("이 주문이 없다");

        assertThat(click(order("컵", 0, 19400, false), false)).as("오른 금액 확인").isFalse();
        acceptAndOpenNewTab();
        assertThat(click(order("컵", 0, 19400, false), false)).as("다시 확인하기 전").isFalse();
        assertThat(checked(true, List.of(paidByHand))).as("오른 금액과 대조").contains("앞선 승인을 거뒀다");
        assertThat(click(order("컵", 0, 19400, false), false)).as("승인을 거둔 뒤").isFalse();
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "내역의 시각이 {0}시간 앞섬, 낸 금액 {1}")
    @CsvSource({"0,17900", "9,17900", "0,18900", "9,18900"})
    @DisplayName("내역에 승인한 금액이나 제출하려는 금액의 같은 주문이 있으면 결제하지 않는다")
    void loweredPriceDoesNotPayHandPaidOrder(int hours, long paid) {
        approvedOnTab();
        plainReturned(HandoffNeed.DEVICE_CHECK);
        assertThat(click(order("컵", 0, 17900, false), false)).as("내역을 확인하기 전").isFalse();
        noneJudged();

        assertThat(checked(true, List.of(seenEarlier(paid, hours)))).contains("앞선 승인을 거뒀다");
        assertThat(click(order("컵", 0, 17900, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("승인한 금액으로 주문이 없다고 확인한 뒤 내린 금액으로 제출하면, 사람에게 묻지 않고 내린 금액으로 내역을 한 번 더 확인한 뒤 한 번 결제한다")
    void loweredPriceIsCheckedAgainThenPaidOnce() {
        approvedOnTab();
        plainReturned(HandoffNeed.DEVICE_CHECK);
        assertThat(pay()).isFalse();
        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(click(order("컵", 0, 17900, false), false)).as("내린 금액으로 확인하기 전").isFalse();
        assertThat(refusal).contains("lookupId");
        assertThat(onlyCard().lastChoice().stage()).as("사람에게 묻지 않는다").isNotEqualTo(ChoiceStage.PRICE);
        assertThat(checked(true, List.of())).contains("이 주문이 없다");
        assertThat(click(order("컵", 0, 17900, false), false)).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("제출하려는 금액이 내역을 확인한 금액과 다르면 그 금액으로 다시 확인하고, 같은 주문이 보이면 결제하지 않는다")
    void loweredPriceDiscardsOlderOrderCheck() {
        approvedOnTab();
        plainReturned(HandoffNeed.DEVICE_CHECK);
        assertThat(pay()).isFalse();
        noneJudged();
        assertThat(checked(true, List.of(seenEarlier(17900, 0)))).contains("이 주문이 없다");

        assertThat(click(order("컵", 0, 17900, false), false)).as("내린 금액으로 확인하기 전").isFalse();
        assertThat(checked(true, List.of(seenEarlier(17900, 0)))).contains("앞선 승인을 거뒀다");
        assertThat(click(order("컵", 0, 17900, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    /** 판정 모델이 이번 주문이 없다고 한다. */
    void noneJudged() {
        judgeRuns.answer("{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
    }


    /** 다른 나라 시각으로 적혀 그만큼 앞서 보이는 주문 줄이다. */
    private PaymentHandoffs.Line seenEarlier(long amount, int hours) {
        return new PaymentHandoffs.Line("컵", amount, 1, clock.instant().minus(Duration.ofHours(hours)), null, "ORDERS", "CONFIRMED", "one", List.of(), "ORDER_TOTAL");
    }


    /** 오른 금액을 수락하고, 답을 받은 새 실행이 앞 화면 대신 새 탭에서 주문서를 연다. */
    private void acceptAndOpenNewTab() {
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextScreenTurn();
        nextRun();
        screenTab = "new-tab";
    }


    @Test
    @DisplayName("후보 카드가 떠 있는 동안 대화의 비서가 넘긴 주문서를 돌려받았으면, 그 결제를 알리지 않은 그 카드에서 마지막 선택을 눌러도 결제하지 않는다")
    void choiceOnCardOlderThanReturnedSheetDoesNotPay() {
        clock.advance(Duration.ofMinutes(1));
        conversationSheetReturned();
        approvedOnTab();

        assertThat(pay()).as("제출").isFalse();
        assertThat(pressWithoutSubmission()).as("제출 표시 없는 조작").isFalse();
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest
    @CsvSource({"TODO_DONE,0", "TODO_CLOSED,0", "STOPPED,1"})
    @DisplayName("대화의 비서가 넘긴 주문서의 할 일을 닫았으면 마친 결제일 수 있어 오른 금액을 수락해도 결제하지 않고, 그만뒀으면 내역에 주문이 없음을 확인한 뒤 한 번 결제한다")
    void acceptingPriceAfterClosingConversationSheet(PaymentPhase closed, int paid) {
        approvedOnTab();
        assertThat(click(order("컵", 0, 19400, false), false)).as("오른 금액 확인").isFalse();
        clock.advance(Duration.ofMinutes(1));
        conversationSheetReturned();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var first = actions.findPaymentRoots(user.id(), conversationId()).getFirst();
            var flow = codec.open(first).orElseThrow();
            codec.seal(first, switch (closed) {
                case STOPPED -> flow.stopped(clock.instant());
                case TODO_CLOSED -> flow.todoClosed(clock.instant());
                default -> flow.todoDone(clock.instant());
            }, null);
        });
        clock.advance(Duration.ofMinutes(1));
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextScreenTurn();
        nextRun();
        refusal = submissions.checkOrders(caller, null);
        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(click(order("컵", 0, 19400, false), false)).as(refusal).isEqualTo(paid == 1);
        assertThat(clicks).hasValue(paid);
    }


    /** 대화의 비서가 구매의 탭을 주문서로 넘겼고, 사람이 마쳤다고 했지만 결제됐는지 읽지 못했다. */
    void conversationSheetReturned() {
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.UNREADABLE)).when(screens).judge(any(), any(), any(), any(), any());
        handStep(conversationRun(), "tab");
        flows.finished(handoff(), true);
        clock.advance(Duration.ofMinutes(1));
    }


    @Test
    @DisplayName("승인한 구매의 탭을 하위 작업 밖의 비서가 일반 카드로 넘겼다가 돌려받아도 내역을 확인한 뒤에만 결제한다")
    void plainScreenHandedByConversationAssistantCounts() {
        approvedOnTab();
        plainReturned(conversationRun(), HandoffNeed.UNEXPECTED_PAGE);

        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(pay()).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("금액 확인을 기다리는 사이 주문서를 넘겼으면 남은 승인을 거뒀으므로 오른 금액을 수락하지 못하고 결제하지 않는다")
    void acceptingPriceDoesNotPayUnsettledSheet() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 19400, false), false)).as("오른 금액 확인").isFalse();
        long revision = onlyCard().lastChoice().revision();
        wrapped();
        clock.advance(Duration.ofMinutes(1));
        assertThatThrownBy(() -> offers.confirmPrice(user, id, revision, true)).isInstanceOf(ApiException.class);

        assertThat(click(order("컵", 0, 19400, false), false)).as("제출").isFalse();
        assertThat(pressWithoutSubmission()).as("제출 표시 없는 조작").isFalse();
        assertThat(clicks).hasValue(0);
    }


    /** 화면 조작이 사람 몫 단추 앞에서 멈췄을 때와 같은 길로 결제 단추 앞의 주문서를 넘긴다. */
    private void handStep(String tab) {
        handStep(caller, tab);
    }


    private void handStep(AgentExecution origin, String tab) {
        handStep(origin, tab, null);
    }


    private void handStep(AgentExecution origin, String tab, PaymentHandoffs.Order order) {
        assertThat(screenApprovals.handOffBrowser(user, origin.id(), tab)).isTrue();
        paymentHandoffs.humanStep(user.id(), origin.id(), tab, order);
    }


    /** 같은 대화에서 하위 작업 밖으로 도는 비서의 실행이다. */
    private AgentExecution conversationRun() {
        return executionRows.save(AgentExecution.builder().userId(user.id()).agentId(caller.agentId()).conversationId(conversationId())
            .profileName(caller.profileName()).hermesSessionId("fos-" + UUID.randomUUID()).costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING).startedAt(clock.instant()).build());
    }


    /** 주문서를 넘기고 사람이 마쳤다고 한다. */
    private void handSheet(PaymentJudgement.Screen seen) {
        doReturn(PaymentJudgement.of(seen)).when(screens).judge(any(), any(), any(), any(), any());
        handStep("tab");
        flows.finished(handoff(), true);
    }


    /** 화면을 넘기고 사람이 마쳤다고 해 정리 중인 묶음을 같은 하위 작업에 만든다. */
    private void wrapped() {
        wrapped(caller);
    }


    private void wrapped(AgentExecution origin) {
        doNothing().when(continuations).wrapUp(any());
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE)).when(screens).judge(any(), any(), any(), any(), any());
        doReturn(Optional.empty()).when(screens).declineTarget(any(), any(), any());
        handStep(origin, "tab");
        flows.finished(handoff(), true);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.WRAPPING);
    }


    private Decision popup(String tab) {
        return popup(caller, tab);
    }


    private Decision popup(AgentExecution actor, String tab) {
        var read = new PageRead(PageReadStatus.OK, "shop.example", "주문", "시간을 연장할까요", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "확인")), false, "doc");
        return popups.decide(actor, tab, read, List.of(PageStep.click("e1")));
    }


    @Test
    @DisplayName("구매를 맡겨도 마지막 선택 전에는 미리 읽은 탭에서 일반 조작으로 결제할 수 없다")
    void previewOnly() {
        preview(id, 1);
        assertThat(grants.bind(caller, "tab", now, "doc", true)).isEmpty();
        assertThat(click(null, false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("주문서 준비만 맡기면 일반 조작과 결제 제출 모두 결제 단추를 누르지 않는다")
    void prepareOnly() {
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        caller = withChoice("PREPARE");
        id = null;
        id = openChoice(caller);
        assertThat(candidates.report(caller, preview(id, 1))).contains("조건을 카드에");
        offers.commitChoice(user, id, 3, CUP, ChoiceIntent.PREPARE);
        assertThat(grants.bind(caller, "tab", now, "doc", true)).isEmpty();
        assertThat(click(null, false)).isFalse();
        assertThat(click(order("컵", 0, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("합계를 읽지 못한 카드에서 주문서 준비를 맡겨도 결제를 제출하지 않고, 바로 결제될 수 있는 단추를 누르지 말고 할 일을 알리라고 비서에게 전한다")
    void preparesPartlyReadWithoutSubmitting() {
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        caller = withChoice("PREPARE");
        id = null;
        id = openChoice(caller);
        var partly = preview(id, 1).put("ready", false).put("failureReason", "주문서를 열지 못했어요");
        partly.remove(List.of("shippingKrw", "discountKrw", "orderTotalKrw"));
        var uncounted = partly.deepCopy();
        uncounted.remove("quantity");
        assertThat(candidates.report(caller, uncounted)).as("몇 개의 금액인지 모르면 되묻는다").contains("quantity 에 넣어 다시 보고");
        assertThat(candidates.report(caller, partly)).contains("읽은 금액과 확인하지 못한 값을 카드에");
        assertThat(onlyCard().lastChoice().canCommit()).isTrue();
        assertThatThrownBy(() -> offers.commitChoice(user, id, 3, CUP, ChoiceIntent.BUY)).isInstanceOf(ApiException.class);

        offers.commitChoice(user, id, 3, CUP, ChoiceIntent.PREPARE);

        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString()
            .contains("같은 주문서만 준비한다", "결제를 제출하지 않는다", "바로 결제될 수 있거나 알 수 없는 단추는 누르지 않는다", "주문서를 열지 못했어요")
            .doesNotContain("구매 단추를 이제 누른다");
        assertThat(grants.bind(caller, "tab", now, "doc", true)).isEmpty();
        assertThat(click(null, false)).isFalse();
        assertThat(click(order("컵", 0, 17000, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("작업을 중단한 뒤에는 이전 선택으로 제출할 수 없다")
    void stopped() {
        choose(0);
        jdbc.update("update delegated_subtask set work_finished_at = ? where id = ?", Timestamp.from(now), subtaskId);
        assertThat(click(order("컵", 0, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("마지막 선택 대기 중 브라우저가 꺼져도 승인 뒤 새 회차의 주문서를 배정하고 같은 조건으로 제출한다")
    void bindsRestartedBrowserAfterApproval() {
        assertThat(candidates.report(caller, preview(id, 1))).contains("조건을 카드에");
        assertThat(grants.bind(caller, "old-tab", now, "old-order", true)).isEmpty();
        clock.advance(Duration.ofMinutes(11));
        var card = onlyCard().lastChoice().conditions().cards().getFirst();
        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 0, card.id()), ChoiceIntent.BUY);

        now = clock.instant();
        assertThat(click(order("컵", 0, 18900, false), false)).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("승인 후 이미 배정한 브라우저가 꺼지면 새 회차의 주문서로 이전 권한을 옮기지 않는다")
    void refusesSubmissionOnBrowserRestartAfterBinding() {
        choose(0);
        assertThat(grants.bind(caller, "tab", now, "doc", true)).isPresent();
        clock.advance(Duration.ofMinutes(11));
        now = clock.instant();

        assertThat(grants.bind(caller, "tab", now, "doc", true)).isEmpty();
        assertThat(click(order("컵", 0, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("배정 탭에서 직접 열린 자식만 이어받고 이전 탭과 다른 브라우저 회차를 거절한다")
    void followsOneChild() {
        choose(0);
        var first = grants.bind(caller, "parent", now, "doc", true).orElseThrow();
        grants.moving(caller, first);
        assertThat(grants.bind(caller, "child", now, "order", true)).isEmpty();
        grants.moved(caller, first, "child");
        assertThat(grants.bind(caller, "parent", now, "doc", true)).isEmpty();
        assertThat(grants.bind(caller, "child", now.plusSeconds(1), "order", true)).isEmpty();
        assertThat(grants.bind(caller, "child", now, "order", true)).isPresent();
    }


    @Test
    @DisplayName("같은 탭과 문서를 다른 자리에서 보더라도 원래 자리의 결제 승인으로 묶거나 제출하지 못한다")
    void refusesBoundPurchaseAfterItsSeatChanges() {
        choose(0);
        var bound = grants.bind(caller, "tab", now, "doc", true).orElseThrow();
        LastChoiceOffers target = AopTestUtils.getTargetObject(lastChoices);
        Object assigned = ReflectionTestUtils.getField(target, "browserSeats");
        BrowserSeatMap secondSeat = key -> new BrowserSeat(key.userId(), 2);
        ReflectionTestUtils.setField(target, "browserSeats", secondSeat);
        try {
            assertThat(grants.bind(caller, "tab", now, "doc", true)).isEmpty();
            assertThatThrownBy(() -> grants.moving(caller, bound)).isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> new TransactionTemplate(transactionManager).execute(status -> lastChoices.submitting(caller, bound, order("컵", 0, 18900, false), false, (choice, createdAt) -> {
            }))).isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> new TransactionTemplate(transactionManager).execute(status -> lastChoices.submitting(caller, bound, itemsOnly(18900), true, (choice, createdAt) -> {
            }))).as("주문서만 여는 단추여도 같다").isInstanceOf(ApiException.class);
        } finally {
            ReflectionTestUtils.setField(target, "browserSeats", assigned);
        }
    }


    @Test
    @DisplayName("주문 내역에 확인한 주문 한 건이 있을 때만 완료하고 같은 조회 보고를 두 번 받지 않는다")
    void completesWithOneOrder() {
        choose(2000);
        click(order("컵", 2000, 18900, false), false);
        assertThat(reached("example.com")).as("결제를 낸 것만으로는 실제 결제가 아니다").isEqualTo("PAY_CARD");
        var lookup = flow().lookup().lookupId();
        var line = new PaymentOrderReport.Line("컵", 16900L, 1, clock.instant(), null, PaymentOrderReport.Source.ORDERS, "CONFIRMED",
            "one", List.of(), "CHARGE");
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");
        flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(true, List.of(line), true, true));
        empty(lookup);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(reached("example.com")).isEqualTo("PAID");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("결제완료 내역은 대조했지만 주문 상세를 못 읽으면 결제 완료 사실만 남기고 다시 결제하지 않는다")
    void confirmsPaymentWithoutOrderDetail() {
        choose(2000);
        assertThat(click(order("컵", 2000, 18900, false), false)).isTrue();
        var lookup = flow().lookup().lookupId();
        var line = new PaymentOrderReport.Line("컵", 16900L, 1, clock.instant(), null,
            PaymentOrderReport.Source.PAYMENTS, "CONFIRMED", "one", List.of(), "CHARGE");
        judgeRuns.answer("{\"verdict\": \"PAYMENT_FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");
        String reply = flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(false, List.of(line), false, true));
        assertThat(reply).contains("결제는 완료됐고 주문 상세만 확인하지 못했다", "agent_report");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.PAYMENT_CONFIRMED);
        assertThat(reached("example.com")).isEqualTo("PAID");
        assertThat(waits.noRetryReason(subtaskId, Instant.EPOCH)).hasValueSatisfying(reason -> assertThat(reason).contains("결제완료 내역을 확인했다").doesNotContain("agent_report"));
        empty(lookup);
        assertThat(click(order("컵", 2000, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("날짜만 온 첫 내역 보고는 닫지 않고 시각을 한 번 되묻고, 같은 번호로 시각을 넣어 다시 보고하면 결제 완료로 닫으며 다시 결제하지 않는다")
    void asksTimeOnceForDateOnlyReport() {
        choose(2000);
        assertThat(click(order("컵", 2000, 18900, false), false)).isTrue();
        var lookup = flow().lookup();
        judgeRuns.answer("{\"verdict\": \"PAYMENT_FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");

        assertThat(flows.report(user.id(), conversationId(), caller.id(), lookup.lookupId(), PaymentReports.read(false, List.of(dated()), false, true)))
            .contains("아직 닫지 않았다", "orderedAt", "같은 lookupId", "지어내지 말고");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flow().lookup()).isEqualTo(lookup);
        assertThat(flow().timeAsked()).isTrue();

        var timed = new PaymentOrderReport.Line("컵", 16900L, 1, clock.instant(), null,
            PaymentOrderReport.Source.PAYMENTS, "CONFIRMED", "one", List.of(), "CHARGE");
        assertThat(flows.report(user.id(), conversationId(), caller.id(), lookup.lookupId(), PaymentReports.read(false, List.of(timed), false, true)))
            .contains("결제는 완료됐고");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.PAYMENT_CONFIRMED);
        assertThat(click(order("컵", 2000, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("시각을 되물은 뒤에도 날짜만 오면 두 번 묻지 않고 결과 모름으로 닫는다")
    void secondDateOnlyReportCloses() {
        choose(2000);
        click(order("컵", 2000, 18900, false), false);
        var lookup = flow().lookup().lookupId();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        var report = PaymentReports.read(false, List.of(dated()), false, true);

        flows.report(user.id(), conversationId(), caller.id(), lookup, report);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flows.report(user.id(), conversationId(), caller.id(), lookup, report)).contains("결제가 됐는지 확인하지 못했다").doesNotContain("아직 닫지 않았다");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        var timed = new PaymentOrderReport.Line("컵", 16900L, 1, clock.instant(), null,
            PaymentOrderReport.Source.PAYMENTS, "CONFIRMED", "one", List.of(), "CHARGE");
        assertThat(flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(false, List.of(timed), false, true)))
            .as("시각을 넣은 늦은 보고는 받지 않고 정해진 결과를 다시 알린다")
            .contains("받지 않았다", "앞서 받은 확인 결과를 바꾸지 않는다", "이번 결제인지 확정하지 못했다고 먼저 알리고");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(failedResult()).contains("이미 결제 제출을 시도했다", "이번 결제가 완료됐다고도 안 됐다고도 말하지 않는다", "이번 결제인지 확정하지 못했다고 먼저 알리고");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("인증 만료 뒤 시각을 되물었는데 다음 보고가 비었으면 결제가 없다고 보지 않고 다시 제출하지 않는다")
    void emptyReportAfterAskingTimeDoesNotResubmit() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var lookup = expired();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(true, List.of(dated()), true, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);

        judgeRuns.answer("{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        assertThat(flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(true, List.of(), true, true)))
            .contains("결제되지 않았다고 전하지 않는다");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        clock.advance(Duration.ofMinutes(1));
        assertThat(click(order("컵", 0, 18900, true), true)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("시각을 되물은 뒤 사람이 결제 화면을 열었다 닫아 내역을 새로 읽어도, 앞 보고에 이번 결제일 수 있는 주문이 있었으므로 없다고 보지 않고 다시 결제하지 않는다")
    void viewedAfterAskingTimeDoesNotResubmit() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var lookup = expired();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(true, List.of(dated()), true, true));

        openScreen(handoff().publicId());
        closeScreen();
        assertThat(flow().lookup().lookupId()).isNotEqualTo(lookup);
        empty(flow().lookup().lookupId());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("첫 제출보다 앞선 날의 날짜만 온 보고는 시각을 되묻지 않는다")
    void earlierDateIsNotAsked() {
        choose(2000);
        click(order("컵", 2000, 18900, false), false);
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        var line = new PaymentOrderReport.Line("컵", 16900L, 1, null, today().minusDays(1),
            PaymentOrderReport.Source.PAYMENTS, "CONFIRMED", "one", List.of(), "CHARGE");
        flows.report(user.id(), conversationId(), caller.id(), flow().lookup().lookupId(), PaymentReports.read(false, List.of(line), false, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("주문 확인 지시는 첫 제출 시각을 UTC 가 아니라 한국 시간으로 적는다")
    void lookupInstructionUsesServiceTime() {
        choose(2000);
        click(order("컵", 2000, 18900, false), false);
        var since = flow().orderSince();
        assertThat(continuations.of(subtaskId).orElseThrow().input())
            .contains("+09:00에 보낸 결제", since.atZone(ZoneId.of("Asia/Seoul")).toLocalDateTime().truncatedTo(ChronoUnit.SECONDS).toString())
            .doesNotContain(since.toString());
    }


    private static final String LEAVE_SCREEN = "사람을 더 기다리지 않고 지금 내역을 연다. 화면은 이미 끝나 내역을 열어도 인증이 끊기지 않는다. 결제가 됐는지는 내역으로만 정한다.";


    private String lookupInput() {
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        return continuations.of(subtaskId).orElseThrow().input();
    }


    @Test
    @DisplayName("결제를 보낸 뒤 인증 화면을 사람에게 넘기지 않았으면, 늦게 뜬 인증을 비서가 넘길 수 있게 화면이 끝났다고 적지 않는다")
    void lookupInstructionWithoutHandoffDoesNotLeaveScreen() {
        choose(2000);
        click(order("컵", 2000, 18900, false), false);
        assertThat(lookupInput()).startsWith("[주문 확인]").doesNotContain("기다리지 않고", "만료", "이미 끝났다");
    }


    @Test
    @DisplayName("인증이 만료돼 다시 누른 뒤 새 인증 화면을 넘기지 않았으면, 앞서 넘긴 화면이 있어도 화면이 끝났다고 적지 않는다")
    void lookupInstructionIgnoresEarlierHandoff() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        empty(expired());
        clock.advance(Duration.ofMinutes(1));
        click(order("컵", 0, 18900, true), false);
        assertThat(lookupInput()).startsWith("[주문 확인]").doesNotContain("기다리지 않고", "만료", "이미 끝났다");
    }


    @Test
    @DisplayName("넘긴 인증 화면이 만료됐으면 주문 확인 지시에 만료 사실을 적어, 비서가 사람을 기다리지 않고 내역을 열게 한다")
    void lookupInstructionTellsExpiry() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        expired();
        assertThat(lookupInput()).contains("넘겼던 결제 화면은 만료됐고", LEAVE_SCREEN, "그보다 하루 앞선 줄부터 지금까지의 줄", "작업 지식에 적힌 기간과 다르면 이 기간을 따른다").doesNotContain("이미 끝났다");
    }


    @ParameterizedTest(name = "다 했어요={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("사용자가 다 했어요나 인증하지 않을래요를 눌렀으면 주문 확인 지시에 화면이 끝난 사실만 적고, 결제 여부는 내역으로만 정하게 한다")
    void lookupInstructionTellsFinish(boolean done) {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        expired();
        flows.finished(handoff(), done);
        assertThat(lookupInput()).contains("넘겼던 결제 화면은 이미 끝났다", LEAVE_SCREEN).doesNotContain("만료됐고", "결제를 마쳤");
    }


    @Test
    @DisplayName("결과를 모르는 결제를 사용자가 다시 찾아 달라고 한 뒤 하위 작업이 이어 가도, 사용자가 화면을 닫았다고 적지 않고 화면이 끝난 사실만 적는다")
    void lookupInstructionForSearchAgainStaysNeutral() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        flows.report(user.id(), conversationId(), caller.id(), expired(), new PaymentOrderReport(false, List.of(), false, false));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);

        flows.report(user.id(), conversationId(), caller.id(), null, new PaymentOrderReport(false, List.of(), false, false));

        assertThat(lookupInput()).contains("넘겼던 결제 화면은 이미 끝났다", LEAVE_SCREEN).doesNotContain("사용자가 넘겨받은", "돌려줬다");
    }


    private PaymentOrderReport.Line dated() {
        return new PaymentOrderReport.Line("컵", 16900L, 1, null, today(), PaymentOrderReport.Source.PAYMENTS, "CONFIRMED", "one", List.of(), "CHARGE");
    }


    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"));
    }


    @Test
    @DisplayName("이전 구매를 결제완료로 닫은 뒤 새 지시가 결제 전에 실패하면 그 결제 사실을 새 결과로 전달하지 않는다")
    void oldPaymentDoesNotDescribeNewInstruction() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, false), false)).isTrue();
        var line = new PaymentOrderReport.Line("컵", 18900L, 1, clock.instant(), null,
            PaymentOrderReport.Source.PAYMENTS, "CONFIRMED", "one", List.of(), "CHARGE");
        judgeRuns.answer("{\"verdict\": \"PAYMENT_FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");
        flows.report(user.id(), conversationId(), caller.id(), flow().lookup().lookupId(),
            PaymentReports.read(false, List.of(line), false, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.PAYMENT_CONFIRMED);

        clock.advance(Duration.ofMinutes(1));
        jdbc.update("update delegated_subtask set queued_at = ?, status = 'FAILED' where id = ?",
            Timestamp.from(clock.instant()), subtaskId);
        assertThat(waits.noRetryReason(subtaskId, clock.instant())).isEmpty();
        assertThat(views.work(user.id(), conversationId(), subtaskId, 500).orElseThrow().getFirst().result())
            .doesNotContain("결제완료", "결제는 완료");
    }


    @Test
    @DisplayName("결제 제출 후 내역 확인이 실패하면 상위에 제출 사실을 전하고 내역 재조회는 허용한다")
    void failedLookupPreservesSubmittedPayment() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, false), false)).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(waits.noRetryReason(subtaskId, Instant.EPOCH)).as("내역 읽기는 재시도할 수 있다").isEmpty();

        jdbc.update("update agent_execution set status = 'FAILED', finished_at = ? where id = ?", Timestamp.from(clock.instant()), caller.id());
        jdbc.update("update delegated_subtask set status = 'FAILED' where id = ?", subtaskId);
        assertThat(views.work(user.id(), conversationId(), subtaskId, 500).orElseThrow().getFirst().result())
            .contains("결제를 제출했고", "결과를 확인하지 못했다", "다시 구매하지 않는다").doesNotContain("이어 간다");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("결제완료 보고를 받은 시각보다 뒤의 결제 줄은 이 결제의 확인 근거로 받지 않는다")
    void rejectsFuturePaymentHistory() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, false), false)).isTrue();
        var future = new PaymentOrderReport.Line("컵", 18900L, 1, clock.instant().plusSeconds(60), null,
            PaymentOrderReport.Source.PAYMENTS, "CONFIRMED", "one", List.of(), "CHARGE");
        judgeRuns.answer("{\"verdict\": \"PAYMENT_FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");
        flows.report(user.id(), conversationId(), caller.id(), flow().lookup().lookupId(),
            PaymentReports.read(false, List.of(future), false, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "주문 내역을 읽음={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("같은 때에 똑같은 주문이나 결제가 둘 보이면 완료로 닫지 않고, 한 건을 확인했다는 판정의 글이나 금액 문제가 아니라 중복 결제인지 확인해 달라고 알린다")
    void twinOrdersTellPossibleDoublePayment(boolean ordersRead) {
        choose(0);
        click(order("컵", 0, 18900, false), false);
        var source = ordersRead ? PaymentOrderReport.Source.ORDERS : PaymentOrderReport.Source.PAYMENTS;
        var lines = Stream.of("one", "two").map(key -> new PaymentOrderReport.Line("컵", 18900L, 1, clock.instant(), null, source, "CONFIRMED", key, List.of(),
            ordersRead ? "ORDER_TOTAL" : "CHARGE", true)).toList();
        judgeRuns.answer("{\"verdict\": \"" + (ordersRead ? "FOUND" : "PAYMENT_FOUND") + "\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"한 건이 맞다\"}");

        String reply = flows.report(user.id(), conversationId(), caller.id(), flow().lookup().lookupId(), PaymentReports.read(ordersRead, lines, ordersRead, true));

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(reply).contains("중복 결제가 아닌지").doesNotContain("승인한 금액을 넘거나", "한 건이 맞다");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("내역의 같은 주문이 사람이 맡긴 금액을 넘으면 완료로 닫지 않고 다시 누르지도 않는다")
    void overChargeIsNotCompletion() {
        choose(2000);
        click(order("컵", 2000, 18900, false), false);
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");
        String reply = flows.report(user.id(), conversationId(), caller.id(), flow().lookup().lookupId(),
            PaymentReports.read(true, List.of(ordered("컵", 18901L)), true, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(reached("example.com")).as("결과 모름은 실제 결제가 아니다").isEqualTo("PAY_CARD");
        assertThat(reply).contains("승인한 금액을 넘거나");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("인증 만료 뒤 내역에 다른 주문만 있어 판정 모델이 없음으로 답하면 같은 선택으로 한 번만 다시 제출한다")
    void judgedNoneReopensOnce() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var lookup = expired();
        judgeRuns.answer("{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(true, List.of(ordered("무선 마우스", 29000L)), true, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        clock.advance(Duration.ofMinutes(1));
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        assertThat(flow().retried()).isTrue();
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("인증 만료 뒤 어느 나라 시각인지 몰라 시각과 날짜를 모두 뺀 같은 금액의 줄이 있으면, 판정 모델이 없음으로 답해도 다시 결제하지 않는다")
    void untimedOrderStopsResubmission() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var lookup = expired();
        judgeRuns.answer("{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        var untimed = new PaymentHandoffs.Line("컵", 18900L, 1, null, null, "ORDERS", "CONFIRMED", "one", List.of(), "ORDER_TOTAL");
        paymentHandoffs.report(user.id(), caller.id(), lookup, PaymentReports.handed(true, List.of(untimed), true, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        clock.advance(Duration.ofMinutes(1));
        assertThat(click(order("컵", 0, 18900, true), true)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("인증 만료 뒤 내역에 이번 결제일 수 있는 줄이 있으면 판정 모델이 없음으로 답해도 다시 제출하지 않고, 비서에게 없다는 이유 대신 단정할 수 없다고 전한다")
    void confirmedPaymentStopsResubmission() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var lookup = expired();
        judgeRuns.answer("{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"일치하는 주문이 없다\"}");
        var paid = new PaymentOrderReport.Line("컵", 18900L, 1, clock.instant(), null,
            PaymentOrderReport.Source.PAYMENTS, "CONFIRMED", "one", List.of(), "CHARGE");
        String reply = flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(true, List.of(paid), true, true));
        assertThat(reply).contains("시간대 표시가 없어 앞선 주문이라고 정할 수 없는", "이번 결제가 없다고 볼 수 없다").doesNotContain("일치하는 주문이 없다");
        assertThat(reply).as("다른 주문이라는 답을 받은 뒤의 길").contains("앞선 승인을 다시 쓰지 않고 새 카드를 열어 다시 승인받는다");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        clock.advance(Duration.ofMinutes(1));
        assertThat(click(order("컵", 0, 18900, true), true)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("사용자가 결제 할 일을 끝냄으로 닫은 뒤 하위 작업이 실패하면 결제를 마쳤다는 답과 재구매 금지를 상위에 전하고 다시 하지 않는다")
    void doneTodoPreservesPayment() {
        closeTodo(true);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.TODO_DONE);
        assertThat(waits.noRetryReason(subtaskId, Instant.EPOCH)).isPresent();
        assertThat(failedResult()).contains("비서가 이 결제를 제출한 적이 있", "사용자가 이 결제를 마쳤다고 알리고 닫았다", "다시 결제하거나 구매하지 않는다");
    }


    @Test
    @DisplayName("결제를 제출한 뒤 사용자가 결제 할 일을 하지 않기로 닫고 하위 작업이 실패하면 결제 여부를 단정하지 않고 제출한 사실과 재구매 금지를 상위에 전한다")
    void droppedTodoPreservesSubmission() {
        closeTodo(false);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.TODO_CLOSED);
        assertThat(waits.noRetryReason(subtaskId, Instant.EPOCH)).isPresent();
        assertThat(failedResult()).contains("비서가 이 결제를 제출한 적이 있", "사용자가 할 일을 닫았고 결제했는지는 모른다", "다시 결제하거나 구매하지 않는다")
            .doesNotContain("결제를 그만뒀다", "결제를 마쳤다");
    }


    /** 결제를 한 번 제출하고 인증을 열지 않아 할 일로 내려간 뒤 사용자가 그 할 일을 닫는다. */
    private void closeTodo(boolean done) {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        reminders.remind(now.plusSeconds(90));
        reminders.remind(now.plusSeconds(1800));
        var todo = followUps.list(user).stream().filter(row -> row.title().contains("결제 마치기")).findFirst().orElseThrow();
        if (done) {
            followUps.done(user, todo.publicId());
        } else {
            followUps.drop(user, todo.publicId());
        }
    }


    private void end(String status) {
        jdbc.update("update agent_execution set status = ?, finished_at = ? where id = ?", status, Timestamp.from(clock.instant()), caller.id());
        jdbc.update("update delegated_subtask set status = ? where id = ?", status, subtaskId);
    }


    private String failedResult() {
        end("FAILED");
        return views.work(user.id(), conversationId(), subtaskId, 500).orElseThrow().getFirst().result();
    }


    @Test
    @DisplayName("판정이 도는 사이 하위 작업의 실행이 바뀌면 앞 실행의 보고를 받지 않고 다시 제출하지 않는다")
    void dropsReportWhenExecutionChangesWhileJudging() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var lookup = expired();
        judgeRuns.answer(run -> {
            jdbc.update("update delegated_subtask set current_execution_id = null where id = ?", subtaskId);
            return "{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}";
        });
        String reply = flows.report(user.id(), conversationId(), caller.id(), lookup,
            PaymentReports.read(true, List.of(ordered("무선 마우스", 29000L)), true, true));
        assertThat(reply).contains("받지 않았다");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(clicks).hasValue(1);
    }


    private PaymentOrderReport.Line ordered(String product, long amount) {
        return new PaymentOrderReport.Line(product, amount, 1, clock.instant(), null, PaymentOrderReport.Source.ORDERS, "CONFIRMED", "one",
            List.of(), "ORDER_TOTAL");
    }


    @Test
    @DisplayName("전송 기록 뒤 서버가 재시작하면 재전송 없이 두 내역만 조회한다")
    void lostResponse() {
        choose(0);
        click(order("컵", 0, 18900, true), true, sweep::sweep);
        assertThat(flow().lookup().entry()).isEqualTo(PaymentEntry.FINISH);
        empty(flow().lookup().lookupId());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(click(order("컵", 0, 18900, true), true)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("인증을 열지 않고 브라우저가 꺼지면 할 일 하나를 만들고 지금 하기는 내역부터 확인한다")
    void deferred() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        reminders.remind(now.plusSeconds(90));
        reminders.remind(now.plusSeconds(1800));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        var pending = followUps.list(user).stream().filter(row -> row.title().contains("결제 마치기")).toList();
        assertThat(pending).hasSize(1);
        todos.resume(user.id(), pending.getFirst().publicId());
        assertThat(flow().lookup().entry()).isEqualTo(PaymentEntry.RESUME);
        assertThat(lookupInput()).contains("할 일에서 이어 가라고 했다", LEAVE_SCREEN);
        empty(flow().lookup().lookupId());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        assertThat(clicks).hasValue(1);
    }


    ConnectorAction handoff() {
        var root = actions.findPaymentRoots(user.id(), conversationId()).getFirst();
        return actions.findByPaymentRootIdOrderByIdAsc(root.id()).getLast();
    }


    /** 그 카드의 원격 화면을 연다. 이미 열려 있으면 바꿔 연다. */
    void openScreen(UUID card) {
        if (cardScreen == null) {
            cardScreen = CardScreen.open(browserScreens, user.id(), card);
        } else {
            cardScreen.show(card);
        }
    }


    @AfterEach
    void closeScreen() {
        if (cardScreen != null) {
            cardScreen.close();
            cardScreen = null;
        }
    }


    UUID expired() {
        doReturn(new PaymentJudgement(PaymentJudgement.Screen.EXPIRED, false, null, null)).when(screens).judge(any(), any(), any(), any(), any());
        flows.view(user.id(), conversationId(), handoff().publicId(), true);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flow().lookup().sources()).containsExactlyInAnyOrder(PaymentOrderReport.Source.ORDERS, PaymentOrderReport.Source.PAYMENTS);
        return flow().lookup().lookupId();
    }


    void empty(UUID lookup) {
        flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(true, List.of(), true, true));
    }


    /** 테스트의 JDBC 시각과 서버의 UTC 시각이 어긋나지 않도록 결제와 비교하는 시각은 제품과 같은 JPA로 적는다. */
    private void prepareReopening() {
        Instant queuedAt = clock.instant();
        choose(0);
        click(order("컵", 0, 18900, true), true);
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).as("상품 카드에서 재준비 지시를 한 번만 받는다")
            .singleElement().asString().contains(id.toString());
        clock.advance(Duration.ofSeconds(1));
        Instant startedAt = clock.instant();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            entityManager.createQuery("update DelegatedSubtask s set s.queuedAt = :queued, s.updatedAt = :queued where s.id = :id")
                .setParameter("queued", queuedAt).setParameter("id", subtaskId).executeUpdate();
            entityManager.createQuery("update AgentExecution e set e.startedAt = :started, e.finishedAt = :started, e.status = :done where e.id = :id")
                .setParameter("started", startedAt).setParameter("done", ExecutionStatus.SUCCEEDED).setParameter("id", caller.id()).executeUpdate();
        });
        assertThat(waits.of(subtaskId, startedAt).inputs()).isEmpty();
    }


    @Test
    @DisplayName("주문서를 다시 준비하지 않고 답만 하면 새 입력 전까지 기다리고 기한이 지나면 재구매 없이 실패로 닫는다")
    void waitsForReopeningUntilTimeout() throws Exception {
        prepareReopening();
        scheduler.onDelegationFinished(new DelegationFinished(conversationId(), caller.id()));
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertNoRepurchase();
        scheduler.requestResume(user.id(), subtaskId);
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertNoRepurchase();

        clock.advance(Duration.ofMinutes(11));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        scheduler.requestResume(user.id(), subtaskId);
        scheduler.requestResume(user.id(), subtaskId);

        assertThat(subtaskStatus()).isEqualTo("FAILED");
        assertNoRepurchase();
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("기한을 넘겨 결제를 닫는 동안 도착한 재개 요청은 닫힌 결과를 읽고 재구매하지 않는다")
    void resumesAfterTimeoutCommit() throws Exception {
        prepareReopening();
        // 종료 판정과 독립적으로 이미 멈춘 작업의 복귀 경합을 본다.
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        clock.advance(Duration.ofMinutes(11));
        var closed = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            try {
                var closing = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    limits.closeOverdue(clock.instant());
                    assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
                    closed.countDown();
                    await(commit);
                }));
                assertThat(closed.await(10, TimeUnit.SECONDS)).isTrue();
                var resuming = pool.submit(() -> scheduler.requestResume(user.id(), subtaskId));
                assertThatThrownBy(() -> resuming.get(700, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                commit.countDown();
                closing.get(10, TimeUnit.SECONDS);
                resuming.get(10, TimeUnit.SECONDS);
            } finally {
                commit.countDown();
            }
        }
        assertThat(subtaskStatus()).isEqualTo("FAILED");
        assertNoRepurchase();
    }


    @Test
    @DisplayName("더 최근에 끝난 결제가 많아도 오래된 재준비를 찾고 닫힌 뒤에도 결과 모름을 놓치지 않는다")
    void keepsOlderPaymentWhenNewerPaymentsEnded() {
        prepareReopening();
        Long rootId = actions.findPaymentRoots(user.id(), conversationId()).getFirst().id();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            for (int i = 0; i < 20; i++) {
                var row = actions.saveAndFlush(ConnectorAction.decided(user.id(), "other-shop", caller.agentId(), caller, "mcp__other-shop__sheet", "sheet",
                    new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.NONE), true, UUID.randomUUID().toString(), "b".repeat(64), clock.instant()));
                row.joinPayment(row.id());
                var sheet = PaymentFlow.orderSheet(new PaymentFlow.Scope(null, conversationId()), clock.instant(), null);
                codec.seal(row, sheet.withPhase(PaymentPhase.DONE), null);
            }
        });

        assertThat(continuations.of(subtaskId, null)).hasValueSatisfying(state -> assertThat(state.roots()).containsExactly(rootId));
        clock.advance(Duration.ofMinutes(11));
        limits.closeOverdue(clock.instant());
        assertThat(continuations.of(subtaskId, null)).isEmpty();
        jdbc.update("update delegated_subtask set status = 'PAUSED', paused_at = ? where id = ?", Timestamp.from(clock.instant()), subtaskId);
        scheduler.requestResume(user.id(), subtaskId);
        assertThat(subtaskStatus()).isEqualTo("FAILED");
        assertNoRepurchase();
    }


    private void assertNoRepurchase() {
        assertThat(clicks).as("처음 결제할 때만 눌렀다").hasValue(1);
        Long root = productOffers.findByPublicIdAndUserId(id, user.id()).orElseThrow().actionId();
        var payment = codec.open(actions.findById(root).orElseThrow()).orElseThrow();
        assertThat(payment.choice().attempts()).as("최초 제출 이후 새 결제 시도가 없다").hasSize(1);
        assertThat(jdbc.queryForObject("select retry_count from delegated_subtask where id = ?", Integer.class, subtaskId))
            .as("일반 재시도에 넣지 않았다").isZero();
        assertThat(jdbc.queryForObject("select count(*) from agent_execution where subtask_id = ?", Long.class, subtaskId))
            .as("재구매를 맡는 실행을 새로 만들지 않았다").isOne();
    }


    @Test
    @DisplayName("결제되지 않은 것을 확인해 같은 승인으로 이어 갈 때, 비서에게 이어서 다시 결제한다고 알리고 답을 기다리지 않을 질문은 적지 않게 한다")
    void tellsAssistantPaymentContinues() {
        choose(0);
        click(order("컵", 0, 18900, true), true);

        String reply = flows.report(user.id(), conversationId(), caller.id(), expired(), PaymentReports.read(true, List.of(), true, true));

        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        assertThat(reply).contains("서버가 같은 승인으로 이어서 다시 결제하게 한다", "금액이 오르면 사용자에게 다시 확인받는다",
            "답을 기다리지 않으면서 다시 결제할지 묻거나 말해 달라고 적지 않는다", "ask_user 로 묻고 답을 기다린다");
    }


    @Test
    @DisplayName("다른 일의 구매가 결제 단추를 누르는 중이면 이 구매는 누르지 않고 선택도 그대로 두며, 그 제출이 끝나면 같은 요청으로 한 번 누른다")
    void waitsForOtherPurchaseSubmission() {
        choose(0);
        var before = onlyCard().lastChoice().stage();
        Long other = otherPurchaseSubmitting();

        assertThat(click(order("컵", 0, 18900, true), false)).isFalse();
        assertThat(clicks).hasValue(0);
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(before);

        jdbc.update("update connector_action set status = 'FAILED' where id = ?", other);
        assertThat(click(order("컵", 0, 18900, true), false)).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("마지막 선택 결제의 인증 화면을 열었다 접고 그대로 두면, 같은 대화에서 확인하던 앞 결제를 30분까지만 미루고 그 뒤 10분이 지나면 결과 모름으로 닫는다")
    void closesOtherLookupWhenOpenedVerificationIsLeft() {
        browserRunning(clock.instant().minusSeconds(60));
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        ConnectorAction verification = handoff();
        Instant handed = clock.instant();
        ConnectorAction earlier = lookingSheet(handed.minusSeconds(1));
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE)).when(screens).judge(any(), any(), any(), any(), any());
        flows.view(user.id(), conversationId(), verification.publicId(), true);
        flows.view(user.id(), conversationId(), verification.publicId(), false);

        reminders.remind(handed.plus(Duration.ofMinutes(39)));
        limits.closeOverdue(handed.plus(Duration.ofMinutes(39)));
        assertThat(phaseOf(earlier)).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(phaseOf(verification)).as("연 적 있어 할 일로 내리지 않는다").isEqualTo(PaymentPhase.HANDED);

        limits.closeOverdue(handed.plus(Duration.ofMinutes(41)));
        assertThat(phaseOf(earlier)).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(phaseOf(verification)).isEqualTo(PaymentPhase.HANDED);
        assertThat(clicks).hasValue(1);
    }


    /** 같은 대화에서 답이 직접 넘긴 주문서다. 사람이 마쳐 비서가 내역을 확인하는 중이다. */
    private ConnectorAction lookingSheet(Instant since) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            var row = actions.saveAndFlush(ConnectorAction.decided(user.id(), "other-shop", caller.agentId(), caller, "mcp__other-shop__sheet", "sheet",
                new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.NONE), true, UUID.randomUUID().toString(), "b".repeat(64), since));
            row.joinPayment(row.id());
            var lookup = new PaymentFlow.Lookup(UUID.randomUUID(), Set.of(PaymentOrderReport.Source.ORDERS), PaymentEntry.FINISH, since, false);
            codec.seal(row, PaymentFlow.orderSheet(new PaymentFlow.Scope(null, conversationId()), since, null).lookingUp(lookup), since);
            return actions.saveAndFlush(row);
        });
    }


    private PaymentPhase phaseOf(ConnectorAction row) {
        Long root = actions.findById(row.id()).orElseThrow().paymentRootId();
        return codec.open(actions.findById(root).orElseThrow()).orElseThrow().phase();
    }


    /** 같은 사용자의 다른 일이 결제를 보내는 중인 승인 줄이다. */
    private Long otherPurchaseSubmitting() {
        var row = actions.save(ConnectorAction.decided(user.id(), "other-shop", caller.agentId(), caller, "mcp__other-shop__pay_order", "pay_order",
            new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.PURCHASE, ToolApproval.ALWAYS), false, UUID.randomUUID().toString(),
            "a".repeat(64), now));
        jdbc.update("update connector_action set status = 'EXECUTING', product_offer_id = (select id from product_offer where user_id = ? limit 1) where id = ?",
            user.id(), row.id());
        return row.id();
    }


    @Test
    @DisplayName("인증이 만료되고 두 내역이 비었을 때만 한 번 더 눌러 총 두 번 제출하며 두 번째 만료 뒤에는 멈춘다")
    void retriesOnlyOnce() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        var since = flow().orderSince();
        var lookup = expired();
        empty(UUID.randomUUID());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        empty(lookup);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        clock.advance(Duration.ofMinutes(1));
        assertThat(click(order("컵", 0, 18400, true), true)).isTrue();
        assertThat(flow().orderSince()).isEqualTo(since);
        assertThat(flow().choice().attempts()).extracting(a -> a.orderTotalKrw()).containsExactly(18900L, 18400L);
        assertThat(flow().retried()).isTrue();
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(click(order("컵", 0, 18400, true), true)).isFalse();
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("결제를 두 번 제출하고 결과를 모르면 하위 작업과 비서가 받는 글에 두 번 제출했다고 적고, 한 번 제출했으면 횟수를 적지 않는다")
    void tellsHowManyTimesSubmitted() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var first = expired();
        assertThat(waits.failureResultReason(subtaskId, null).orElseThrow()).as("한 번 제출했을 때").contains("결제를 제출했고").doesNotContain("번 제출했다");
        empty(first);
        clock.advance(Duration.ofMinutes(1));
        click(order("컵", 0, 18900, true), true);
        var second = expired();

        assertThat(flows.report(user.id(), conversationId(), caller.id(), second, PaymentReports.read(true, List.of(), true, true)))
            .as("내역을 보고한 하위 작업이 받는 글").startsWith("결제를 2번 제출했다. ").contains("결제가 됐는지 확인하지 못했다");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(flows.report(user.id(), conversationId(), caller.id(), second, PaymentReports.read(true, List.of(), true, true)))
            .as("닫힌 뒤 늦게 보고한 쪽이 받는 글").contains("결제를 2번 제출했다. 이 결제는 결과를 확인하지 못한 채 닫혔다");
        assertThat(failedResult()).as("결과를 전하는 비서가 받는 글").contains("결제를 2번 제출했다. 이미 결제 제출을 시도했다");
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("결제를 보낸 구매는 결과가 정해질 때까지 비서가 멈추거나 다른 구매로 바꾸지 못한다")
    void assistantKeepsSentPayment() {
        choose(0);
        click(order("컵", 0, 18900, true), true, () -> assistantCannotStop(PaymentPhase.RESUBMITTING));
        assistantCannotStop(PaymentPhase.HANDED);
        expired();
        assistantCannotStop(PaymentPhase.LOOKUP);
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "끝난 상태={0}")
    @ValueSource(strings = {"FAILED", "SUCCEEDED"})
    @DisplayName("결제를 보낸 하위 작업이 끝났어도 결과가 정해질 때까지 비서가 다른 구매로 바꾸지 못하고, 정해지면 이미 끝났다고 답한다")
    void assistantKeepsSentPaymentOfEndedSubtask(String ended) {
        choose(0);
        click(order("컵", 0, 18900, false), false);
        end(ended);
        var nested = conversationRun();
        jdbc.update("update agent_execution set status = 'FAILED', subtask_id = ?, parent_execution_id = ? where id = ?", subtaskId, caller.id(), nested.id());

        assistantCannotStop(PaymentPhase.LOOKUP);
        assertThat(stopByExecution(caller.id())).as("결제를 기다리라는 글과 다시 맡기라는 글을 함께 주지 않는다").contains(ended).doesNotContain("다시 맡기거나");
        assertThat(stopByExecution(nested.id())).as("하위 작업이 다시 맡긴 실행").doesNotContain("결제를 이미 보냈").contains("다시 맡기거나");

        jdbc.update("update agent_execution set status = 'RUNNING', finished_at = null where id = ?", caller.id());
        jdbc.update("update delegated_subtask set status = 'RUNNING' where id = ?", subtaskId);
        flows.report(user.id(), conversationId(), caller.id(), flow().lookup().lookupId(), PaymentReports.read(false, List.of(), true, false));
        end(ended);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(scheduler.stopInConversation(user.id(), conversationId(), subtaskId)).contains(SubtaskStopResult.ALREADY_ENDED);
        assertThat(scheduler.stopWorkByAssistant(user.id(), conversationId(), subtaskId)).isEqualTo(SubtaskStopResult.ALREADY_ENDED);
        assertThat(stopByExecution(caller.id())).doesNotContain("결제를 이미 보냈");
        assertThat(subtaskStatus()).isEqualTo(ended);
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"하위 작업 번호", "일 번호", "실행 번호", "고쳐 맡기기"})
    @DisplayName("비서의 멈추기와 고치기가 결제 보내기와 겹쳐도 보낸 결제를 그대로 둔다")
    void assistantSeesPaymentBeingSent(String way) throws Exception {
        choose(0);
        var order = order("컵", 0, 18900, false);
        var bound = grants.bind(caller, "tab", now, "doc", true).orElseThrow();
        // 프록시를 벗긴 실제 저장을 테스트의 트랜잭션에서 돌려 커밋하는 때를 정한다
        PurchaseSubmissions saving = AopTestUtils.getTargetObject(submissions);
        var saved = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            try {
                var sending = pool.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
                    var claim = saving.claim(caller, bound, order);
                    saved.countDown();
                    await(commit);
                    return claim;
                }));
                assertThat(saved.await(10, TimeUnit.SECONDS)).as("결제 시도를 저장했다").isTrue();
                var stopping = pool.submit(() -> keptPayment(way));
                assertThatThrownBy(() -> stopping.get(700, TimeUnit.MILLISECONDS)).as("저장이 끝나기를 기다린다").isInstanceOf(TimeoutException.class);
                commit.countDown();

                assertThat(sending.get(10, TimeUnit.SECONDS)).isPresent();
                assertThat(stopping.get(10, TimeUnit.SECONDS)).as("보낸 결제가 있다고 답한다").isTrue();
            } finally {
                commit.countDown();
            }
        }
        assertThat(subtaskStatus()).isEqualTo("RUNNING");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.RESUBMITTING);
    }


    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    /** 비서가 그 길로 멈추거나 고치려 했을 때 보낸 결제가 있다는 답을 받았는가. */
    private boolean keptPayment(String way) {
        return switch (way) {
            case "하위 작업 번호" -> scheduler.stopInConversation(user.id(), conversationId(), subtaskId).orElseThrow() == SubtaskStopResult.PAYMENT_SENT;
            case "일 번호" -> scheduler.stopWorkByAssistant(user.id(), conversationId(), subtaskId) == SubtaskStopResult.PAYMENT_SENT;
            case "실행 번호" -> stopByExecution(caller.id()).contains("결제를 이미 보냈");
            default -> editPurchase().refusal() == Refusal.APPROVED_RUNNING;
        };
    }


    private WorkCreated editPurchase() {
        var step = new WorkStep("again", "다시", profile, "다른 곳에서 산다", List.of(), List.of(), subtaskId, PurchaseScope.BUY);
        return delegations.create(user, conversationRun(), "edit-" + UUID.randomUUID(), List.of(step), subtaskId, null, Map.of());
    }


    /** 비서가 실행 번호로 멈추기를 부르고 받는 글이다. */
    private String stopByExecution(Long executionId) {
        var delegated = mock(AgentDelegationService.class);
        when(delegated.status(any(), any(), any())).thenAnswer(call -> executionRows.findById(executionId));
        when(delegated.stop(any(), any(), any())).thenAnswer(call -> executionRows.findById(executionId).map(row -> new DelegationStop(row, false)));
        return stopTool(delegated).call(new McpCaller(user, conversationRun(), new McpCallContext(session, session, "call-stop")),
            new AgentStopArguments(executionId, null, null)).toString();
    }


    private McpAgentStopTool stopTool(AgentDelegationService delegated) {
        return DelegateToolBeans.builder().delegations(delegated).outputs(outputs).waits(waits).scheduler(scheduler).clock(clock).build().stop();
    }


    private void assistantCannotStop(PaymentPhase phase) {
        assertThat(flow().phase()).isEqualTo(phase);
        String before = subtaskStatus();
        for (String way : List.of("하위 작업 번호", "일 번호", "실행 번호", "고쳐 맡기기")) {
            assertThat(keptPayment(way)).as("%s, %s", way, phase).isTrue();
        }
        assertThat(taskStop.stop(user, conversationId(), "work:" + subtaskId)).as("대화 글, %s", phase).isFalse();
        assertThat(subtaskStatus()).isEqualTo(before);
        assertThat(flow().phase()).as("결제 묶음도 그대로다").isEqualTo(phase);
    }


    @ParameterizedTest(name = "멈추기 전에 보냄={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("비서가 실행 번호로 멈추면 이미 보낸 결제는 보냈다고 알리고, 보내지 않은 결제는 멈춘 뒤에 나가지 않는다")
    void stopByExecutionTellsSentPayment(boolean sent) {
        choose(0);
        if (sent) {
            click(order("컵", 0, 18900, true), true);
        }
        var delegated = mock(AgentDelegationService.class);
        when(delegated.status(any(), any(), any())).thenAnswer(call -> executionRows.findById(caller.id()));
        when(delegated.stop(any(), any(), any())).thenAnswer(call -> {
            clickWhileStopping();
            return Optional.of(new DelegationStop(executionRows.findById(caller.id()).orElseThrow(), true));
        });

        String reply = stopTool(delegated).call(new McpCaller(user, conversationRun(), new McpCallContext(session, session, "call-stop")), new AgentStopArguments(caller.id(), null, null)).toString();
        clickWhileStopping();

        assertThat(clicks).hasValue(sent ? 1 : 0);
        assertThat(reply.contains("결제를 이미 보냈")).isEqualTo(sent);
        assertThat(subtaskStatus()).isEqualTo(sent ? "RUNNING" : "STOPPED");
    }


    /** 멈추기와 겹쳐 이미 돌던 결제 누르기가 끝난다. 거절되면 결제는 나가지 않는다. */
    private void clickWhileStopping() {
        try {
            click(order("컵", 0, 18900, true), true);
        } catch (RuntimeException refused) {
            assertThat(refused).as("멈춘 하위 작업의 거절").isNotInstanceOf(NullPointerException.class);
        }
    }


    @Test
    @DisplayName("보낸 결제의 주문인지 묻는 중인 구매는 비서가 멈추지 못하고, 새 카드로 넘어가면 다시 멈춘다")
    void assistantKeepsPaymentInDoubt() {
        var late = paidBeforeHandoff();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        assertThat(checked(true, List.of(late))).contains("ask_user 로 한 번 묻는다");

        assistantCannotStop(PaymentPhase.REAPPROVING);

        assertThat(candidates.receive(caller, cupListing())).contains("를 표시했다");
        assertThat(scheduler.stopInConversation(user.id(), conversationId(), subtaskId)).contains(SubtaskStopResult.STOPPED);
        assertThat(clicks).as("처음 보낸 결제 한 번").hasValue(1);
    }


    @Test
    @DisplayName("보낸 결제가 남지 않은 구매는 비서가 지금처럼 멈춘다")
    void assistantStopsUnsentPayment() {
        choose(0);
        assertThat(scheduler.stopInConversation(user.id(), conversationId(), subtaskId)).as("승인만 받은 구매").contains(SubtaskStopResult.STOPPED);

        buysAgain();
        choose(0);
        click(order("컵", 0, 18900, true), true);
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        assertThat(scheduler.stopInConversation(user.id(), conversationId(), subtaskId)).as("내역에 주문이 없는 구매").contains(SubtaskStopResult.STOPPED);
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = PaymentPhase.class, names = {"HANDED", "LOOKUP", "UNKNOWN"})
    @DisplayName("결제를 보낸 구매도 사용자는 카드에서 그만둘 수 있고, 새로 부탁한 구매는 새 카드로 승인해 산다")
    void userStopsSentPaymentAndBuysAgain(PaymentPhase phase) {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        if (phase != PaymentPhase.HANDED) {
            UUID lookup = expired();
            if (phase == PaymentPhase.UNKNOWN) {
                flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(false, List.of(), true, false));
            }
        }
        assertThat(flow().phase()).isEqualTo(phase);

        assertThat(scheduler.stopSubtask(user.id(), conversationId(), subtaskId, subtaskId)).isEqualTo(SubtaskStopResult.STOPPED);
        assertThat(subtaskStatus()).isEqualTo("STOPPED");
        assertThat(scheduler.stopInConversation(user.id(), conversationId(), subtaskId)).as("사용자가 그만둔 뒤의 비서").contains(SubtaskStopResult.ALREADY_ENDED);

        clock.advance(Duration.ofMinutes(1));
        buysAgain();
        choose(0);
        assertThat(click(order("컵", 0, 18900, false), false)).as(refusal).isTrue();
        assertThat(clicks).as("앞 결제 한 번과 새 승인 한 번").hasValue(2);
    }


    /** 같은 대화에서 새 하위 작업으로 구매를 맡겨 새 카드를 연다. */
    private void buysAgain() {
        startsAgain();
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
    }


    /** 같은 대화에서 새 하위 작업으로 구매를 맡긴다. 카드는 아직 없다. */
    private void startsAgain() {
        session = conversationRun().hermesSessionId();
        linkPurchaseQuestion(session, true);
        subtaskId = inSubtask("RUNNING");
        caller = withChoice("BUY");
    }


    private String subtaskStatus() {
        return jdbc.queryForObject("select status from delegated_subtask where id = ?", String.class, subtaskId);
    }


    @Test
    @DisplayName("인증 만료 뒤 결제 내역을 읽지 못하면 다시 누르지 않고 결과 모름으로 둔다")
    void unreadableDoesNotRetry() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        flows.report(user.id(), conversationId(), caller.id(), expired(), PaymentReports.read(false, List.of(), true, false));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("다시 준비한 주문서의 인상 확인 중 마침을 받으면 인상 확인과 제출을 취소하고 내역만 확인한다")
    void finishCancelsPendingRetry() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var first = handoff();
        empty(expired());
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        assertThat(onlyCard().lastChoice().change()).isNotNull();
        flows.finished(first, true);
        assertThat(flow().lookup().entry()).isEqualTo(PaymentEntry.FINISH);
        empty(flow().lookup().lookupId());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("마침이 먼저 도착하면 만료 뒤 받은 빈 내역으로 다시 제출하지 않는다")
    void finishDuringLookup() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var lookup = expired();
        flows.finished(handoff(), true);
        empty(lookup);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "다 했어요={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("마지막 선택 결제의 만료 판단을 적으려고 기다리는 사이 다 했어요나 인증하지 않을래요가 먼저 커밋되면, 내역이 비어도 새 선택 없이 다시 제출하지 않는다")
    void answerCommittedWhileJudgementWaitsBlocksRetry(boolean done) throws Exception {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var card = handoff();
        List<Runnable> queued = new ArrayList<>();
        doAnswer(call -> queued.add(call.getArgument(0))).when(judges).submit(any());
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED)).when(screens).judge(any(), any(), any(), any(), any());
        flows.view(user.id(), conversationId(), card.publicId(), true);

        PaymentLockRace.commitWhileWaiting(jdbc, manager, card.paymentRootId(), () -> flows.finished(card, done), queued.removeFirst());

        var answered = flow();
        empty(answered.lookup().lookupId());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(answered.lookup().entry()).as("사람의 응답이 남는다").isEqualTo(PaymentEntry.FINISH);
        assertThat(click(order("컵", 0, 18900, true), true)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "다 했어요={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("다 했어요나 인증하지 않을래요를 누른 뒤 같은 결제의 인증 화면이 한 번 더 떠서 만료돼도, 내역이 비었다고 같은 선택으로 다시 제출하지 않고 결과 모름으로 닫는다")
    void earlierAnswerBlocksRetryAfterAnotherVerification(boolean done) {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        flows.finished(handoff(), done);
        assertThat(flow().lookup().entry()).isEqualTo(PaymentEntry.FINISH);
        clock.advance(Duration.ofMinutes(1));
        assertThat(submissions.handVerification(caller, "NEXT")).isTrue();

        empty(expired());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(click(order("컵", 0, 18900, true), true)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "다 했어요={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("다시 여는 중으로 남은 결제라도 같은 시도의 앞선 인증 카드에 사람이 응답했으면, 마지막 카드에 응답이 없어도 이전 선택으로 다시 제출하지 않는다")
    void earlierAnsweredCardBlocksReopening(boolean done) {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        flows.finished(handoff(), done);
        clock.advance(Duration.ofMinutes(1));
        assertThat(submissions.handVerification(caller, "NEXT")).isTrue();
        // 이 상태를 만드는 길은 막았으므로 제출 직전 검사만 보려고 상태를 직접 적는다
        var offerId = flow().choice().current().offerId();
        tx().executeWithoutResult(status -> {
            var root = actions.findPaymentRoots(user.id(), conversationId()).getFirst();
            lastChoices.recover(user.id(), offerId, root.id(), clock.instant(), clock.instant().plus(Duration.ofMinutes(20)),
                LastChoice.OrderCheck.of(UUID.randomUUID(), clock.instant(), true, new LastChoice.Price(18900, 18900)));
            codec.seal(root, codec.open(root).orElseThrow().withPhase(PaymentPhase.REOPENING), clock.instant());
        });

        assertThatThrownBy(() -> click(order("컵", 0, 18900, true), true)).isInstanceOf(IllegalStateException.class);

        assertThat(flow().choice().attempts()).as("새 시도를 남기지 않는다").hasSize(1);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("앞선 시도의 인증 카드에 응답했어도 사람이 새로 고른 선택의 결제는 보내고, 새 시도의 인증이 만료되면 그 선택으로 한 번 다시 제출할 수 있다")
    void answerOnEarlierAttemptDoesNotBlockFreshSelection() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        flows.finished(handoff(), true);
        clock.advance(Duration.ofMinutes(1));
        assertThat(submissions.handVerification(caller, "NEXT")).isTrue();
        // 새 인증 카드를 열지 않아 할 일로 내려갔고, 사람이 지금 하기로 직접 다시 시작했다
        reminders.remind(clock.instant().plusSeconds(90));
        reminders.remind(clock.instant().plusSeconds(1800));
        var pending = followUps.list(user).stream().filter(row -> row.title().contains("결제 마치기")).toList();
        todos.resume(user.id(), pending.getFirst().publicId());
        empty(flow().lookup().lookupId());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        clock.advance(Duration.ofMinutes(1));
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).as("새 선택의 결제").isTrue();

        clock.advance(Duration.ofMinutes(1));
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        assertThat(click(order("컵", 0, 18900, true), true)).as("새 선택의 한 번뿐인 재시도").isTrue();
        assertThat(clicks).hasValue(3);
    }


    @ParameterizedTest(name = "다시 여는 중: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("마지막 선택으로 산 결제의 인증 카드가 열린 동안이나 만료돼 다시 여는 중에 다 했어요 를 누르면, 내역만 읽고 같은 선택으로 다시 제출하지 않는다")
    void giveBackOnlyLooksUp(boolean reopening) {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        if (reopening) {
            empty(expired());
            assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        }

        assertThat(handoffButtons.closeByServer(user, handoff()).result()).isEqualTo(HandoffCloseResult.CHECKING);

        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flow().lookup().entry()).isEqualTo(PaymentEntry.FINISH);
        assertThat(handoff().handoff().outcome()).isEqualTo(HandoffOutcome.DONE);
        empty(flow().lookup().lookupId());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "다 했어요: {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("다 했어요나 그만두기로 응답한 뒤 인증 화면이 또 떠서 30분이 지나 만료되고 내역이 비어도, 새 선택 카드를 저절로 띄우지 않고 결과 모름으로 닫는다")
    void answeredAttemptDoesNotOfferNewChoiceAfterThirtyMinutes(boolean done) {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        flows.finished(handoff(), done);
        clock.advance(Duration.ofMinutes(1));
        assertThat(submissions.handVerification(caller, "NEXT")).isTrue();
        clock.advance(Duration.ofMinutes(30));

        empty(expired());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = HandoffOutcome.class, names = {"DONE", "STOPPED"})
    @DisplayName("다시 여는 중으로 남은 결제라도 마지막 인증 카드를 사람이 다 했어요나 그만둠으로 닫았으면 이전 선택으로 다시 제출하지 않는다")
    void answeredCardBlocksReopening(HandoffOutcome outcome) {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var card = handoff();
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        jdbc.update("update connector_action set handoff_closed_at = ?, handoff_outcome = ? where id = ?", Timestamp.from(now), outcome.name(), card.id());

        assertThatThrownBy(() -> click(order("컵", 0, 18900, true), true)).isInstanceOf(IllegalStateException.class);

        assertThat(flow().choice().attempts()).as("새 시도를 남기지 않는다").hasSize(1);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("사람이 열지 않은 실행은 이전 선택이 있어도 결제 단추를 누르지 못한다")
    void unattended() {
        choose(0);
        jdbc.update("update agent_execution set unattended = true where id = ?", caller.id());
        caller = owners.resolve(profile, session, session);
        assertThat(click(order("컵", 0, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("같은 승인으로 다시 준비하는 중에 로그인 카드의 화면을 열고 닫아도 승인을 거두지 않고 이어서 한 번 제출한다")
    void otherScreenKeepsRetry() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        empty(expired());

        openScreen(UUID.randomUUID());
        closeScreen();

        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("같은 승인으로 다시 준비하는 중에 사람이 그 결제 화면을 열면 승인을 거두고, 내역에 주문이 없으면 결과 모름으로 닫지 않고 새로 고르게 한다")
    void viewedPaymentScreenNeedsNewChoice() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        empty(expired());
        var card = handoff().publicId();

        openScreen(card);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        openScreen(card);
        closeScreen();
        empty(flow().lookup().lookupId());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        assertThat(clicks).as("앞선 승인으로 다시 누르지 않는다").hasValue(1);
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
    }


    @ParameterizedTest(name = "결제한 뒤 다 했어요 를 누름: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("같은 승인으로 다시 준비하는 중에 사람이 앞 화면을 가져가 결제하고 닫으면, 비서가 바로 다시 제출해도 누르지 않고 내역에서 그 결제를 찾아 끝낸다")
    void paidOnScreenWhileReopeningIsNotSubmittedAgain(boolean answers) {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        ConnectorAction card = handoff();

        openScreen(card.publicId());
        clickRefused();
        if (answers) {
            handoffButtons.close(user, conversationId(), card.publicId(), HandoffCloseOutcome.DONE);
        }
        closeScreen();
        clickRefused();
        assertThat(flow().phase()).as("닫은 뒤에는 내역부터 읽는다").isEqualTo(PaymentPhase.LOOKUP);
        Instant paidAt = clock.instant();
        reportFound(flow().lookup().lookupId(), new PaymentOrderReport.Line("컵", 18900L, 1, paidAt, null, PaymentOrderReport.Source.ORDERS, "CONFIRMED",
            "one", List.of(), "CHARGE"), 1, null);

        assertThat(flow().phase().ended()).isTrue();
        clickRefused();
        assertThat(clicks).as("처음 제출 한 번뿐이다").hasValue(1);
    }


    /** 앞선 승인으로 다시 제출해도 단추를 누르지 않는다. 거절은 거짓이나 예외로 온다. */
    private void clickRefused() {
        try {
            assertThat(click(order("컵", 0, 18900, true), true)).isFalse();
        } catch (IllegalStateException | ApiException refused) {
            assertThat(clicks).hasValue(1);
        }
    }


    @Test
    @DisplayName("만료를 확인한 직후 늦게 붙은 결제 화면은 내역만 새로 읽게 하고, 같은 승인으로 다시 준비할 기회는 남긴다")
    void lateScreenKeepsRetryChance() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        var old = expired();

        openScreen(handoff().publicId());
        closeScreen();
        empty(old);
        assertThat(flow().phase()).as("옛 번호의 보고").isEqualTo(PaymentPhase.LOOKUP);
        empty(flow().lookup().lookupId());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
    }


    @Test
    @DisplayName("30분 뒤 만료된 인증은 이전 선택으로 제출하지 않고 새 선택을 기다린다")
    void renewal() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        clock.advance(Duration.ofMinutes(30));
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        assertThat(clicks).hasValue(1);
        var first = id;
        id = offers.list(user, conversationId()).getLast().offerId();
        assertThat(id).isNotEqualTo(first);
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        assertThat(actions.findPaymentRoots(user.id(), conversationId())).hasSize(1);
        assertThat(flow().choice().attempts()).extracting(a -> a.offerId()).containsExactly(first, id);
        assertThat(flow().retried()).isFalse();
        assertThat(clicks).hasValue(2);
    }


    /** example.com 에서 낸 결제가 만료되고 두 내역이 비어, example.net 에서 같은 상품을 같은 값에 다시 낸다. 주문 시각은 뒤 제출의 몇 분 뒤다. */
    private PaymentOrderReport.Line paidAgainElsewhere() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        clock.advance(Duration.ofMinutes(30));
        empty(expired());
        assertThat(candidates.receive(caller, JSON.readTree(cupListing().toString().replace("example.com", "example.net")))).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        assertThat(flow().choice().attempts()).hasSize(2);
        clock.advance(Duration.ofMinutes(4));
        return ordered("컵", 18900L);
    }


    private void reportFound(UUID lookup, PaymentOrderReport.Line line, int matchedOrder, String matchedSite) {
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": " + matchedOrder + ", \"matchedSite\": "
            + (matchedSite == null ? "null" : "\"" + matchedSite + "\"") + ", \"reason\": \"테스트 판정\"}");
        flows.report(user.id(), conversationId(), caller.id(), lookup, PaymentReports.read(true, List.of(line), true, true));
        assertThat(flow().phase()).as("어느 사이트인지와 상관없이 결제는 확인됐다").isEqualTo(PaymentPhase.DONE);
    }


    /** 비서가 그 호스트의 화면을 열거나 읽은 도구 호출이다. */
    void opened(String host) {
        opened(caller, host);
    }


    private void opened(AgentExecution run, String host) {
        int sequence = events.lastSequence(run.id()) + 1;
        events.save(ExecutionEvent.builder().executionId(run.id()).sequence(sequence).eventType(ExecutionEventType.TOOL_COMPLETED)
            .toolName("browser_page_open").toolCallId("lookup-" + sequence).detail(host).failed(false).occurredAt(clock.instant()).build());
    }


    @Test
    @DisplayName("두 사이트에서 같은 상품을 같은 값에 냈고 뒤 사이트의 내역만 읽었는데 판정이 앞 사이트를 고르면, 어느 사이트에도 실제 결제를 남기지 않는다")
    void skipsPaidSiteWhenJudgeDisagreesWithReadHistory() {
        var line = paidAgainElsewhere();
        var lookup = expired();
        opened("order.example.net");

        reportFound(lookup, line, 1, "example.com");

        assertThat(reached("example.net")).isEqualTo("PAY_CARD");
        assertThat(reached("example.com")).as("사지 않은 사이트").isEqualTo("PAY_CARD");
    }


    @Test
    @DisplayName("내역 확인이 로그인으로 멈췄다가 새 실행으로 이어졌으면, 앞 실행에서 읽은 사이트의 주문을 새 실행이 읽은 사이트의 실제 결제로 남기지 않는다")
    void countsSitesReadBeforeResume() {
        var line = paidAgainElsewhere();
        var lookup = expired();
        var before = runs.saveAndFlush(AgentExecution.builder().userId(user.id()).agentId(caller.agentId()).profileName(profile)
            .conversationId(conversationId()).hermesSessionId("before-" + session).costMode(caller.costMode()).status(ExecutionStatus.SUCCEEDED)
            .startedAt(clock.instant()).build());
        jdbc.update("update agent_execution set subtask_id = ? where id = ?", subtaskId, before.id());
        opened(before, "www.example.com");
        opened("www.example.net");

        reportFound(lookup, line, 1, "example.com");

        assertThat(reached("example.net")).as("사지 않은 사이트").isEqualTo("PAY_CARD");
        assertThat(reached("example.com")).isEqualTo("PAID");
    }


    @Test
    @DisplayName("한 사이트에서 결제를 낸 뒤 다른 사이트에서 다시 냈는데 늦게 나타난 앞 주문을 찾으면 앞 사이트만 실제 결제로 남는다")
    void recordsPaidSiteOfEarlierAttempt() {
        var line = paidAgainElsewhere();
        var lookup = expired();
        opened("www.example.com");
        opened("www.example.net");

        reportFound(lookup, line, 1, "example.com");

        assertThat(reached("example.com")).isEqualTo("PAID");
        assertThat(reached("example.net")).as("주문을 찾지 못한 마지막 시도의 사이트").isEqualTo("PAY_CARD");
    }


    @Test
    @DisplayName("두 사이트의 내역을 모두 읽었고 판정도 어느 사이트인지 가리지 못하면, 결제는 확인하고 실제 결제는 어느 사이트에도 남기지 않는다")
    void skipsPaidSiteWhenUnclear() {
        var line = paidAgainElsewhere();
        var lookup = expired();
        opened("www.example.com");
        opened("www.example.net");

        reportFound(lookup, line, 1, null);

        assertThat(reached("example.com")).isEqualTo("PAY_CARD");
        assertThat(reached("example.net")).isEqualTo("PAY_CARD");
    }


    @Test
    @DisplayName("다시 누르기 직전 인상 확인이 기한을 넘기면 승인을 받지 않고 처음 한 번만 제출한다")
    void lateConfirmation() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        empty(expired());
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        long revision = onlyCard().lastChoice().revision();
        clock.advance(Duration.ofMinutes(30));
        assertThatThrownBy(() -> offers.confirmPrice(user, id, revision, true)).isInstanceOf(ApiException.class);
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("결제 인증을 기다리는 중 하위 작업을 그만두면 결제 묶음도 결과 모름으로 닫고 주문 내역을 확인하라고 한 번 안내한다")
    void stopWhileVerifyingClosesPayment() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.HANDED);

        waits.close(user.id(), subtaskId);
        // 실행이 돌고 있던 하위 작업은 실행을 멈춘 뒤 한 번 더 정리한다
        waits.close(user.id(), subtaskId);

        assertThat(handoff().handoff().outcome()).isEqualTo(HandoffOutcome.STOPPED);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(unknownNotices()).isEqualTo(1);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("결제 인증 화면을 판단하는 중 하위 작업을 그만두면 결과 모름으로 닫고, 늦은 판단이 인증을 기다리는 상태로 되돌리지 않는다")
    void stopWhileJudgingClosesPayment() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        doAnswer(call -> {
            waits.close(user.id(), subtaskId);
            return PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE);
        }).when(screens).judge(any(), any(), any(), any(), any());

        flows.view(user.id(), conversationId(), handoff().publicId(), true);

        assertThat(handoff().handoff().outcome()).isEqualTo(HandoffOutcome.STOPPED);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(unknownNotices()).isEqualTo(1);
    }


    @Test
    @DisplayName("사람이 인증을 마쳐 주문 내역을 확인하는 중 하위 작업을 그만둬도 내역 확인을 먼저 결과 모름으로 닫지 않는다")
    void stopAfterFinishKeepsLookup() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        flows.finished(handoff(), true);

        waits.close(user.id(), subtaskId);

        assertThat(handoff().handoff().outcome()).isEqualTo(HandoffOutcome.DONE);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(unknownNotices()).isZero();
    }


    long unknownNotices() {
        return purchaseMessages.findByConversationIdOrderByIdAsc(conversationId()).stream().map(ChatMessage::content)
            .filter(text -> text.endsWith("결제가 됐는지 확인하지 못했어요. 주문 내역을 확인해 주세요.")).count();
    }


    long notPaidAgainNotices() {
        return purchaseMessages.findByConversationIdOrderByIdAsc(conversationId()).stream().map(ChatMessage::content)
            .filter(text -> text.endsWith("다시 결제하지 않고 끝냈어요. 주문 내역에는 이 주문이 없었어요.")).count();
    }


    /** 인증이 만료돼 다시 준비한 주문서의 금액이 올라 사람의 확인을 기다린다. */
    private void waitForRaisedPrice() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        empty(expired());
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.PRICE);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
    }


    @Test
    @DisplayName("오른 금액 확인 카드가 살아 있으면 10분 제한과 기동 정리가 결제를 닫지 않고, 늦게 받아도 한 번 다시 제출한다")
    void keepsReopeningWhilePriceCardLives() {
        waitForRaisedPrice();
        clock.advance(Duration.ofMinutes(15));

        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).as("10분 제한").isEqualTo(PaymentPhase.REOPENING);
        sweep.sweep();
        assertThat(flow().phase()).as("기동 정리").isEqualTo(PaymentPhase.REOPENING);

        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).as("받은 직후").isEqualTo(PaymentPhase.REOPENING);
        assertThat(click(order("컵", 0, 19400, false), false)).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("다시 결제하기 전에 비서가 물었으면 답을 기다리는 동안 10분 제한과 기동 정리가 결제를 닫지 않고, 늦게 답해도 한 번 다시 제출한다")
    void keepsReopeningWhileQuestionWaits() {
        askedWhileReopening();
        clock.advance(Duration.ofMinutes(12));

        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).as("10분 제한").isEqualTo(PaymentPhase.REOPENING);
        sweep.sweep();
        assertThat(flow().phase()).as("기동 정리").isEqualTo(PaymentPhase.REOPENING);

        answered();
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).as("답한 직후").isEqualTo(PaymentPhase.REOPENING);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        assertThat(clicks).as("처음 제출과 다시 제출").hasValue(2);
    }


    @Test
    @DisplayName("비서의 질문에 곧 답했어도 묻기 전에 쓴 시간과 답한 뒤의 준비를 더해 10분이 넘을 때, 답한 때부터 세어 닫지 않고 한 번 다시 제출한다")
    void countsLimitFromAnswerNotFromReopening() {
        askedWhileReopening();
        clock.advance(Duration.ofMinutes(3));
        answered();
        clock.advance(Duration.ofMinutes(5));

        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).as("다시 열기 시작한 지 13분, 답한 지 6분").isEqualTo(PaymentPhase.REOPENING);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        assertThat(clicks).as("처음 제출과 다시 제출").hasValue(2);
    }


    @Test
    @DisplayName("비서의 질문에 답한 뒤 10분 안에 다시 제출하지 못하면 결과 모름으로 닫는다")
    void closesReopeningAfterQuestionEnds() {
        askedWhileReopening();
        clock.advance(Duration.ofMinutes(12));
        answered();
        clock.advance(Duration.ofMinutes(8));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).as("답한 지 9분").isEqualTo(PaymentPhase.REOPENING);
        clock.advance(Duration.ofMinutes(2));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).as("답한 지 11분").isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(notPaidAgainNotices()).as("사지 않겠다고 답해 다시 결제하지 않은 때도 같다").isEqualTo(1);
        assertThat(waits.unconfirmedPayment(subtaskId, Instant.EPOCH)).as("결제되지 않은 것을 확인한 결제는 이어 가는 실행에 결과를 모른다고 하지 않는다").isEmpty();
        assertThat(unknownNotices()).isZero();
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "사람이 받은 화면={0}")
    @ValueSource(strings = {"돌려줌", "열려 있음", "다른 하위 작업의 카드"})
    @DisplayName("주문이 없음을 확인한 뒤 사람이 어떤 화면이든 받았으면, 다시 결제하지 않고 닫을 때 주문이 없었다고 하지 않고 확인하지 못했다고 알린다")
    void doesNotDenyOrderAfterAnyScreenHanded(String screen) {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        clock.advance(Duration.ofMinutes(1));
        if (screen.equals("돌려줌")) {
            otherScreenReturned();
        } else {
            screenApprovals.handOffScreen(user, caller.id(), "other", HandoffNeed.LOGIN, "로그인해 주세요", null, true);
        }
        if (screen.equals("다른 하위 작업의 카드")) {
            inSubtask("PAUSED");
        }
        clock.advance(Duration.ofMinutes(12));

        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        if (!screen.equals("다른 하위 작업의 카드")) {
            assertThat(waits.unconfirmedPayment(subtaskId, Instant.EPOCH).orElseThrow()).as("이어 가는 실행의 안내").contains("다시 결제하거나 구매하지 않는다");
        }
        assertThat(unknownNotices()).isEqualTo(1);
        assertThat(notPaidAgainNotices()).isZero();
    }


    @Test
    @DisplayName("다른 하위 작업이 올린 질문은 이 결제의 10분 제한을 늘리지 않는다")
    void ignoresQuestionOfOtherSubtask() {
        askedWhileReopening();
        // 물은 실행을 다른 하위 작업의 것으로 옮긴다
        inSubtask("PAUSED");
        clock.advance(Duration.ofMinutes(12));

        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("결제를 보내고 결과를 확인하는 중이면 질문이 열려 있어도 10분 제한이 그대로 닫고, 결제 여부를 모른다고 알린다")
    void questionDoesNotExtendResultLookup() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        expired();
        jdbc.update("update agent_execution set ask_text = '{}', asked_at = ?, status = 'SUCCEEDED' where id = ?", Timestamp.from(clock.instant()), caller.id());
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        clock.advance(Duration.ofMinutes(11));

        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(unknownNotices()).isEqualTo(1);
        assertThat(notPaidAgainNotices()).isZero();
    }


    @Test
    @DisplayName("비서의 질문이 남아 있어도 선택의 기한이 지났으면 기다리지 않고 닫고, 주문이 없었다고 알린다")
    void closesReopeningWhenQuestionCannotContinue() {
        askedWhileReopening();
        clock.advance(Duration.ofMinutes(31));

        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(notPaidAgainNotices()).as("결제되지 않은 것을 확인했다").isEqualTo(1);
        assertThat(unknownNotices()).isZero();
    }


    @Test
    @DisplayName("오른 금액을 받은 뒤 10분 안에 다시 제출하지 못하면 결과 모름으로 닫고, 결제가 됐는지 확인하지 못했다고 알린다")
    void closesReopeningAfterAcceptedPriceTimesOut() {
        waitForRaisedPrice();
        clock.advance(Duration.ofMinutes(15));
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();
        clock.advance(Duration.ofMinutes(9));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);

        clock.advance(Duration.ofMinutes(2));
        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        assertThat(clicks).hasValue(1);
        assertThat(unknownNotices()).as("오르기 전 금액으로 읽은 내역은 버렸다").isEqualTo(1);
        assertThat(notPaidAgainNotices()).isZero();
    }


    @Test
    @DisplayName("오른 금액 확인 카드의 기한이 지났으면 10분 제한이 결과 모름으로 닫는다")
    void closesReopeningAfterPriceCardExpires() {
        waitForRaisedPrice();
        clock.advance(Duration.ofMinutes(31));

        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("오른 금액 확인 카드가 남아 있어도 하위 작업을 그만뒀으면 기다리지 않고 10분 제한이 닫는다")
    void closesReopeningOfStoppedSubtask() {
        waitForRaisedPrice();
        jdbc.update("update delegated_subtask set status = 'STOPPED' where id = ?", subtaskId);
        clock.advance(Duration.ofMinutes(11));

        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("인증이 만료되고 브라우저를 다시 켠 뒤 다시 준비한 주문서의 금액이 올라도 확인하는 동안 브라우저를 끄지 않고, 일을 그만두면 기다리지 않는다")
    void holdsRestartedBrowserWhileRaisedPriceWaits() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        empty(expired());
        clock.advance(Duration.ofMinutes(1));
        now = clock.instant();
        assertThat(demand.waiting(user.id(), now)).as("비서가 다시 준비하는 중").isFalse();
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        assertThat(onlyCard().lastChoice().stage()).isEqualTo(ChoiceStage.PRICE);

        assertThat(demand.waiting(user.id(), now)).as("오른 금액을 확인받는 중").isTrue();

        jdbc.update("update delegated_subtask set status = 'STOPPED' where id = ?", subtaskId);
        assertThat(demand.waiting(user.id(), now)).as("그만둔 일").isFalse();
    }


    @Test
    @DisplayName("오른 금액을 거절하면 하위 작업을 다시 시도하지 않고, 다시 준비하던 결제는 10분 제한이 닫는다")
    void declinedPriceStopsRetry() {
        waitForRaisedPrice();
        assertThat(waits.noRetryReason(subtaskId, Instant.EPOCH)).as("답하기 전").isEmpty();

        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), false);

        assertThat(waits.noRetryReason(subtaskId, Instant.EPOCH)).hasValueSatisfying(reason -> assertThat(reason).contains("거절"));
        clock.advance(Duration.ofMinutes(11));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("처음 제출하기 전에 오른 금액을 거절해도 하위 작업을 다시 시도하지 않고, 받으면 다시 시도할 수 있다")
    void declinedFirstPriceStopsRetry() {
        choose(0);
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), true);
        nextRun();
        assertThat(waits.noRetryReason(subtaskId, Instant.EPOCH)).as("받은 금액").isEmpty();
        assertThat(click(order("컵", 0, 19500, false), false)).isFalse();

        offers.confirmPrice(user, id, onlyCard().lastChoice().revision(), false);

        assertThat(waits.noRetryReason(subtaskId, Instant.EPOCH)).isPresent();
        assertThat(clicks).hasValue(0);
    }


    AgentExecution withChoice(String scope) {
        jdbc.update("update agent_execution set last_choice = true, purchase_registered = true where hermes_session_id = ?", session);
        var caller = owners.resolve(profile, session, session);
        jdbc.update("update delegated_subtask set purchase_question_id = ?, purchase_scope = ?, status = 'RUNNING' where id = ?",
            caller.questionMessageId(), scope, subtaskId);
        return caller;
    }


    private record ToldCard(Object offerId, Object revision) {
    }


    static JsonNode cupListing() {
        return JSON.readTree("""
            {"candidates":[{"id":"cup","title":"컵","store":"가게","url":"https://example.com/cup","priceKrw":18900,"available":true,"options":[]}]}
            """);
    }


    UUID openChoice(AgentExecution caller) {
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        return onlyCard().offerId();
    }


    ObjectNode preview(UUID id, long revision) {
        var view = offers.preview(user, id, revision, CUP);
        assertThat(view.lastChoice().loading()).isTrue();
        // 정리 중인 결제가 있으면 그 이어 갈 글이 앞에 온다
        String input = waits.of(subtaskId, Instant.EPOCH).inputs().stream().filter(line -> line.contains("lookupId")).findFirst().orElseThrow();
        var data = JSON.readTree(input.substring(input.indexOf('{'), input.lastIndexOf('}') + 1));
        var report = JSON.createObjectNode().put("offerId", id.toString()).put("lookupId", data.path("lookupId").asString())
            .put("revision", view.lastChoice().revision().longValue()).put("shippingKrw", 0).put("discountKrw", 0)
            .put("orderSubtotalKrw", 18900).put("orderTotalKrw", 18900).put("destination", "집").put("quantity", 1)
            .put("pointsSupported", true).put("balanceKrw", 20000).put("usableKrw", 18900).put("cardsSupported", true).put("ready", true)
            .put("orderSheet", true);
        report.putArray("options");
        report.putArray("cards").add(JSON.createObjectNode().put("issuer", "가족카드").put("lastFour", "1234"));
        report.putArray("combinations").addObject().put("pointsKrw", 0).put("discountKrw", 0).put("orderTotalKrw", 18900);
        report.withArray("combinations").addObject().put("discountKrw", 0).put("orderTotalKrw", 18900);
        return report;
    }


    /** 구매 단계 기록에 남은 그 사이트의 단계다. 없으면 빈 글이다. */
    String reached(String site) {
        return jdbc.queryForList("select stage from user_purchase_reach where user_id = ? and site = ?", String.class, user.id(), site).stream()
            .findFirst().orElse("");
    }


    OfferView onlyCard() {
        var found = offers.list(user, conversationId()).stream().filter(card -> id == null || id.equals(card.offerId())).toList();
        assertThat(found).hasSize(1);
        return found.getFirst();
    }


    Long conversationId() {
        return jdbc.queryForObject("select distinct conversation_id from agent_execution where hermes_session_id = ?", Long.class, session);
    }


    private Long inSubtask(String status) {
        Timestamp at = Timestamp.from(clock.instant());
        String key = "offer-subtask-" + UUID.randomUUID();
        Long conversation = conversationId();
        Long agent = jdbc.queryForObject("select agent_id from agent_execution where hermes_session_id = ?", Long.class, session);
        jdbc.update("insert into delegated_subtask (work_id, seq, create_key, user_id, conversation_id, agent_id, name_text, task_text,"
            + " depends_on, status, queued_at, paused_at, runtime_session_id, correlation_session_id, created_at, updated_at)"
            + " values (0, 0, ?, ?, ?, ?, '구매', '구매 진행', '[]', ?, ?, ?, ?, ?, ?, ?)",
            key, user.id(), conversation, agent, status, at, at, session, session, at, at);
        Long id = jdbc.queryForObject("select id from delegated_subtask where create_key = ?", Long.class, key);
        jdbc.update("update delegated_subtask set work_id = ? where id = ?", id, id);
        jdbc.update("update agent_execution set subtask_id = ?, delegation_key = ? where hermes_session_id = ?", id, "delegation-" + id,
            session);
        attachExecution(id, session);
        return id;
    }


    private void attachExecution(Long id, String executionSession) {
        Long execution = jdbc.queryForObject("select id from agent_execution where hermes_session_id = ?", Long.class, executionSession);
        jdbc.update("update delegated_subtask set current_execution_id = ? where id = ?", execution, id);
    }

}
