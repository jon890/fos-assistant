package com.bifos.assistant.connector.approval.application;

import java.sql.Timestamp;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import org.springframework.test.util.ReflectionTestUtils;
import com.bifos.assistant.worklog.infra.WorkLogRepository;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.connector.action.application.ConnectorBrowserKeptTabs;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionClaims;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionClaimInput;
import com.bifos.assistant.connector.approval.application.dto.ReloggedResume;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.dto.HandoffView;
import com.bifos.assistant.connector.handoff.application.EndedWaitHandoffSweep;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.application.dto.ConnectorErrorDetail;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 주문서 준비({@code CHECKOUT})가 금융 준비·승인·claim 틀을 지나며 결제 직전에 금액을 확인하고, 결과에 따라 결제나 탭 확인을 넘기는지
 * 공개 진입점(정책 판정과 승인 API)으로 본다(spec REQ10~REQ12, ADR-20261113 / purchase-checkout).
 *
 * <p>대역 토스 플러그인의 연결 상태(보호 지원 확인)는 그대로 쓰고, 카탈로그는 실행 도구를 {@code PURCHASE}/{@code CHECKOUT} 으로
 * 바꾼 선언으로 읽는다. 준비와 채우기 응답은 이 검사가 정한다. 채우기 대역은 실제 claim 서비스를 부른 뒤 결과를 돌려준다.
 */
class CheckoutApprovalTest extends FinancialConnectorTestBase {
    @Autowired
    ConnectorWorkLogs workLogs;
    @Autowired
    WorkLogRepository workLogRows;
    static final String PREPARE_TOOL = "mcp__tossinvest__prepare_trade";
    static final String TAB = "TAB0123456789";
    /** 결제 넘기기 맥락을 받는다고 바꿔 선언하는 읽기 도구다. */
    static final String ORDER_CHECK = "list_orders";
    @Autowired
    ConnectorPolicyService publicPolicy;
    @Autowired
    ConnectorActionService publicApproval;
    @Autowired
    ConnectorCatalogCache cache;
    @Autowired
    ConnectorExecutionClaims claims;
    @Autowired
    ConnectorHandoffs handoffs;
    @Autowired
    ConnectorFinancialSummaries summaries;
    @Autowired
    ConnectorApprovalResume resumes;
    @Autowired
    ConnectorActionResultSource results;
    @Autowired
    ConnectorBrowserKeptTabs keptTabs;
    @Autowired
    UserBrowserRepository browserRows;
    @Autowired
    PurchaseTabGrants grants;
    @Autowired
    TrackingBackgroundTasks tasks;
    @Autowired
    ConnectorHandoffRepository handoffRows;
    @Autowired
    EndedWaitHandoffSweep endedSweep;

    JsonNode base;
    long expected;
    /** 채우기 대역이 할 일이다. 실행 원문을 받아 결과를 돌려준다. */
    Function<ConnectorApprovedExecution, CallResult> fill;
    final AtomicInteger fills = new AtomicInteger();

    /** 다음 카탈로그 읽기 때 한 번 할 일이다. 이어 가기의 잠금 밖 검사와 잠금 사이에 다른 호출을 끼운다. */
    volatile Runnable onCatalog;
    @Autowired
    ChatMessageRepository chatMessages;
    /** 선언이 구매 탭 허락(navigation)을 갖는가. 나눈 흐름의 검사만 켠다. */
    private volatile boolean navigation;


    @BeforeEach
    void checkoutCatalog() throws Exception {
        linkPurchaseQuestion(session, false);
        base = JSON.readTree(Files.readString(Path.of("../test/resources/checkout-snapshot-v1.json"))).get("cases").get(0);
        expected = base.get("executionArgs").get("expectedTotalKrw").longValue();
        onCatalog = null;
        doAnswer(invocation -> {
            Runnable hook = onCatalog;
            onCatalog = null;
            if (hook != null) {
                hook.run();
            }
            return client.readCatalog().stream().map(this::checkout).toList();
        }).when(hermes).readCatalog();
        doAnswer(invocation -> {
            ObjectNode prepared = JSON.createObjectNode().put("v", 1);
            prepared.set("executionArgs", base.get("executionArgs"));
            prepared.set("summary", base.get("summary"));
            return CallResult.success(prepared);
        }).when(hermes).prepare(anyString(), anyString(), anyString(), anyString());
        doAnswer(invocation -> {
            fills.incrementAndGet();
            sent = invocation.getArgument(3);
            return fill.apply(sent);
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        resetCache();
    }


    @AfterEach
    void forgetCatalog() {
        try {
            idle();
        } finally {
            resetCache();
        }
    }


    @AfterEach
    void forgetSubtasks() {
        // 하위 작업에 묶인 채 도는 실행이 남으면 뒤에 도는 하위 작업 테스트의 정리가 끝나지 않는다
        jdbc.update("update agent_execution set subtask_id = null, delegation_key = null where user_id = ?", user.id());
        jdbc.update("delete from delegated_subtask where user_id = ?", user.id());
    }


    @Test
    @DisplayName("주문서 준비는 상품과 예상 합계를 담은 PURCHASE 승인 카드를 만들고 승인 전에는 실행하지 않는다")
    void preparesPurchaseCard() {
        var answer = prepare(UUID.randomUUID().toString());
        assertThat(answer.actionId()).isNotNull();
        var action = action(answer);
        assertThat(action.status()).isEqualTo(ActionStatus.PENDING);
        assertThat(action.risk()).isEqualTo(ToolRisk.PURCHASE);
        var card = summaries.checkoutOf(user, answer.actionId()).orElseThrow();
        assertThat(card.available()).isTrue();
        assertThat(card.expectedTotalKrw()).isEqualTo(expected);
        assertThat(fills.get()).isZero();
        assertThat(claims()).isZero();
        assertThat(summaries.summaryOf(user, answer.actionId())).as("토스 금융 요약은 붙지 않는다").isEmpty();
    }


    @Test
    @DisplayName("이전 주문의 실행 원문을 읽을 수 없어도 새 카드에서 승인하면 주문서를 채우고 결제를 넘긴다")
    void earlierCheckoutDoesNotBlockNewApproval() {
        var first = prepare(UUID.randomUUID().toString());
        fill = claimThen(sheet(expected));
        assertThat(publicApproval.approve(user, first.actionId(), null, false).status()).isEqualTo(ActionStatus.SUCCEEDED);
        // 이미 끝난 주문의 실행 원문을 읽지 못하는 경우다.
        jdbc.update("update connector_action_execution set execution_args_json = 'x' where action_id = ?", action(first).id());

        var second = prepareOther();
        assertThat(action(second).status()).isEqualTo(ActionStatus.PENDING);
        fill = claimThen(sheet(expected));
        assertThat(publicApproval.approve(user, second.actionId(), null, false).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(onlyHandoff(second).need()).isEqualTo(HandoffNeed.PAYMENT);
    }


    @Test
    @DisplayName("주문서의 최종 금액이 예상 합계와 같으면 SUCCEEDED 와 결제 넘기기를 적고 카드에 두 금액을 보인다")
    void sameAmountHandsOffPayment() {
        var answer = prepare(UUID.randomUUID().toString());
        fill = claimThen(sheet(expected));
        var approved = publicApproval.approve(user, answer.actionId(), null, false);
        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        HandoffView card = onlyHandoff(answer);
        assertThat(card.need()).isEqualTo(HandoffNeed.PAYMENT);
        assertThat(card.tab()).isEqualTo(TAB);
        assertThat(card.finalAmountKrw()).isEqualTo(expected);
        assertThat(card.expectedTotalKrw()).isEqualTo(expected);
        assertThat(jdbc.queryForObject("select count(*) from notification where user_id = ? and kind = ?", Long.class, user.id(),
            NotificationKind.HANDOFF_REQUESTED.name())).isEqualTo(1L);
        // 같은 승인으로 다시 채우지 않는다.
        assertThatThrownBy(() -> publicApproval.approve(user, answer.actionId(), null, false))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        assertThat(fills.get()).isEqualTo(1);
        assertThatThrownBy(() -> claim(sent)).as("같은 ticket 은 다시 소비하지 않는다").isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("최종 금액이 작으면 결제를 넘기고, 1원이라도 크면 넘기지 않고 FAILED(purchase_amount_changed)로 두 금액을 남긴다")
    void largerFinalAmountStops() {
        var lower = prepare(UUID.randomUUID().toString());
        fill = claimThen(sheet(expected - 500));
        assertThat(publicApproval.approve(user, lower.actionId(), null, false).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(onlyHandoff(lower).finalAmountKrw()).isEqualTo(expected - 500);

        var higher = prepareOther();
        fill = claimThen(sheet(expected + 1));
        assertThat(publicApproval.approve(user, higher.actionId(), null, false).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(action(higher).errorCode()).isEqualTo(ConnectorCheckoutOutcome.AMOUNT_CHANGED);
        var detail = ConnectorErrorDetail.fromStored(action(higher).resultText()).orElseThrow();
        assertThat(detail.details()).containsEntry("final_amount_krw", expected + 1).containsEntry("expected_total_krw", expected);
        assertThat(action(higher).handoff()).isNull();
    }


    @Test
    @DisplayName("구매하기 뒤 결과를 모르면 다시 보내지 않고 UNKNOWN 과 탭 확인을 넘기며 같은 의도의 새 준비를 막는다")
    void unknownResultHandsOffTabCheck() {
        String toolCallId = UUID.randomUUID().toString();
        var answer = prepare(toolCallId);
        fill = claimThen(execution -> CallResult.success(JSON.createObjectNode().put("status", "UNKNOWN").put("tab", TAB)));
        assertThat(publicApproval.approve(user, answer.actionId(), null, false).status()).isEqualTo(ActionStatus.UNKNOWN);
        var card = onlyHandoff(answer);
        assertThat(card.need()).isEqualTo(HandoffNeed.TAB_CHECK);
        assertThat(card.tab()).isEqualTo(TAB);
        assertThat(card.finalAmountKrw()).isNull();
        assertThat(fills.get()).isEqualTo(1);
        var again = prepare(UUID.randomUUID().toString());
        assertThat(again.actionId()).isNull();
        assertThat(again.message()).isEqualTo(ConnectorFinancialIntake.INTENT_BUSY_MESSAGE.text());
    }


    @Test
    @DisplayName("claim 뒤 응답을 잃으면 UNKNOWN 과 탭 없는 탭 확인이고, claim 전이면 FAILED 이고 넘기지 않는다")
    void lostResponse() {
        var consumed = prepare(UUID.randomUUID().toString());
        fill = execution -> {
            claim(execution);
            throw new IllegalStateException("응답을 잃었다");
        };
        assertThat(publicApproval.approve(user, consumed.actionId(), null, false).status()).isEqualTo(ActionStatus.UNKNOWN);
        var card = onlyHandoff(consumed);
        assertThat(card.need()).isEqualTo(HandoffNeed.TAB_CHECK);
        assertThat(card.tab()).isNull();

        var unsent = prepareOther();
        fill = execution -> {
            throw new IllegalStateException("응답을 잃었다");
        };
        assertThat(publicApproval.approve(user, unsent.actionId(), null, false).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(action(unsent).handoff()).isNull();
    }


    @Test
    @DisplayName("구매하기 전에 사람이 해야 하는 화면을 만나면 FAILED 와 그 단계의 넘기기다. 결제나 탭 확인은 플러그인이 낼 수 없다")
    void humanActionBeforeClaim() {
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(human("login"));
        assertThat(publicApproval.approve(user, answer.actionId(), null, false).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(action(answer).errorCode()).isEqualTo(ConnectorCheckoutOutcome.HUMAN_ACTION);
        assertThat(onlyHandoff(answer).need()).isEqualTo(HandoffNeed.LOGIN);

        var forged = prepareOther();
        fill = execution -> CallResult.success(human("payment"));
        assertThat(publicApproval.approve(user, forged.actionId(), null, false).status())
            .as("claim 없이 온 모르는 성공은 결과를 모르는 것으로 둔다").isEqualTo(ActionStatus.UNKNOWN);
        assertThat(action(forged).handoff().need()).isEqualTo(HandoffNeed.TAB_CHECK);
    }


    @Test
    @DisplayName("구매하기 전에 이어 갈 단계와 함께 멈추면 승인을 끝내지 않고 사람 기다림이며 쓰지 않은 ticket 을 거둔다")
    void resumableStopWaits() {
        Instant started = browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        assertThat(publicApproval.approve(user, answer.actionId(), null, false).status()).isEqualTo(ActionStatus.WAITING);
        // 쓸 수 있는 저장한 로그인이 없어 요청 밖 작업이 미룬 알림과 자동 turn 을 낸다
        idle();
        var action = action(answer);
        assertThat(action.waiting().since()).isEqualTo(clock.instant());
        assertThat(action.waiting().step()).isEqualTo("product");
        assertThat(action.expiresAt()).isEqualTo(clock.instant().plus(ConnectorCheckoutOutcome.WAITING_LIFE));
        assertThat(onlyHandoff(answer).need()).isEqualTo(HandoffNeed.LOGIN);
        assertThat(jdbc.queryForObject("select count(*) from connector_action_execution where action_id = ? and ticket_id is null",
            Long.class, action.id())).isEqualTo(1L);
        assertThat(keptTabs.kept(user.id(), TAB, started)).as("살아 있는 표식의 탭은 닫지 않는다").isTrue();
        // 멈춤은 자동 turn 으로 모델에게 가고, 이어 가기 도구를 부르라는 안내가 붙는다
        var delivered = awaitUndelivered(action.conversationId());
        // 같은 곳이 또 실패하면 그때의 상태와 전달 표시를 남긴다
        var row = jdbc.queryForList("select status, result_delivered_at from connector_action where id = ?", action.id());
        assertThat(delivered).as("승인 줄 %s", row).singleElement().satisfies(result -> assertThat(result.input())
            .contains("상태: WAITING").contains("approval_resume"));
        // 같은 상품의 새 준비는 기다리는 동안 막는다
        assertThat(prepare(UUID.randomUUID().toString()).actionId()).isNull();
    }


    @Test
    @DisplayName("사람이 넘기기 카드의 「다 했어요」 로 닫은 뒤의 이어 가기는 새 ticket 과 남긴 탭으로 한 번 더 실행해 주문서까지 가고 claim 은 한 번이다")
    void resumeAfterHumanTurnFillsOnce() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, answer.actionId(), null, false);
        String firstTicket = sent.ticket();
        Long conversation = action(answer).conversationId();
        assertThat(resumes.resume(user, conversation)).as("사람이 아직 카드를 닫지 않았다").isEqualTo(ConnectorApprovalResume.NOT_YET);
        assertThat(fills.get()).isEqualTo(1);

        handoffs.close(action(answer), false, HandoffOutcome.DONE);
        assertThat(resumes.resume(user, conversation + 1_000_000)).as("다른 대화는 고르지 않는다").isEqualTo(ConnectorApprovalResume.NONE);
        fill = claimThen(sheet(expected));
        String text = resumes.resume(user, conversation);

        assertThat(fills.get()).isEqualTo(2);
        assertThat(sent.resume()).isEqualTo(new ConnectorApprovedExecution.Resume(TAB, "product"));
        assertThat(sent.ticket()).isNotEqualTo(firstTicket);
        var done = action(answer);
        assertThat(done.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(done.waiting().resumedAt()).isNotNull();
        assertThat(done.resultDeliveredAt()).as("결과는 도구의 답으로 가고 자동 turn 으로 다시 전하지 않는다").isNotNull();
        assertThat(text).contains("상태: SUCCEEDED");
        assertThat(onlyHandoff(answer).need()).isEqualTo(HandoffNeed.PAYMENT);
        assertThat(claims()).isEqualTo(1L);
        assertThat(resumes.resume(user, conversation)).as("멈출 때마다 한 번이다").isEqualTo(ConnectorApprovalResume.NONE);
    }


    @Test
    @DisplayName("로그인에서 멈추면 넘기기 알림을 다시 로그인 뒤로 미루고, 쓸 수 있는 저장한 로그인이 없으면 바로 낸다")
    void loginStopDefersAnnouncement() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));

        assertThat(publicApproval.approve(user, answer.actionId(), null, false).status()).isEqualTo(ActionStatus.WAITING);
        idle();

        assertThat(handoffNotifications()).as("미룬 알림을 한 번만 낸다").isEqualTo(1L);
        assertThat(onlyHandoff(answer).need()).isEqualTo(HandoffNeed.LOGIN);
        assertThat(action(answer).status()).isEqualTo(ActionStatus.WAITING);
        assertThat(results.undelivered(action(answer).conversationId())).as("카드로 넘기며 기다림을 자동 turn 으로 전한다").hasSize(1);

        // 다시 로그인하는 동안의 모습이다. 전한 것으로 두어 다른 turn 이 끝나도 자동 turn 이 기다림을 전하지 않는다
        jdbc.update("update connector_action set result_delivered_at = ? where id = ?", Timestamp.from(clock.instant()), action(answer).id());
        assertThat(results.undelivered(action(answer).conversationId())).isEmpty();
        handoffs.announceCheckout(action(answer), false);
        assertThat(results.undelivered(action(answer).conversationId())).as("도구가 이미 전한 줄은 다시 전하지 않는다").isEmpty();
        handoffs.announceCheckout(action(answer), true);
        assertThat(results.undelivered(action(answer).conversationId())).hasSize(1);
    }


    @Test
    @DisplayName("다시 로그인하는 사이 일정이 끝낸 기다림은 끝낸 결과를 다시 자동 turn 으로 전할 수 있다")
    void endedDuringReloginIsRedelivered() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, answer.actionId(), null, false);
        idle();
        // 다시 로그인하는 동안 전한 것으로 둔 줄을 일정이 수명 끝으로 끝낸다
        jdbc.update("update connector_action set result_delivered_at = ? where id = ?", Timestamp.from(clock.instant()), action(answer).id());
        clock.set(clock.instant().plus(ConnectorCheckoutOutcome.WAITING_LIFE));
        assertThat(resumes.endStale(clock.instant())).isEqualTo(1);
        assertThat(results.undelivered(action(answer).conversationId())).isEmpty();

        handoffs.redeliverEnded(action(answer));

        assertThat(results.undelivered(action(answer).conversationId())).singleElement()
            .satisfies(result -> assertThat(result.input()).contains(ConnectorCheckoutOutcome.RESUME_ENDED));
        assertThat(action(answer).handoff().closedAt()).isNotNull();
    }


    @Test
    @DisplayName("기동 뒤 점검은 기동 전에 적혀 알림이 없는 로그인 넘기기에만 한 번 알리고, 그사이 끝난 주문서 기다림은 결과만 전한다")
    void missedAnnouncementOnlyOnce() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, answer.actionId(), null, false);
        idle();
        var waiting = action(answer);
        assertThat(handoffs.announceMissed(waiting)).as("이미 알렸으면 내지 않는다").isFalse();
        assertThat(handoffNotifications()).isEqualTo(1L);

        // 다시 로그인하며 알림을 미룬 채 Control Plane 이 다시 뜬 경우다
        jdbc.update("delete from notification where user_id = ?", user.id());
        assertThat(handoffRows.findOpenBefore(HandoffNeed.LOGIN, waiting.handoff().at()))
            .as("기동 뒤에 적힌 넘기기는 보지 않는다").noneMatch(found -> found.publicId().equals(answer.actionId()));
        assertThat(handoffRows.findOpenBefore(HandoffNeed.LOGIN, clock.instant().plusSeconds(1)))
            .anyMatch(found -> found.publicId().equals(answer.actionId()));
        assertThat(handoffs.announceMissed(waiting)).isTrue();
        assertThat(handoffs.announceMissed(waiting)).isFalse();
        assertThat(handoffNotifications()).isEqualTo(1L);

        // 같은 승인이 이어 가다 다시 로그인에서 멈췄다. 앞선 넘기기의 알림은 지금 넘기기의 알림으로 세지 않는다
        clock.set(clock.instant().plusSeconds(60));
        jdbc.update("update connector_action set handoff_at = ? where id = ?", Timestamp.from(clock.instant()), waiting.id());
        assertThat(handoffs.announceMissed(action(answer))).isTrue();
        assertThat(handoffNotifications()).isEqualTo(2L);

        // 재기동 뒤 일정이 점검보다 먼저 수명이 다한 기다림을 끝냈다. 로그인 알림 없이 끝낸 결과를 전한다
        jdbc.update("delete from notification where user_id = ?", user.id());
        jdbc.update("update connector_action set result_delivered_at = ? where id = ?", Timestamp.from(clock.instant()), waiting.id());
        clock.set(clock.instant().plus(ConnectorCheckoutOutcome.WAITING_LIFE));
        assertThat(resumes.endStale(clock.instant())).isEqualTo(1);
        assertThat(handoffs.announceMissed(action(answer))).isTrue();
        assertThat(handoffNotifications()).as("끝난 승인에는 로그인 알림을 내지 않는다").isZero();
        assertThat(results.undelivered(waiting.conversationId())).singleElement()
            .satisfies(result -> assertThat(result.input()).contains(ConnectorCheckoutOutcome.RESUME_ENDED));
        assertThat(action(answer).handoff().outcome()).as("넘기기를 닫아 다음 기동에서 다시 고르지 않는다").isEqualTo(HandoffOutcome.UNAVAILABLE);
        assertThat(handoffRows.findOpenBefore(HandoffNeed.LOGIN, clock.instant().plusSeconds(1)))
            .noneMatch(found -> found.publicId().equals(answer.actionId()));
    }


    @Test
    @DisplayName("다시 로그인을 마친 기다림은 로그인 넘기기를 RELOGGED 로 닫고 같은 승인으로 이어 가 결제를 넘기며 결과는 자동 turn 으로 간다")
    void reloggedResumeFillsOnce() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, answer.actionId(), null, false);
        idle();
        String firstTicket = sent.ticket();
        fill = claimThen(sheet(expected));

        assertThat(resumes.resumeRelogged(user.id(), answer.actionId())).isEqualTo(ReloggedResume.STARTED);

        assertThat(fills.get()).isEqualTo(2);
        assertThat(sent.resume()).isEqualTo(new ConnectorApprovedExecution.Resume(TAB, "product"));
        assertThat(sent.ticket()).isNotEqualTo(firstTicket);
        var done = action(answer);
        assertThat(done.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(done.handoff().need()).isEqualTo(HandoffNeed.PAYMENT);
        assertThat(jdbc.queryForObject("select count(*) from notification where user_id = ? and kind = ? and read_at is null", Long.class,
            user.id(), NotificationKind.HANDOFF_REQUESTED.name())).as("로그인 알림은 읽음이 되고 결제 알림만 남는다").isEqualTo(1L);
        assertThat(results.undelivered(done.conversationId())).as("기다리는 도구가 없어 결과를 자동 turn 으로 전한다")
            .singleElement().satisfies(result -> assertThat(result.input()).contains("상태: SUCCEEDED"));
        assertThat(claims()).isEqualTo(1L);
        assertThat(resumes.resumeRelogged(user.id(), answer.actionId())).as("멈출 때마다 한 번이다")
            .isEqualTo(ReloggedResume.KEPT);
    }


    @Test
    @DisplayName("그만둔 하위 작업의 기다림은 다시 로그인을 마쳐도 같은 승인으로 이어 가지 않는다")
    void reloggedResumeSkipsStoppedSubtask() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, answer.actionId(), null, false);
        idle();
        inStoppedSubtask(action(answer));
        fill = claimThen(sheet(expected));

        try {
            assertThat(resumes.resumeRelogged(user.id(), answer.actionId())).isEqualTo(ReloggedResume.KEPT);

            assertThat(action(answer).status()).isEqualTo(ActionStatus.WAITING);
            assertThat(fills.get()).as("주문서 채우기를 다시 보내지 않는다").isEqualTo(1);
        } finally {
            jdbc.update("delete from delegated_subtask");
        }
    }


    @Test
    @DisplayName("그만둔 하위 작업이 남긴 구매 승인은 사람이 눌러도 실행하지 않고 task_stopped 로 끝낸다")
    void approvalOfStoppedSubtaskIsRefused() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        inStoppedSubtask(action(answer));

        try {
            publicApproval.approve(user, answer.actionId(), null, false);

            var refused = action(answer);
            assertThat(refused.status()).isEqualTo(ActionStatus.REJECTED);
            assertThat(refused.errorCode()).isEqualTo(ConnectorAction.TASK_STOPPED);
            assertThat(fills.get()).isZero();
        } finally {
            jdbc.update("delete from delegated_subtask");
        }
    }


    /** 그 승인 줄을 만든 실행을 그만둔 하위 작업의 실행으로 만든다. */
    private void inStoppedSubtask(ConnectorAction action) {
        Timestamp now = Timestamp.from(clock.instant());
        String key = "stopped-" + UUID.randomUUID();
        jdbc.update("insert into delegated_subtask (work_id, seq, create_key, user_id, conversation_id, agent_id, name_text, task_text,"
            + " depends_on, status, queued_at, runtime_session_id, correlation_session_id, created_at, updated_at)"
            + " values (0, 0, ?, ?, ?, 0, '이름', '지시', '[]', 'STOPPED', ?, 's', 's', ?, ?)",
            key, action.userId(), action.conversationId() == null ? 0L : action.conversationId(), now, now, now);
        Long subtaskId = jdbc.queryForObject("select id from delegated_subtask where create_key = ?", Long.class, key);
        assertThat(jdbc.update("update agent_execution set subtask_id = ? where id = ?", subtaskId, action.originExecutionId())).isEqualTo(1);
    }


    @Test
    @DisplayName("다시 로그인을 마쳤어도 사람이 이미 넘기기를 닫았거나 브라우저를 쥐고 있으면 이어 가지 않는다")
    void reloggedResumeNeedsOpenLoginHandoff() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, answer.actionId(), null, false);
        idle();
        jdbc.update("update user_browser set human_held_at = ? where user_id = ?", Timestamp.from(clock.instant()), user.id());

        assertThat(resumes.resumeRelogged(user.id(), answer.actionId())).isEqualTo(ReloggedResume.KEPT);
        assertThat(action(answer).status()).isEqualTo(ActionStatus.WAITING);

        jdbc.update("update user_browser set human_held_at = null where user_id = ?", user.id());
        handoffs.close(action(answer), false, HandoffOutcome.DONE);
        assertThat(resumes.resumeRelogged(user.id(), answer.actionId())).isEqualTo(ReloggedResume.KEPT);
        assertThat(resumes.resumeRelogged(user.id() + 1_000_000, answer.actionId())).as("남의 줄은 이어 가지 않는다")
            .isEqualTo(ReloggedResume.KEPT);
        assertThat(fills.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("다시 로그인을 마쳤을 때 수명이 다했으면 이어 가지 않고 끝내며, 앞서 전한 기다림이어도 끝낸 결과를 자동 turn 으로 전한다")
    void reloggedResumeEndsExpired() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, answer.actionId(), null, false);
        idle();
        assertThat(workLogResult(answer.actionId())).as("로그인에서 멈춘 기다림은 아직 결과를 채우지 않는다").isNull();
        // 이어 가기 도구가 기다림을 결과로 이미 전한 줄이다
        jdbc.update("update connector_action set result_delivered_at = ? where id = ?", Timestamp.from(clock.instant()), action(answer).id());
        clock.set(clock.instant().plus(ConnectorCheckoutOutcome.WAITING_LIFE));

        assertThat(resumes.resumeRelogged(user.id(), answer.actionId())).isEqualTo(ReloggedResume.ENDED);

        var ended = action(answer);
        assertThat(ended.status()).isEqualTo(ActionStatus.FAILED);
        assertThat(ended.errorCode()).isEqualTo(ConnectorCheckoutOutcome.RESUME_ENDED);
        assertThat(ended.resultDeliveredAt()).isNull();
        assertThat(results.undelivered(ended.conversationId())).singleElement()
            .satisfies(result -> assertThat(result.input()).contains(ConnectorCheckoutOutcome.RESUME_ENDED));
        assertThat(fills.get()).isEqualTo(1);
        assertThat(ended.handoff().outcome()).as("넘기기를 닫아 다음 기동 점검이 다시 고르지 않는다").isEqualTo(HandoffOutcome.UNAVAILABLE);
        assertThat(workLogResult(answer.actionId())).as("끝낸 기다림의 작업 기록도 실패로 채운다").isEqualTo("FAILED");
    }


    @Test
    @DisplayName("구매 승인의 작업 기록을 남기지 못하면 주문서를 채우지 않고 카드를 기다리는 채로 둔다")
    void purchaseFailsClosedWithoutWorkLog() {
        browserRunning();
        int filled = fills.get();
        var refused = prepare(UUID.randomUUID().toString());
        Object writer = ReflectionTestUtils.getField(workLogs, "writer");
        OwnedTextCipher broken = mock(OwnedTextCipher.class);
        when(broken.enabled()).thenReturn(true);
        when(broken.seal(any(), anyString(), anyString())).thenThrow(new IllegalStateException("data key"));
        ReflectionTestUtils.setField(workLogs, "writer", new WorkLogWriter(workLogRows, broken, clock));
        try {
            assertThatThrownBy(() -> publicApproval.approve(user, refused.actionId(), null, false))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONNECTOR_UNAVAILABLE));
        } finally {
            ReflectionTestUtils.setField(workLogs, "writer", writer);
        }
        assertThat(action(refused).status()).isEqualTo(ActionStatus.PENDING);
        assertThat(fills.get()).as("기록하지 못한 구매는 주문서를 채우지 않는다").isEqualTo(filled);
    }


    private String workLogResult(UUID actionId) {
        return jdbc.queryForObject("select result from work_log where source_key = ?", String.class, "connector-card:" + actionId);
    }


    @Test
    @DisplayName("이어 가다 다시 멈추면 다시 사람 기다림이고 처음 멈춘 때부터의 수명은 늘지 않는다")
    void stopAgainKeepsLifetime() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, answer.actionId(), null, false);
        Instant first = action(answer).waiting().since();
        Instant end = action(answer).expiresAt();
        Long conversation = action(answer).conversationId();
        handoffs.close(action(answer), false, HandoffOutcome.DONE);
        clock.set(clock.instant().plusSeconds(600));
        fill = execution -> CallResult.success(resumable("captcha"));

        resumes.resume(user, conversation);

        var again = action(answer);
        assertThat(again.status()).isEqualTo(ActionStatus.WAITING);
        assertThat(again.waiting().since()).isEqualTo(first);
        assertThat(again.expiresAt()).isEqualTo(end);
        assertThat(onlyHandoff(answer).need()).isEqualTo(HandoffNeed.CAPTCHA);
        assertThat(resumes.resume(user, conversation)).isEqualTo(ConnectorApprovalResume.NOT_YET);
    }


    @Test
    @DisplayName("30분이 지났거나 브라우저가 다시 켜졌으면 이어 가지 않고 끝내며, 일정도 같은 줄을 끝내 탭 지키기를 푼다")
    void lifetimeAndBrowserEndWaiting() {
        Instant started = browserRunning();
        var expired = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, expired.actionId(), null, false);
        Long conversation = action(expired).conversationId();
        handoffs.close(action(expired), false, HandoffOutcome.DONE);
        clock.set(clock.instant().plus(ConnectorCheckoutOutcome.WAITING_LIFE));

        assertThat(resumes.resume(user, conversation)).startsWith(ConnectorApprovalResume.ENDED_LEAD);
        assertThat(action(expired).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(action(expired).errorCode()).isEqualTo(ConnectorCheckoutOutcome.RESUME_ENDED);
        assertThat(keptTabs.kept(user.id(), TAB, started)).isFalse();
        assertThat(fills.get()).isEqualTo(1);

        var restarted = prepareOther();
        publicApproval.approve(user, restarted.actionId(), null, false);
        assertThat(action(restarted).status()).isEqualTo(ActionStatus.WAITING);
        jdbc.update("update user_browser set started_at = ? where user_id = ?", Timestamp.from(clock.instant().plusSeconds(1)),
            user.id());
        assertThat(resumes.endStale(clock.instant())).isEqualTo(1);
        assertThat(action(restarted).status()).isEqualTo(ActionStatus.FAILED);
    }


    @Test
    @DisplayName("사람이 브라우저를 쥐고 있으면 이어 가지 않고 기다림을 그대로 둔다")
    void heldBrowserDoesNotResume() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, answer.actionId(), null, false);
        Long conversation = action(answer).conversationId();
        handoffs.close(action(answer), false, HandoffOutcome.DONE);
        jdbc.update("update user_browser set human_held_at = ? where user_id = ?", Timestamp.from(clock.instant()), user.id());

        assertThat(resumes.resume(user, conversation)).isEqualTo(ConnectorApprovalResume.HELD);
        assertThat(action(answer).status()).isEqualTo(ActionStatus.WAITING);
        assertThat(fills.get()).isEqualTo(1);

        // 다른 호출이 이미 이어 가는 중이면 새로 준비하지 말라고 답한다
        jdbc.update("update connector_action set status = 'EXECUTING', resumed_at = ? where id = ?", Timestamp.from(clock.instant()),
            action(answer).id());
        assertThat(resumes.resume(user, conversation)).isEqualTo(ConnectorApprovalResume.RUNNING);
    }


    @Test
    @DisplayName("플러그인 상태를 읽지 못하면 이어 가지 않고 기다림을 그대로 두어 다시 승인하지 않게 한다")
    void unreadableConnectorStateKeepsWaiting() {
        browserRunning();
        var answer = prepare(UUID.randomUUID().toString());
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, answer.actionId(), null, false);
        Long conversation = action(answer).conversationId();
        handoffs.close(action(answer), false, HandoffOutcome.DONE);
        doThrow(new IllegalStateException("대시보드에 닿지 않는다")).when(hermes).readConnector(anyString(), anyString());

        assertThat(resumes.resume(user, conversation)).isEqualTo(ConnectorApprovalResume.RETRY);
        assertThat(action(answer).status()).isEqualTo(ActionStatus.WAITING);
        assertThat(fills.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("구매 줄은 상시 허락과 대화 허락을 받지 않는다")
    void purchaseTakesNoGrant() {
        var answer = prepare(UUID.randomUUID().toString());
        assertThatThrownBy(() -> publicApproval.approve(user, answer.actionId(), null, true))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(action(answer).status()).isEqualTo(ActionStatus.PENDING);
    }


    @Test
    @DisplayName("결제 넘기기 맥락을 선언한 읽기 도구는 허용할 때 그 대화의 가장 늦은 결제 넘기기의 시각, 금액, 상품 주소를 받는다")
    void orderCheckReceivesLatestPaymentContext() {
        assertThat(orderCheck(ORDER_CHECK)).as("넘기기 전에는 맥락 없이 허용한다")
            .satisfies(answer -> assertThat(answer.allowed()).isTrue())
            .satisfies(answer -> assertThat(answer.paymentContext()).isNull());
        var first = prepare(UUID.randomUUID().toString());
        fill = claimThen(sheet(expected - 100));
        assertThat(publicApproval.approve(user, first.actionId(), null, false).status()).isEqualTo(ActionStatus.SUCCEEDED);
        var context = orderCheck(ORDER_CHECK).paymentContext();
        assertThat(context).isNotNull();
        assertThat(context.finalAmountKrw()).isEqualTo(expected - 100);
        assertThat(context.expectedTotalKrw()).isEqualTo(expected);
        assertThat(context.url()).isEqualTo(base.get("summary").get("url").stringValue());
        assertThat(context.handedOffAt()).isEqualTo(action(first).handoff().at());

        var second = prepareOther();
        fill = claimThen(sheet(expected));
        assertThat(publicApproval.approve(user, second.actionId(), null, false).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(orderCheck(ORDER_CHECK).paymentContext().expectedTotalKrw()).as("가장 늦게 넘긴 줄").isEqualTo(13000L);
        assertThat(orderCheck("get_order").paymentContext()).as("선언하지 않은 도구").isNull();
    }


    @Test
    @DisplayName("결제를 넘기지 못한 줄(금액이 커서 FAILED)은 맥락이 되지 않는다")
    void failedCheckoutIsNoPaymentContext() {
        var answer = prepare(UUID.randomUUID().toString());
        fill = claimThen(sheet(expected + 1));
        assertThat(publicApproval.approve(user, answer.actionId(), null, false).status()).isEqualTo(ActionStatus.FAILED);
        var checked = orderCheck(ORDER_CHECK);
        assertThat(checked.allowed()).isTrue();
        assertThat(checked.paymentContext()).isNull();
    }


    @Test
    @DisplayName("구매 탭 허락을 선언하지 않은 플러그인의 첫 채우기는 지금처럼 이어 가기 단계 없이 보낸다")
    void undeclaredSendsNoStep() {
        var answer = prepare(UUID.randomUUID().toString());
        fill = claimThen(sheet(expected));
        publicApproval.approve(user, answer.actionId(), null, false);
        assertThat(sent.resume()).isNull();
    }


    @Test
    @DisplayName("구매 탭 허락을 선언했으면 첫 채우기가 start 를 보내고, NAVIGATE 면 카드 없이 비서를 기다리며 안내를 자동 turn 으로 전한다")
    void startWaitsForAgent() {
        Long conversation = startAgentWait();
        var action = action(lastAnswer);
        assertThat(sent.resume()).isEqualTo(new ConnectorApprovedExecution.Resume(null, "start"));
        assertThat(action.waiting().step()).isEqualTo("agent");
        assertThat(action.handoff().tab()).isEqualTo(TAB);
        assertThat(handoffs.open(user, conversation)).as("넘기기 카드는 뜨지 않는다").isEmpty();
        assertThat(results.undelivered(conversation)).singleElement().satisfies(result -> assertThat(result.input())
            .contains("탭: " + TAB).contains("approval_resume").contains("stuck").doesNotContain(ConnectorActionResultSource.WAITING_INPUT));
        assertThat(claims()).isEqualTo(1L);
    }


    @Test
    @DisplayName("비서의 이어 가기는 사람의 닫기 없이 같은 줄을 sheet 로 이어 claim 을 다시 쓰지 않고, 확인한 주문서면 결제를 넘긴다")
    void sheetAfterAgentHandsOffPayment() {
        Long conversation = startAgentWait();
        fill = execution -> CallResult.success(checkedSheet(expected, true));
        String text = resumes.resume(user, conversation);
        assertThat(sent.resume()).isEqualTo(new ConnectorApprovedExecution.Resume(TAB, "sheet"));
        assertThat(action(lastAnswer).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(text).contains("상태: SUCCEEDED");
        assertThat(onlyHandoff(lastAnswer).need()).isEqualTo(HandoffNeed.PAYMENT);
        assertThat(onlyHandoff(lastAnswer).note()).isNull();
        assertThat(claims()).isEqualTo(1L);
    }


    @Test
    @DisplayName("아직 주문서가 아니면 다시 비서를 기다리고, 주문서 칸을 읽지 못한 결제 넘기기는 확인 안내를 카드에 보인다")
    void notSheetWaitsAgainAndUncheckedNotes() {
        Long conversation = startAgentWait();
        Instant end = action(lastAnswer).expiresAt();
        fill = execution -> CallResult.success(JSON.createObjectNode().put("status", "NOT_SHEET").put("tab", TAB));
        assertThat(resumes.resume(user, conversation)).contains(ConnectorCheckoutOutcome.GUIDE_NOT_SHEET);
        assertThat(action(lastAnswer).status()).isEqualTo(ActionStatus.WAITING);
        assertThat(action(lastAnswer).expiresAt()).as("수명은 처음 넘긴 때부터다").isEqualTo(end);

        fill = execution -> CallResult.success(checkedSheet(expected, false));
        resumes.resume(user, conversation);
        assertThat(onlyHandoff(lastAnswer).need()).isEqualTo(HandoffNeed.PAYMENT);
        assertThat(onlyHandoff(lastAnswer).note()).isEqualTo(ConnectorCheckoutOutcome.UNCHECKED_NOTE);
    }


    @Test
    @DisplayName("주문서의 상품, 옵션, 수량이 승인과 다르면 결제를 넘기지 않고 실패로 끝낸다")
    void sheetMismatchFails() {
        Long conversation = startAgentWait();
        fill = execution -> CallResult.success(JSON.createObjectNode().put("status", "SHEET_MISMATCH").put("tab", TAB));
        resumes.resume(user, conversation);
        assertThat(action(lastAnswer).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(action(lastAnswer).errorCode()).isEqualTo(ConnectorCheckoutOutcome.SHEET_MISMATCH);
        assertThat(handoffs.open(user, conversation)).isEmpty();
    }


    @Test
    @DisplayName("stuck 은 플러그인을 부르지 않고 그 탭을 비서의 설명과 함께 넘기며, 사람이 카드를 닫기 전에는 이어 가지 않고 닫은 뒤에는 주문서를 확인한다")
    void stuckHandsOffWithNote() {
        Long conversation = startAgentWait();
        assertThat(resumes.resume(user, conversation, "구매하기 단추를 찾지 못했어요", false)).isEqualTo(ConnectorApprovalResume.STUCK);
        assertThat(fills.get()).isEqualTo(1);
        var stuck = onlyHandoff(lastAnswer);
        assertThat(stuck.need()).isEqualTo(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(stuck.tab()).isEqualTo(TAB);
        assertThat(stuck.note()).isEqualTo("구매하기 단추를 찾지 못했어요");
        assertThat(action(lastAnswer).status()).isEqualTo(ActionStatus.WAITING);
        assertThat(resumes.resume(user, conversation)).as("사람이 답하기 전에는 카드를 닫고 이어 가지 않는다")
            .isEqualTo(ConnectorApprovalResume.NOT_ANSWERED);
        assertThat(fills.get()).isEqualTo(1);

        handoffs.close(action(lastAnswer), false, HandoffOutcome.DONE);
        fill = execution -> CallResult.success(checkedSheet(expected, true));
        resumes.resume(user, conversation);
        assertThat(sent.resume()).isEqualTo(new ConnectorApprovedExecution.Resume(TAB, "sheet"));
        assertThat(onlyHandoff(lastAnswer).need()).isEqualTo(HandoffNeed.PAYMENT);
    }


    @Test
    @DisplayName("구매 탭 허락은 비서를 기다리는 줄의 그 탭에만 있고, 승인한 상품과 선언의 주문서 주소를 담으며, 멈춤 카드가 열렸거나 수명이 지나면 없다")
    void grantFollowsWaitingRow() {
        Long conversation = startAgentWait();
        var scope = new BrowserTabScope(conversation, null);
        var grant = grants.find(user.id(), scope, TAB).orElseThrow();
        assertThat(grant.productUrl()).isEqualTo(base.get("executionArgs").get("url").stringValue());
        assertThat(grant.quantity()).isEqualTo(base.get("executionArgs").get("quantity").intValue());
        assertThat(grant.checkoutPages()).containsExactly("https://orders.example.test/");
        assertThat(grant.avoidLabels()).containsExactly("장바구니");
        assertThat(grants.find(user.id(), scope, "OTHER")).isEmpty();
        assertThat(grants.find(user.id(), new BrowserTabScope(conversation + 1_000_000, null), TAB)).isEmpty();
        assertThat(grants.find(user.id(), new BrowserTabScope(null, null), TAB)).isEmpty();

        resumes.resume(user, conversation, "팝업을 닫지 못했어요", false);
        assertThat(grants.find(user.id(), scope, TAB)).as("사람에게 넘긴 동안은 허락이 없다").isEmpty();
    }


    @Test
    @DisplayName("화면이 넘어가면 이전 구매 카드의 주문서 조작 허락이 사라진다")
    void purchaseGrantEndsAtScreenPass() {
        var scope = new BrowserTabScope(startAgentWait(), null);
        assertThat(grants.find(user.id(), scope, TAB)).isPresent();
        clock.set(clock.instant().plusSeconds(1));
        jdbc.update("update user_browser set screen_passed_at = ? where user_id = ?", Timestamp.from(clock.instant()), user.id());
        assertThat(grants.find(user.id(), scope, TAB)).isEmpty();
    }


    @Test
    @DisplayName("비서를 기다리는 수명이 지나면 구매 탭 허락이 끝난다")
    void grantEndsWithLifetime() {
        Long conversation = startAgentWait();
        clock.set(clock.instant().plus(ConnectorCheckoutOutcome.WAITING_LIFE));
        assertThat(grants.find(user.id(), new BrowserTabScope(conversation, null), TAB)).isEmpty();
    }


    @Test
    @DisplayName("멈춤 카드를 연 뒤 주인이 대화로 답했으면 카드를 닫고 이어 가고, 카드 전의 답이나 다른 사람의 답으로는 이어 가지 않는다")
    void ownerReplyAfterStuckResumes() {
        Long conversation = startAgentWait();
        chatMessages.save(ChatMessage.fromUser(conversation, user.id(), "전에 보낸 말", clock.instant().minusSeconds(1)));
        resumes.resume(user, conversation, "팝업을 닫지 못했어요", false);
        clock.set(clock.instant().plusSeconds(5));
        chatMessages.save(ChatMessage.fromUser(conversation, user.id() + 1_000_000, "다른 사람", clock.instant()));
        assertThat(resumes.resume(user, conversation)).isEqualTo(ConnectorApprovalResume.NOT_ANSWERED);

        chatMessages.save(ChatMessage.fromUser(conversation, user.id(), "풀었어요", clock.instant()));
        fill = execution -> CallResult.success(checkedSheet(expected, true));
        resumes.resume(user, conversation);
        assertThat(sent.resume()).isEqualTo(new ConnectorApprovedExecution.Resume(TAB, "sheet"));
        assertThat(action(lastAnswer).handoff().need()).isEqualTo(HandoffNeed.PAYMENT);
    }


    @Test
    @DisplayName("이어 가기의 잠금 밖 검사 뒤에 stuck 이 카드를 열면 잠근 뒤 다시 보고 그 카드를 닫지 않으며 이어 가지 않는다")
    void stuckBetweenCheckAndLockIsNotClosed() {
        Long conversation = startAgentWait();
        onCatalog = () -> resumes.resume(user, conversation, "팝업을 닫지 못했어요", false);

        assertThat(resumes.resume(user, conversation)).isEqualTo(ConnectorApprovalResume.NOT_ANSWERED);
        assertThat(fills.get()).isEqualTo(1);
        assertThat(onlyHandoff(lastAnswer).need()).isEqualTo(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(action(lastAnswer).status()).isEqualTo(ActionStatus.WAITING);
    }


    @Test
    @DisplayName("end 는 비서를 기다리는 승인을 플러그인을 부르지 않고 끝낸다")
    void endStopsAgentWait() {
        Long conversation = startAgentWait();
        assertThat(resumes.resume(user, conversation, null, true)).startsWith(ConnectorApprovalResume.ENDED_LEAD);
        assertThat(action(lastAnswer).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(action(lastAnswer).errorCode()).isEqualTo(ConnectorCheckoutOutcome.RESUME_ENDED);
        assertThat(fills.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("멈춤 카드가 열린 채 일정이 비서 기다림을 수명 끝으로 끝내면 카드를 UNAVAILABLE 로 닫아 대화에 열린 카드가 남지 않는다")
    void endedAgentWaitClosesStuckCard() {
        Long conversation = startAgentWait();
        resumes.resume(user, conversation, "팝업을 닫지 못했어요", false);
        assertThat(onlyHandoff(lastAnswer).need()).isEqualTo(HandoffNeed.UNEXPECTED_PAGE);
        clock.set(clock.instant().plus(ConnectorCheckoutOutcome.WAITING_LIFE));

        assertThat(resumes.endStale(clock.instant())).isEqualTo(1);

        var ended = action(lastAnswer);
        assertThat(ended.status()).isEqualTo(ActionStatus.FAILED);
        assertThat(ended.errorCode()).isEqualTo(ConnectorCheckoutOutcome.RESUME_ENDED);
        assertThat(ended.handoff().closedAt()).isEqualTo(clock.instant());
        assertThat(ended.handoff().outcome()).isEqualTo(HandoffOutcome.UNAVAILABLE);
        assertThat(handoffs.open(user, conversation)).as("끝난 줄의 넘기기 카드는 목록에 없다").isEmpty();
    }


    @Test
    @DisplayName("이 수정 전에 기다림이 끝나 열린 채 남은 멈춤 카드는 기동 뒤 정리가 UNAVAILABLE 로 닫고, 로그인 넘기기는 다른 경로에 맡겨 두며 두 번 돌려도 같다")
    void leftEndedHandoffsCloseAfterStart() {
        Long conversation = startAgentWait();
        resumes.resume(user, conversation, "팝업을 닫지 못했어요", false);
        clock.set(clock.instant().plus(ConnectorCheckoutOutcome.WAITING_LIFE));
        resumes.endStale(clock.instant());
        // 운영에 남은 줄처럼 끝난 줄의 넘기기를 다시 연다
        jdbc.update("update connector_action set handoff_closed_at = null, handoff_outcome = null where id = ?", action(lastAnswer).id());
        var login = prepareOther();
        fill = execution -> CallResult.success(resumable("login"));
        publicApproval.approve(user, login.actionId(), null, false);
        idle();
        jdbc.update("update connector_action set status = 'FAILED', error_code = ? where id = ?", ConnectorCheckoutOutcome.RESUME_ENDED,
            action(login).id());
        assertThat(onlyHandoff(lastAnswer).need()).isEqualTo(HandoffNeed.UNEXPECTED_PAGE);

        assertThat(endedSweep.close()).isEqualTo(1);
        assertThat(endedSweep.close()).isZero();

        assertThat(action(lastAnswer).handoff().outcome()).isEqualTo(HandoffOutcome.UNAVAILABLE);
        assertThat(action(login).handoff().need()).isEqualTo(HandoffNeed.LOGIN);
        assertThat(action(login).handoff().closedAt()).isNull();
    }


    ConnectorPolicyAnswer lastAnswer;


    /** 구매 탭 허락을 선언한 플러그인으로 승인하고 start 가 NAVIGATE 로 끝난 대화다. */
    private Long startAgentWait() {
        navigation = true;
        resetCache();
        browserRunning();
        lastAnswer = prepare(UUID.randomUUID().toString());
        fill = claimThen(execution -> CallResult.success(JSON.createObjectNode().put("status", "NAVIGATE").put("tab", TAB)));
        assertThat(publicApproval.approve(user, lastAnswer.actionId(), null, false).status()).isEqualTo(ActionStatus.WAITING);
        return action(lastAnswer).conversationId();
    }


    private static ObjectNode checkedSheet(long finalAmount, boolean checked) {
        ObjectNode body = JSON.createObjectNode().put("status", "ORDER_SHEET_READY").put("finalAmountKrw", finalAmount).put("tab", TAB);
        body.putObject("checked").put("product", true).put("options", checked).put("quantity", true);
        return body;
    }


    private ConnectorPolicyAnswer orderCheck(String tool) {
        resetCache();
        return publicPolicy.decide(profile, session, session, UUID.randomUUID().toString(), "mcp__tossinvest__" + tool, tool, "{}");
    }


    private ConnectorPolicyAnswer prepare(String toolCallId) {
        return publicPolicy.decide(profile, session, session, toolCallId, PREPARE_TOOL, "prepare_trade",
            "{\"v\":1,\"tool\":\"create_order\",\"args\":" + JSON.writeValueAsString(base.get("modelArgs")) + "}");
    }


    /** 수량이 다른 같은 상품이다. 의도 키가 달라 앞 줄에 막히지 않는다. */
    private ConnectorPolicyAnswer prepareOther() {
        ObjectNode model = (ObjectNode)base.get("modelArgs").deepCopy();
        ObjectNode args = (ObjectNode)base.get("executionArgs").deepCopy();
        ObjectNode summary = (ObjectNode)base.get("summary").deepCopy();
        model.put("quantity", 1);
        args.put("quantity", 1).put("expectedTotalKrw", 13000);
        summary.put("quantity", 1).put("itemAmountKrw", 10000).put("expectedTotalKrw", 13000);
        base = JSON.createObjectNode().set("modelArgs", model);
        ((ObjectNode)base).set("executionArgs", args);
        ((ObjectNode)base).set("summary", summary);
        expected = 13000;
        return prepare(UUID.randomUUID().toString());
    }


    private Function<ConnectorApprovedExecution, CallResult> claimThen(Function<ConnectorApprovedExecution, CallResult> result) {
        return execution -> {
            claim(execution);
            return result.apply(execution);
        };
    }


    private void claim(ConnectorApprovedExecution execution) {
        claims.claim(new ConnectorExecutionClaimInput(execution.ticket(), "create_order", execution.argsSha256(), Map.of()));
    }


    private static Function<ConnectorApprovedExecution, CallResult> sheet(long finalAmount) {
        return execution -> CallResult.success(JSON.createObjectNode().put("status", "ORDER_SHEET_READY")
            .put("finalAmountKrw", finalAmount).put("tab", TAB));
    }


    private static ObjectNode human(String need) {
        ObjectNode body = JSON.createObjectNode().put("status", "HUMAN_ACTION_REQUIRED").put("message", "멈췄다");
        body.putObject("handoff").put("code", "NAVER_SHOPPING_LOGIN_REQUIRED").put("need", need).put("tab", TAB);
        return body;
    }


    /** 이어 갈 단계를 함께 낸 사람이 해야 함 결과다. */
    private static ObjectNode resumable(String need) {
        ObjectNode body = human(need);
        body.putObject("resume").put("step", "product");
        return body;
    }


    /** 그 사용자의 브라우저가 지금 켜져 있다. 켠 시각을 돌려준다. */
    private Instant browserRunning() {
        Instant started = clock.instant().minusSeconds(60);
        var browser = UserBrowser.create(user.id(), UserBrowserService.profileKey(user.id()), started);
        browser.beginStart(started);
        browser.markRunning("container-" + user.id(), started);
        browserRows.saveAndFlush(browser);
        return started;
    }


    private HandoffView onlyHandoff(ConnectorPolicyAnswer answer) {
        var open = handoffs.open(user, action(answer).conversationId()).stream()
            .filter(view -> view.handoffId().equals(answer.actionId())).toList();
        assertThat(open).hasSize(1);
        return open.getFirst();
    }


    /**
     * 그 대화의 아직 전하지 않은 결과가 생길 때까지 0.2초마다 다시 읽는다. 다시 로그인 일이 기다림을 사람에게 넘기며 전달 표시를 비우는 때가
     * {@link #idle()} 보다 늦을 수 있어서다. 10초가 지나면 마지막으로 읽은 것을 돌려준다.
     */
    private List<AutoTurnResult> awaitUndelivered(Long conversationId) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        List<AutoTurnResult> found = results.undelivered(conversationId);
        while (found.isEmpty() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(ex);
            }
            found = results.undelivered(conversationId);
        }
        return found;
    }


    /** 미룬 알림과 다시 로그인을 맡은 요청 밖 작업이 끝나기를 기다린다. */
    private void idle() {
        try {
            tasks.awaitIdle(Duration.ofSeconds(30));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    private long handoffNotifications() {
        return jdbc.queryForObject("select count(*) from notification where user_id = ? and kind = ?", Long.class, user.id(),
            NotificationKind.HANDOFF_REQUESTED.name());
    }


    private long claims() {
        return jdbc.queryForObject("select count(*) from connector_action_execution e join connector_action a on a.id = e.action_id"
            + " where a.user_id = ? and e.consumed_at is not null", Long.class, user.id());
    }


    /** 대역 토스의 선언을 주문서 준비 선언으로 바꾼다. 보호 해시는 연결 상태와 맞도록 그대로 둔다. */
    private ConnectorManifest checkout(ConnectorManifest manifest) {
        var tools = manifest.tools().stream().map(tool -> switch (tool.name()) {
            case "create_order" -> new ConnectorTool(tool.name(), "PURCHASE", "always", tool.title(), tool.grant(), List.of(),
                tool.description(), tool.argLabels(), tool.summary(), tool.outbound(), tool.conversationGrant(), tool.attendedOnly());
            // 주문 확인 도구 자리다. 결제 넘기기 맥락을 받는다고 선언한다.
            case ORDER_CHECK -> new ConnectorTool(tool.name(), tool.risk(), tool.approval(), tool.title(), tool.grant(),
                tool.identifiers(), tool.description(), tool.argLabels(), tool.summary(), tool.outbound(), tool.conversationGrant(),
                tool.attendedOnly(), true);
            default -> tool;
        })
            .toList();
        ObjectNode guard = JSON.createObjectNode().put("protocol", "approval-claim-v2").put("prepare_tool", "prepare_trade");
        guard.putArray("scope_fields");
        guard.putObject("operations").put("create_order", "CREATE");
        guard.putObject("kinds").put("create_order", "CHECKOUT");
        if (navigation) {
            ObjectNode declared = guard.putObject("navigation");
            declared.putArray("checkout_pages").add("https://orders.example.test/");
            declared.putArray("avoid_labels").add("장바구니");
        }
        return new ConnectorManifest(manifest.id(), manifest.title(), manifest.description(), manifest.fields(), manifest.verifyTool(),
            manifest.mcpServer(), manifest.schema(), tools, manifest.skills(), manifest.appearance(), manifest.singleBinding(),
            manifest.ownerBrowser(), manifest.ownerBrowserLoginUrl(), guard, manifest.executionGuardManifestSha256(),
            manifest.snapshot(), manifest.unknownErrors(), manifest.defaultToolPolicy(), manifest.eventWatch());
    }


    /** 정책 판정의 카탈로그 기억을 비워 다음 판정이 바꾼 카탈로그를 읽게 한다. */
    private void resetCache() {
        try {
            var field = cache.getClass().getDeclaredField("readAt");
            field.setAccessible(true);
            field.set(cache, null);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
