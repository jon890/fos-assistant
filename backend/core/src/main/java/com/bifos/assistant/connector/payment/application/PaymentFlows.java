package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.payment.application.support.OrderDoubts;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.connector.payment.domain.PaymentSites;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import com.bifos.assistant.connector.payment.domain.PaymentSettlement;
import com.bifos.assistant.connector.payment.domain.ChoicePayment;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.payment.application.dto.HandedScreen;
import com.bifos.assistant.connector.payment.application.dto.PriorPayment;
import com.bifos.assistant.connector.payment.application.dto.PaymentConfirmTarget;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgeSeat;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import com.bifos.assistant.connector.payment.application.dto.PaymentOrderVerdict;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.connector.payment.domain.PaymentApproval;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.approval.application.PurchasePaymentExecutions;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.connector.approval.domain.PaymentBundleHandoffs;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.payment.application.support.OriginStops;
import com.bifos.assistant.connector.payment.application.port.PaymentOrderLookup;
import com.bifos.assistant.connector.payment.application.port.PaymentSubmission;
import com.bifos.assistant.connector.payment.application.dto.ConfirmPress;
import com.bifos.assistant.connector.offer.application.PurchaseSubmissionRetries;
import com.bifos.assistant.connector.payment.config.PaymentHandoffProperties;
import com.bifos.assistant.connector.payment.domain.OrderAnswers;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentKind;
import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentSheet;
import com.bifos.assistant.connector.payment.domain.ToldOther;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.followup.application.PaymentFollowUps;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.chat.nextturn.application.dto.SubtaskDelegationSettled;
import com.bifos.assistant.orchestration.subtask.application.dto.StoppedSubtasks;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.work.application.WorkResultSource;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 묶음의 상태와 전이를 갖는다(docs/features/connectors/payment-handoff/design.md 의 「상태 전이」).
 *
 * <p>전이는 사용자 줄, 묶음 첫 줄, 그 전이가 다루는 승인 줄, 실행 줄 순서로 잠근 뒤 {@code phase} 를 조건으로 한다(rule-68). 넘기기 닫기의 일괄 갱신은
 * 영속성 문맥을 비우므로, 그 뒤에는 잠근 첫 줄을 다시 읽어 고친다. 화면 판단은 커밋 뒤 {@link PaymentJudgeExecutor} 에서 돈다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentFlows implements PaymentFlowHooks {

    static final String ORDER_UNKNOWN = "결제가 됐는지 확인하지 못했어요. 주문 내역을 확인해 주세요.";
    /** 맡긴 구매의 주문서를 다시 여는 중에 서버가 닫았다. 서버가 그 일을 자동으로 다시 하므로 결제됐는지 모른다고 하지 않는다. */
    static final String REOPEN_FAILED = "주문서를 다시 열지 못했어요. 주문 내역에는 이 주문이 없었어요.";
    /** 사용자가 내역의 주문이 이번 주문이라고 답한 결제를 시간 제한이 닫을 때의 글이다. 이미 주문됐다고 안내한 뒤라 결과를 모른다고 하지 않는다. */
    private static final String ANSWERED_SAME = "이미 주문됐다고 답하셔서 다시 결제하지 않고 마쳤어요. 결제 내역으로 확인한 것은 아니에요.";
    private static final String ANSWERED_SAME_TWICE = " 결제를 %d번 보냈으니 주문 내역에서 중복 결제가 없는지 확인해 주세요.";
    /** 사용자가 다른 주문이라고 답한 줄을 빼고 확인했다. 내역에 아무 주문도 없었다고 읽히지 않게 근거를 나눠 적는다. */
    static final String REOPEN_FAILED_BESIDES = "주문서를 다시 열지 못했어요. 다른 주문이라고 하신 것 말고는 주문 내역에 이 주문이 없었어요.";
    /** 결제되지 않은 것을 확인하고 다시 결제하려다 닫았다. 사람이 다시 사지 않겠다고 했거나 기한까지 답하지 않은 때도 든다. */
    static final String NOT_PAID_AGAIN = "다시 결제하지 않고 끝냈어요. 주문 내역에는 이 주문이 없었어요.";
    static final String CHECK_ORDERS_FIRST = "결제 화면이 만료됐어요. 주문 내역을 먼저 확인해 주세요.";
    static final String EXPIRED_AGAIN = "결제 화면이 다시 만료됐어요.";
    static final String REPORT_IGNORED = "이 보고를 기다리는 결제 확인이 없어 받지 않았다. 다시 보고하지 않는다. 앞서 받은 확인 결과를 바꾸지 않는다.";
    static final String REPORT_STOPPED = "사용자가 이 일을 멈춰 보고를 반영하지 않았다. 결제 결과는 확인되지 않았다. 결제 단추를 누르지 않고 다시 보고하지 않는다.";
    static final String REPORT_DONE = "결제 완료로 닫았다. 사용자에게 결제가 끝났다고 알린다.";
    static final String PAYMENT_CONFIRMED_NOTICE = "결제 완료 내역을 확인했어요. 주문 상세는 확인하지 못했어요.";
    static final String PAYMENT_CONFIRMED_RESULT = "이번 결제의 결제완료 내역을 확인했다. 결제는 완료됐고 주문 상세만 확인하지 못했다. 다시 결제하거나 구매하지 않는다.";
    static final String REPORT_PAYMENT_CONFIRMED = PAYMENT_CONFIRMED_RESULT
        + " agent_report에는 achieved=true, 결제완료 칸은 applied, 주문 상세 칸은 not_yet으로 보고한다.";
    /** 남은 결제를 두고 끝내도 실패로 세지 않게 한다. 실패한 일을 다시 맡기는 횟수에 걸리면 셋째 결제를 이어 가지 못한다. */
    static final String REMAINING_PAYMENTS = " 이 결제 말고 다른 결제가 남았으면 지금 넘기지 말고, agent_report 의 summary 와 마지막 답변에 모두 앞 결제의 결과와 남은 결제를 적고 끝낸다. "
        + "앞 결제를 확인했으면 achieved 는 true 로 둔다. 남은 결제는 새 하위 작업에서 이어 간다.";
    static final String REPORT_UNKNOWN = "결제가 됐는지 확인하지 못했다. 결제 단추를 다시 누르지 말고 사용자에게 주문 내역 확인을 안내한다. "
        + PaymentContinuations.UNKNOWN_RULE;
    static final String REPORT_OVER_APPROVED = "같은 주문으로 보이는 줄이 있지만 취소나 대기처럼 주문이 성립한 상태가 아니거나, 그 금액이 사람이 승인한 금액을 넘거나 확인되지 않거나, "
        + "시간대 표시가 없는 주문 시각이 결제를 보낸 때와 맞지 않아 완료로 닫지 않았다. 사용자에게 주문 상태와 시각, 실제 결제 금액을 확인해 달라고 알린다.";
    static final String REPORT_TWIN = "같은 때에 상품과 금액이 같은 주문이 둘 이상 보여 어느 것이 이번 주문인지 정하지 못했다. 두 번 결제됐을 수 있다. 한 건으로 확인됐다고 전하지 않고, "
        + "사용자에게 두 주문이 모두 직접 한 것인지, 중복 결제가 아닌지 내역에서 확인해 달라고 알린다.";
    static final String REPORT_ASK_TIME = "날짜만 있는 주문이 있어 이번 결제인지 정하지 못했다. 아직 닫지 않았다. 화면에 주문이나 결제 시각이 보이면 그 줄의 orderedAt 에 넣어 같은 lookupId 로 "
        + "모든 줄을 한 번 더 보고한다. 목록에 날짜만 보이면 그 주문의 상세에서 시각을 찾아본다. 그래도 보이지 않으면 시각을 지어내지 말고 orderedOn 만 넣어 그대로 다시 보고한다. 결제 단추와 주문 단추는 누르지 않는다.";
    static final String REPORT_NOT_RULED_OUT = "처음 보고에 이번 결제일 수 있는 주문이 있어 결제가 없다고 정하지 않았다. 결제되지 않았다고 전하지 않는다.";
    static final String REPORT_TOLD_OTHER = "찾은 줄이 사용자가 다른 주문이라고 고른 주문인지 가릴 수 없어 완료로 닫지 않았다. 사용자에게 주문 내역을 확인해 달라고 알린다.";
    static final String REPORT_TOLD_NONE = "사용자가 다른 주문이라고 고른 주문이 있어 이번 결제가 없다고 정하지 않았다. 결제되지 않았다고 전하지 않는다.";
    static final String REPORT_MAYBE_PAID = "결제를 보내기 하루 전부터의 내역에 금액이 같거나 금액을 읽지 못한 줄, 또는 금액이 달라도 시간대 표시가 없어 앞선 주문이라고 정할 수 없는 같은 상품의 줄이 있어 "
        + "이번 결제가 없다고 볼 수 없다. 결제되지 않았다고 전하지 않는다.";
    /** 이 실행이 끝나면 서버가 같은 승인으로 이어 간다. 알리지 않으면 비서가 일이 멈춘 줄 알고, 답을 받지 않을 질문을 보고에 적는다. */
    static final String REPORT_PAYING_AGAIN = "인증이 만료됐고 두 내역에 주문이 없어 결제되지 않은 것을 확인했다. 이 실행이 끝나면 서버가 같은 승인으로 이어서 다시 결제하게 한다. "
        + "그때 같은 선택으로 주문서를 다시 준비하고 제출 직전에 금액을 대조하며, 금액이 오르면 사용자에게 다시 확인받는다. agent_report 와 마지막 글에는 결제되지 않은 것을 확인했고 같은 승인으로 이어서 다시 결제한다고 적는다. "
        + "답을 기다리지 않으면서 다시 결제할지 묻거나 말해 달라고 적지 않는다. 사용자가 다시 결제하기 전에 먼저 물어 달라고 했으면 글로만 묻지 않고 ask_user 로 묻고 답을 기다린다.";
    static final String REPORT_RESUBMITTING = "주문 내역에 그 주문이 없어 서버가 같은 승인으로 결제 단추를 한 번 다시 누른다. 결제 단추를 직접 누르지 않고 결과를 기다린다.";
    static final String REPORT_CHECK_ORDERS = "주문 내역을 확실히 읽지 못했다. 주문서를 다시 열지 말고 사용자에게 주문 내역을 먼저 확인해 달라고 안내한다. "
        + "결제가 안 됐으면 %s구매를 새로 요청하면 된다고 함께 알린다. 넘긴 화면은 그대로 둔다.";
    static final String REPORT_ASKED = "주문 내역에 이번 결제일 수 있는 주문이 있어 서버가 대화에서 사용자에게 그 주문이 방금 결제한 것인지 물었다. 답이 올 때까지 주문서를 다시 열지 않고 "
        + "넘긴 화면은 그대로 둔다. 같은 질문을 되풀이하지 않고, 답을 기다린다는 말로 짧게 끝낸다.";
    /** 추가 인증과 마지막 선택은 비서가 누른 결제다. 다른 주문이라는 답을 받아도 앞선 승인으로 다시 누르지 않고 사람이 새로 승인한다. */
    static final String UNKNOWN_NEW_CARD = REPORT_UNKNOWN + " 사용자가 내역의 주문은 다른 주문이고 새로 사려는 것이라고 답하면, 앞선 승인을 다시 쓰지 않고 새 카드를 열어 다시 승인받는다.";
    static final String ANSWER_IGNORED = "사용자의 답을 기다리는 결제가 없거나 물은 뒤에 사용자가 보낸 새 메시지가 아니어서 받지 않았다. 답을 짐작해 넣지 않고, 결제됐다거나 안 됐다고 단정하지 않는다.";
    static final String ANSWER_UNCLEAR = "답을 기다리는 결제가 둘 이상이라 어느 결제의 답인지 정하지 못했다. 사용자에게 결제 카드마다 결제했으면 '결제했어요'(그 단추가 없으면 '다 했어요'), 아니면 '사지 않을래요'(그 단추가 없으면 '그만할래요')를 눌러 달라고 알린다.";
    static final String ANSWER_AGAIN = "묻기 전에 시작한 답이라 받지 않았다. 답을 짐작해 넣지 않고, 사용자에게 위에서 물은 주문이 방금 결제한 것인지 한 번 더 답해 달라고 알린다.";
    static final String ANSWER_RECHECKS = "사용자가 다른 주문이라고 해서 맡긴 일이 주문 내역을 한 번 더 확인한 뒤 주문서를 다시 연다. 직접 열지 않는다. 확인할 주문이 더 있으면 서버가 이어서 묻고, 없으면 새 결제 카드가 뜬다고 알린다.";
    /** 물을 때 짚는 줄의 상한이다. 짚지 않은 줄은 답을 받은 것으로 보지 않는다. */
    private static final int ASK_LINES = 3;
    private static final DateTimeFormatter SEEN_AT = DateTimeFormatter.ofPattern("M월 d일 HH:mm");
    private static final DateTimeFormatter SEEN_ON = DateTimeFormatter.ofPattern("M월 d일");
    static final String REPORT_EXPIRED_AGAIN = "다시 연 결제 화면도 만료됐다. 다시 열지 말고 사용자에게 결제 화면이 다시 만료됐다고 알린다. 결제는 할 일로 옮겼다.";
    static final String REPORT_RESUME_UNCLEAR = "주문 내역에서 그 주문인지 확실하지 않다. 새 승인 카드를 띄우지 말고, 사용자에게 주문 내역을 직접 확인한 뒤 결제 할 일을 "
        + "닫고 결제가 안 됐으면 구매를 새로 요청해 달라고 안내한다.";
    static final String DEFERRED_NOTICE = "결제를 마치지 못해 할 일로 옮겼어요. 할 일의 \"지금 하기\" 로 이어 갈 수 있어요.";
    /**
     * 한 번도 열지 않은 인증 넘기기를 할 일로 내릴 때의 대화 글이다. 카드사 앱 인증처럼 화면을 열지 않고도 결제가 끝났을 수 있어 결과를 단정하지 않는다(스펙
     * DECISION29, 설계 DECISION33). 결제가 안 된 줄 알고 사람이 다시 주문하면 두 번 결제된다.
     */
    static final String AUTH_DEFERRED_NOTICE = "결제 결과를 확인하지 않고 할 일로 옮겼어요. 할 일의 \"지금 하기\" 로 주문 내역부터 확인해요.";
    /** 금액이나 조건이 바뀌어 카드를 다시 연 실패다. {@code ConnectorCheckoutOutcome.AMOUNT_CHANGED} 와 같은 값이다. */
    private static final String AMOUNT_CHANGED = "purchase_amount_changed";
    /** 한 {@code WRAPPING} 에서 카드 없이 누르는 팝업 거절 단추의 상한이다. */
    static final int MAX_WRAP_CLICKS = 3;
    /** 사람이 닫은 넘기기의 까닭이다. {@link #answered} 가 읽는다. */
    private static final Set<HandoffOutcome> ANSWERED = EnumSet.of(HandoffOutcome.DONE, HandoffOutcome.DONE_UNCONFIRMED,
        HandoffOutcome.STOPPED, HandoffOutcome.UNAVAILABLE, HandoffOutcome.MOVED_ON);

    private final AppUserRepository users;
    private final ChatMessageRepository messages;
    private final LastChoiceOffers choices;
    private final ConnectorActionRepository actions;
    private final ConnectorActionBodies bodies;
    private final PaymentFlowCodec codec;
    private final PaymentApprovals approvals;
    private final PaymentScreens screens;
    private final PaymentOrderJudge orderJudge;
    private final OriginStops stops;
    private final PaymentOrderLookup lookups;
    /** 구현이 이 클래스를 쓰므로 늦게 꺼낸다. */
    private final ObjectProvider<PaymentSubmission> submissions;
    private final PaymentContinuations continuations;
    private final PurchasePaymentExecutions payments;
    private final ConnectorHandoffs handoffs;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ConversationNotices notices;
    private final PaymentJudgeExecutor executor;
    private final PaymentJudgeSeats judgeSeats;
    private final PurchaseSubmissionRetries retries;
    private final PaymentHandoffProperties properties;
    private final ServiceTimeProperties serviceTime;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final TurnCancellation turns;
    private final AgentExecutionRepository executions;
    private final ContinuedRuns continuedRuns;
    private final ExecutionEventRepository events;
    private final DeployIntake intake;
    private final PaymentFollowUps followUps;
    private final DelegatedSubtaskRepository subtasks;
    private final DelegatedAsks asks;
    private final OrderDoubts doubts;
    private final SubtaskScheduler scheduler;
    private final UserExecutionLimiter limiter;
    private final SubtaskTexts subtaskTexts;
    private final CardBrowserKeys browserKeys;
    private final ResultDeliveryReads results;
    /** 새 후보 카드에 앞선 결제를 알리는 기간이다. 오래된 결제까지 알리면 상관없는 구매마다 같은 글이 붙는다. */
    private static final Duration TELL_WITHIN = Duration.ofDays(1);
    /** 다른 구매의 제출이 끝나기를 기다려 확정 단추를 미룬 묶음이다. 아직 비서에게 정리를 맡기지 않았으므로 turn 이 끝나도 정리가 끝난 것으로 보지 않는다. */
    private final Set<Long> confirmWaiting = ConcurrentHashMap.newKeySet();


    /** 그만두기와 겹쳐 늦게 온 넘기기 요청은 같은 사용자 잠금에서 거절한다. */
    boolean stoppedPurchase(AgentExecution origin) {
        if (origin.subtaskId() != null) {
            return subtasks.findById(origin.subtaskId()).filter(task -> task.status() == SubtaskStatus.STOPPED).isPresent();
        }
        return endedDirectSheet(origin, PaymentPhase.STOPPED);
    }


    /** 대화에서 직접 하던 같은 구매의 할 일을 사용자가 닫았는가. 결제했는지 모르므로 {@link #stoppedPurchase} 처럼 다시 넘기지 않는다. 맡긴 구매는 {@link #closedPayments} 가 본다. */
    boolean todoClosedPurchase(AgentExecution origin) {
        return origin.subtaskId() == null && endedDirectSheet(origin, PaymentPhase.TODO_CLOSED);
    }


    private boolean endedDirectSheet(AgentExecution origin, PaymentPhase ended) {
        return roots(origin.userId(), origin.conversationId()).stream()
            .anyMatch(root -> root.flow().scope().subtaskId() == null && root.flow().kind() == PaymentKind.ORDER_SHEET
                && root.flow().phase() == ended && samePurchaseQuestion(root, origin));
    }


    /**
     * 주문서를 다시 여는 중에 사람이 마쳤거나 그만둔 구매인가. 다시 열라는 지시를 받고 이미 돌던 답이 주문서를 또 넘기면 같은 주문을 두 번 결제할 수 있어 거절한다(스펙 DECISION4).
     * 내역으로 결제를 확인하기 전이거나 그만뒀으면 같은 구매를 모두 거절한다. 내역으로 확인해 닫힌 결제는 {@link #confirmedPayments} 가 본다. 새 메시지로 부탁했거나 사람이
     * 고쳐 다시 시킨 구매는 막지 않는다.
     *
     * @param differentOrder 비서가 닫은 결제와 다른 주문이라고 밝혔다. 맡긴 구매에서 사용자가 닫은 결제는 보지 않는다
     */
    boolean answeredReopening(AgentExecution origin, boolean differentOrder) {
        return purchaseSheets(origin).filter(root -> root.flow().retried() && !root.flow().phase().confirmed())
            .filter(root -> !(differentOrder && origin.subtaskId() != null && root.flow().phase().closedByUser()))
            .anyMatch(root -> todoClosedWhileReopening(root.flow()) || reopeningAnsweredAt(root).filter(at -> !correctedAfter(origin, at)).isPresent());
    }


    /**
     * 내역으로 결제를 확인해 닫은 같은 구매의 주문서다. 처음 넘긴 주문서와 다시 연 주문서를 모두 본다. 주문서가 닫히기 전부터 돌던 일이 같은 주문서를 또 넘기면 두 번 결제할 수
     * 있다. 닫힌 뒤에 이어 간 답의 다음 구매에는 없다. 앞서 돌던 일이 닫힌 뒤에 새로 맡긴 실행은 그 일로 본다.
     */
    List<PaymentFlow> confirmedPayments(AgentExecution origin) {
        Instant started = workStartedAt(origin);
        return purchaseSheets(origin).filter(root -> root.flow().phase().confirmed())
            .filter(root -> sheetClosedAt(root).filter(at -> !correctedAfter(origin, at) && !started.isAfter(at)).isPresent())
            .map(PaymentRoot::flow).toList();
    }


    /**
     * 사람이 주문서 카드를 마치거나 그만둔 마지막 때다. 사람의 응답 없이 서버가 내역을 찾아 닫았으면 그 닫은 때이고, 할 일로 미룬 뒤 확인됐으면 미룬 때다.
     */
    private Optional<Instant> sheetClosedAt(PaymentRoot root) {
        List<ActionHandoff> handed = handoffRows(root.first().id()).stream().map(ConnectorAction::handoff).filter(row -> row.closedAt() != null).toList();
        return Optional.ofNullable(answeredAt(root.flow(), handed)).or(() -> handed.stream().map(ActionHandoff::closedAt).max(Comparator.naturalOrder()));
    }


    /**
     * 결제했는지 아직 모르는 같은 구매의 주문서다. 내역을 확인하는 중이거나, 사람이 응답했지만 확인하지 못했다. 이때 주문서를 또 넘기면 앞 결제와 이어지지 않는 카드가 하나 더 떠 두
     * 번 결제할 수 있다.
     */
    List<PaymentFlow> unknownPayments(AgentExecution origin) {
        return purchaseSheets(origin).filter(root -> root.flow().phase() == PaymentPhase.LOOKUP || root.flow().phase() == PaymentPhase.UNKNOWN
            && Optional.ofNullable(answeredAt(root.flow(), handoffRows(root.first().id()).stream().map(ConnectorAction::handoff).toList()))
                .filter(at -> !correctedAfter(origin, at)).isPresent())
            .map(PaymentRoot::flow).toList();
    }


    /**
     * 사람의 응답 없이 시간 제한으로 결과 모름이 된 같은 구매의 주문서다. 새 주문서는 받되, 화면에서 결제했을 수 있으므로 새 카드에 적는다. 내역에 없는 것을 확인하고 다시 열지 못한
     * 주문서는 뺀다.
     */
    List<PaymentFlow> unansweredPayments(AgentExecution origin) {
        return purchaseSheets(origin).filter(root -> root.flow().phase() == PaymentPhase.UNKNOWN).filter(root -> {
            List<ActionHandoff> handed = handoffRows(root.first().id()).stream().map(ConnectorAction::handoff).toList();
            return answeredAt(root.flow(), handed) == null && !neverReopened(root.flow(), handed);
        }).map(PaymentRoot::flow).toList();
    }


    /** 이 결제를 다시 여는 사이 하루 안에 같은 범위에서 따로 넘긴 주문서다. 비서가 다른 주문이라고 잘못 밝혔어도 사용자가 알아채게 다시 연 카드에 적는다. */
    List<PaymentFlow> handedAfter(Long rootId) {
        Instant since = clock.instant().minus(TELL_WITHIN);
        return peek(rootId).stream().flatMap(root -> roots(root.first().userId(), root.first().conversationId()).stream()
            .filter(other -> other.first().id() > rootId && other.flow().kind() == PaymentKind.ORDER_SHEET && other.flow().scope().equals(root.flow().scope())))
            .map(PaymentRoot::flow).filter(flow -> flow.orderSince().isAfter(since)).toList();
    }


    /** 이 대화에서 내역에 주문이 없는 것을 확인했지만 주문서를 다시 열지 못해 닫힌 결제다. 결제되지 않은 것을 알므로 결과를 모른다고 하지 않는다. */
    List<PaymentFlow> absentPayments(AgentExecution origin) {
        return roots(origin.userId(), origin.conversationId()).stream()
            .filter(root -> neverReopened(root.flow(), handoffRows(root.first().id()).stream().map(ConnectorAction::handoff).toList())).map(PaymentRoot::flow).toList();
    }


    /** 사람이 응답한 뒤 서버나 비서가 결제 결과를 확인하는 같은 구매의 주문서다. 새 주문서를 거절하는 {@link #unknownPayments} 와 달리 화면을 판단하거나 정리하는 때도 든다. 알리기만 한다. */
    List<PaymentFlow> checkingPayments(AgentExecution origin) {
        return purchaseSheets(origin).map(PaymentRoot::flow).filter(flow -> ChoiceSubmissions.AFTER_SENT.contains(flow.phase())).toList();
    }


    /** 같은 구매의 주문서 묶음이다. */
    private Stream<PaymentRoot> purchaseSheets(AgentExecution origin) {
        return roots(origin.userId(), origin.conversationId()).stream()
            .filter(root -> root.flow().kind() == PaymentKind.ORDER_SHEET)
            .filter(root -> Objects.equals(root.flow().scope().subtaskId(), origin.subtaskId())
                && (origin.subtaskId() != null || samePurchaseQuestion(root, origin)));
    }


    /**
     * 같은 부탁을 받은 다른 일이 앞서 넘긴 결제다. 답이 주문서를 직접 넘기면서 같은 구매를 하위 작업에도 맡기거나, 하위 작업 둘이 같은 구매를 맡거나, 맡긴 구매의 결과를 전하는 답이 그
     * 구매를 다시 시작하면 카드가 둘 떠 두 번 결제할 수 있다. 보내지 않은 결제만 빼고 열린 카드까지 모두 본다. 같은 주문인지는 비서가 보고 밝힌다. 자기 주문서를 다시 열라는 지시를 받은 일은 그
     * 주문서를 넘겨야 하므로 보지 않는다.
     */
    List<PaymentFlow> relatedPayments(AgentExecution origin) {
        List<PaymentRoot> roots = roots(origin.userId(), origin.conversationId());
        if (roots.stream().anyMatch(root -> root.flow().phase() == PaymentPhase.REOPENING && sameScope(root, origin))) {
            return List.of();
        }
        List<PaymentRoot> others = roots.stream().filter(root -> root.flow().phase() != PaymentPhase.NOT_SENT && !sameScope(root, origin)).toList();
        if (others.isEmpty()) {
            return List.of();
        }
        Map<Long, Set<Long>> known = new HashMap<>();
        Set<Long> asked = requestIds(origin, known);
        AgentExecution answer = requester(origin).orElse(origin);
        // 맡긴 답이 없는 일은 사용자가 맡긴 때로 본다. 앞줄을 기다리다 늦게 시작했어도 새로 부탁한 것이 아니다
        Instant started = answer.subtaskId() == null ? workStartedAt(answer) : subtasks.findById(answer.subtaskId()).map(DelegatedSubtask::createdAt).orElse(answer.startedAt());
        List<AgentExecution> tellers = firstRuns(answer).stream().filter(run -> !deliveredTasks(run).isEmpty()).toList();
        return others.stream().filter(root -> purchaseRuns(root, origin).anyMatch(run -> !Collections.disjoint(requestIds(run, known), asked)))
            .filter(root -> sheetClosedAt(root).filter(at -> correctedAfter(origin, at) || purchaseCorrected(root, tellers, at)
                || root.flow().phase().confirmed() && started.isAfter(at) && tellers.stream().allMatch(run -> run.startedAt().isBefore(at))).isEmpty())
            .map(PaymentRoot::flow).toList();
    }


    /** 같은 일이 넘긴 결제인가. 하위 작업은 같은 하위 작업, 직접 대화는 같은 질문이다. 이런 결제는 다른 규칙이 본다. */
    private boolean sameScope(PaymentRoot root, AgentExecution origin) {
        return Objects.equals(root.flow().scope().subtaskId(), origin.subtaskId()) && (origin.subtaskId() != null || samePurchaseQuestion(root, origin));
    }


    /** 그 결제를 맡았던 하위 작업을 사람이 결제가 닫힌 뒤에 고쳐 다시 시켰고, 이번 답이 그 뒤의 결과를 전하는가. */
    private boolean purchaseCorrected(PaymentRoot root, List<AgentExecution> tellers, Instant closedAt) {
        Long purchase = root.flow().scope().subtaskId();
        return purchase != null && tellers.stream().anyMatch(run -> deliveredTasks(run).stream().filter(task -> task.id().equals(purchase))
            .anyMatch(task -> corrected(task) && task.queuedAt().isAfter(closedAt) && !run.startedAt().isBefore(task.queuedAt())));
    }


    /**
     * 그 실행이 받은 부탁의 질문 번호다. 하위 작업은 맡긴 답의 질문으로, 맡긴 일의 결과를 전하는 답은 그 일을 맡긴 답의 질문으로 본다. 질문을 찾지 못하면 처음 실행의 번호를 음수로 넣어 질문
     * 번호와 섞이지 않게 한다.
     *
     * @param known 이미 찾은 실행의 질문 번호. 여러 일이 같은 답에서 나왔어도 한 번만 거슬러 올라간다
     */
    private Set<Long> requestIds(AgentExecution run, Map<Long, Set<Long>> known) {
        Set<Long> found = known.get(run.id());
        if (found != null) {
            return found;
        }
        Set<Long> asked = run.subtaskId() == null ? Set.of() : requestIds(subtasks.findById(run.subtaskId()).stream().toList(), run, known);
        if (asked.isEmpty()) {
            asked = new HashSet<>();
            for (AgentExecution first : firstRuns(run)) {
                Set<Long> delivered = first.questionMessageId() != null ? Set.of(first.questionMessageId()) : requestIds(deliveredTasks(first), first, known);
                asked.addAll(delivered.isEmpty() ? Set.of(-first.id()) : delivered);
            }
        }
        known.put(run.id(), asked);
        return asked;
    }


    /** 그 하위 작업들을 맡긴 답의 질문이다. 사용자가 스킬로 직접 맡겨 맡긴 답이 없으면 줄에 저장한 질문을 쓴다. 다시 시작한 실행에는 질문이 연결되지 않기 때문이다. */
    private Set<Long> requestIds(List<DelegatedSubtask> tasks, AgentExecution later, Map<Long, Set<Long>> known) {
        Set<Long> asked = tasks.stream().filter(task -> task.originExecutionId() == null).map(DelegatedSubtask::questionMessageId).filter(Objects::nonNull)
            .collect(Collectors.toCollection(HashSet::new));
        tasks.stream().map(DelegatedSubtask::originExecutionId).filter(Objects::nonNull).distinct().flatMap(id -> executions.findById(id).stream())
            .filter(found -> found.id() < later.id() && sameConversation(found, later)).forEach(found -> asked.addAll(requestIds(found, known)));
        return asked;
    }


    /** 그 답이 결과를 전하는 일의 하위 작업들이다. 다시 전달하기 전의 실패한 답도 본다. 사용자의 질문에 답하는 실행이면 비어 있다. */
    private List<DelegatedSubtask> deliveredTasks(AgentExecution run) {
        return run.questionMessageId() != null ? List.of()
            : results.itemsDeliveredBy(run.conversationId(), run.id()).stream().filter(item -> WorkResultSource.SOURCE.equals(item.source()))
                .flatMap(item -> subtasks.findByWorkIdOrderBySeqAsc(Long.valueOf(item.resultKey())).stream()).toList();
    }


    /** 하위 작업을 맡긴 대화의 답이다. 하위 작업이 또 맡겼으면 그 위의 답까지 올라간다. 하위 작업이 아니거나 맡긴 실행을 모르면 비어 있다. */
    private Optional<AgentExecution> requester(AgentExecution run) {
        if (run.subtaskId() == null) {
            return Optional.empty();
        }
        return subtasks.findById(run.subtaskId()).map(DelegatedSubtask::originExecutionId).flatMap(executions::findById)
            .filter(found -> found.id() < run.id() && sameConversation(found, run)).map(found -> requester(found).orElse(found));
    }


    /** 그 실행을 맡긴 일이 시작한 때다. 직접 대화면 실행 트리의 루트이고, 하위 작업이면 그 하위 작업 안에서 가장 먼저 맡긴 실행이다. */
    private Instant workStartedAt(AgentExecution run) {
        AgentExecution first = run;
        while (first.parentExecutionId() != null) {
            AgentExecution child = first;
            AgentExecution parent = executions.findById(child.parentExecutionId())
                .filter(found -> found.id() < child.id() && sameConversation(found, child) && Objects.equals(found.subtaskId(), child.subtaskId())).orElse(null);
            if (parent == null) {
                break;
            }
            first = parent;
        }
        return first.startedAt();
    }


    /**
     * 마지막 선택 방식의 하위 작업이 고른 카드 없이 넘긴 주문서의 결제를 확인했거나 그 결과를 아직 모르거나 할 일로 내렸으면 까닭을 준다. 화면이 아직 결제
     * 화면이어도 결제됐을 수 있어 다시 넘기지 않는다. 까닭과 시각의 기준은 할 일로 내린 것을 빼면 하위 작업을 자동으로 다시 하지 않는 판정과 같다. 이전 방식은 한 일에서 주문서를 여럿 넘길 수 있어 보지 않는다.
     * 사람이 닫은 결제는 {@link #closedPayments} 가 보고, 다른 상품이면 이어서 넘긴다.
     *
     * <p>구매 범위 없이 맡은 일은 요금 두 건처럼 결제가 여럿일 수 있다. 확인을 마친 결제는 그 전에 시작한 실행만 막고, 막힌 실행에는 남은 결제를 이어 갈 방법을 함께 준다.
     */
    Optional<String> handedSheetEnded(AgentExecution origin) {
        if (origin.subtaskId() == null || !choices.usesChoice(origin)) {
            return Optional.empty();
        }
        return subtasks.findById(origin.subtaskId()).flatMap(task -> task.purchaseScope() != null
            ? continuations.sheetReasons(task.id(), task.queuedAt(), null)
            : continuations.sheetReasons(task.id(), task.queuedAt(), origin.startedAt()).map(reason -> reason + REMAINING_PAYMENTS));
    }


    /** 이 하위 작업에서 할 일의 "지금 하기" 로 이어 간 결제의 주문 내역을 아직 확인하는 중인가. 확인하기 전에는 새 카드를 열지 않는다. */
    boolean checkingResumed(AgentExecution origin) {
        return origin.subtaskId() != null && roots(origin.userId(), origin.conversationId()).stream().map(PaymentRoot::flow)
            .anyMatch(flow -> flow.resumed() && flow.phase() == PaymentPhase.LOOKUP && origin.subtaskId().equals(flow.scope().subtaskId()));
    }


    /**
     * 이 하위 작업에서 넘긴 주문서가 정리되지 않아 새 카드로 고르거나 결제하지 못하는 까닭이다. {@link #handedSheetEnded} 에 사람이 아직 쥐고 있거나 확인하는 중인
     * 주문서와 다시 여는 중인 주문서를 더해 본다. 사람이 닫은 결제는 {@link #closedPayments} 가 본다.
     */
    Optional<String> unsettledSheet(AgentExecution origin) {
        if (reopeningSheet(origin)) {
            return Optional.of(PaymentHandoffService.SHEET_REOPENING);
        }
        return handedSheetEnded(origin).or(() -> sheetPhases(origin).anyMatch(phase -> !phase.ended()) ? Optional.of(PaymentHandoffService.SHEET_UNSETTLED) : Optional.empty())
            .map(reason -> PaymentHandoffService.ALREADY_HANDED + reason);
    }


    /**
     * 이 하위 작업에서 후보 카드로 보낸 결제가 있어 주문서를 넘기지 못하는가. {@link #unsettledSheet} 와 짝이라 넘기기와 카드 제출이 같은 기준을 본다. 누르지 않은 것이
     * 확인됐거나 사용자가 닫은 결제는 보지 않는다. 끝난 결제는 보낸 뒤 사용자가 고쳐 다시 시킨 일이면 막지 않는다.
     */
    boolean submittedCard(AgentExecution origin) {
        return origin.subtaskId() != null && roots(origin.userId(), origin.conversationId()).stream().map(PaymentRoot::flow)
            .filter(flow -> flow.kind() == PaymentKind.LAST_CHOICE && origin.subtaskId().equals(flow.scope().subtaskId()))
            .filter(flow -> flow.phase() != PaymentPhase.NOT_SENT && !flow.phase().closedByUser())
            .anyMatch(flow -> !flow.phase().ended() || !correctedAfter(origin, flow.choice().current().sentAt()));
    }


    /** 넘긴 주문서가 만료되고 내역에 주문이 없어 같은 주문을 다시 여는 중인가. */
    boolean reopeningSheet(AgentExecution origin) {
        return sheetPhases(origin).anyMatch(phase -> phase == PaymentPhase.REOPENING);
    }


    private Stream<PaymentPhase> sheetPhases(AgentExecution origin) {
        return origin.subtaskId() == null ? Stream.empty() : roots(origin.userId(), origin.conversationId()).stream().map(PaymentRoot::flow)
            .filter(flow -> flow.kind() == PaymentKind.ORDER_SHEET && origin.subtaskId().equals(flow.scope().subtaskId())).map(PaymentFlow::phase);
    }


    /** 구매 범위 없이 맡은 하위 작업에서 이 실행이 시작하기 전에 확인을 마친 주문서 결제다. 다른 결제는 넘길 수 있지만 같은 주문이면 넘기지 않게 알린다. */
    Optional<String> confirmedSheets(AgentExecution origin) {
        if (origin.subtaskId() == null || !choices.usesChoice(origin)) {
            return Optional.empty();
        }
        return subtasks.findById(origin.subtaskId()).filter(task -> task.purchaseScope() == null)
            .flatMap(task -> continuations.confirmedSheets(task.id(), origin.startedAt()));
    }


    /**
     * 같은 맡긴 구매에서 사람이 닫은 결제다. 나중에 닫은 것이 앞이다. 화면에 남은 결제 전 주문서를 다시 넘기면 같은 주문을 두 번 결제할 수 있어 결제 종류와
     * 상관없이 찾는다. 상품 이름은 비서가 적은 글이라 서버가 비교하지 않는다. 새 메시지로 부탁했거나 사람이 고쳐 다시 시킨 구매에는 없다.
     */
    List<PaymentFlow> closedPayments(AgentExecution origin) {
        return roots(origin.userId(), origin.conversationId()).stream()
            .filter(root -> root.flow().stoppedAt() != null && root.flow().phase().closedByUser())
            .filter(root -> sameDelegatedPurchase(root, origin)).map(PaymentRoot::flow)
            .sorted(Comparator.comparing(PaymentFlow::stoppedAt).reversed()).toList();
    }


    /**
     * 이미 닫힌 그 카드들이 넘긴 결제다. 다시 열기를 기다리는 결제는 같은 주문서를 다시 넘겨야 하고, 보내지 않은 결제는 두 번 결제될 일이 없어 뺀다.
     */
    List<PaymentFlow> earlierPayments(List<ConnectorAction> cards) {
        return cards.stream().filter(card -> card.paymentRootId() != null && card.handoff() != null && card.handoff().closedAt() != null)
            .map(ConnectorAction::paymentRootId).distinct().map(this::peek).flatMap(Optional::stream).map(PaymentRoot::flow)
            .filter(flow -> flow.phase() != PaymentPhase.REOPENING && flow.phase() != PaymentPhase.NOT_SENT).toList();
    }


    /**
     * 새 후보 카드에 알릴 앞선 결제다. {@link #closedPayments} 를 앞에 두고, 새 메시지나 고친 지시로 다시 부탁한 구매도 알 수 있게 같은 대화에서 하루 안에 사용자가 그만뒀거나
     * 마쳤다고 했지만 서버가 확인하지 못한 주문서 결제와, 내역에서 확인한 결제를 차례로 더한다. 알리기만 하고 막지는 않는다.
     */
    List<PriorPayment> paymentsToTell(AgentExecution origin) {
        Instant since = clock.instant().minus(TELL_WITHIN);
        List<PaymentFlow> closed = closedPayments(origin);
        var others = roots(origin.userId(), origin.conversationId()).stream()
            .filter(root -> root.flow().kind() == PaymentKind.ORDER_SHEET && !root.flow().phase().confirmed() && !closed.contains(root.flow()))
            .flatMap(root -> Optional.ofNullable(answeredAt(root.flow(), handoffRows(root.first().id()).stream().map(ConnectorAction::handoff).toList()))
                .filter(at -> at.isAfter(since)).map(at -> Map.entry(at, new PriorPayment(root.flow(), leftAt(root.first().id(), at) ? PriorPayment.Said.LEFT : PriorPayment.Said.PAID))).stream())
            .sorted(Map.Entry.<Instant, PriorPayment>comparingByKey().reversed()).map(Map.Entry::getValue);
        return Stream.of(closed.stream().map(PriorPayment::of), others, boughtPayments(origin).stream().map(PriorPayment::of)).flatMap(payments -> payments).toList();
    }


    /** 같은 대화에서 하루 안에 내역으로 결제를 확인한 결제다. 나중에 확인한 것이 앞이다. 산 상품이 장바구니에 남아 있어도 또 살지 묻지 않게 알리기만 한다. */
    List<PaymentFlow> boughtPayments(AgentExecution origin) {
        Instant since = clock.instant().minus(TELL_WITHIN);
        return roots(origin.userId(), origin.conversationId()).stream().map(PaymentRoot::flow)
            .filter(flow -> flow.phase().confirmed() && flow.confirmedAt() != null && flow.confirmedAt().isAfter(since))
            .sorted(Comparator.comparing(PaymentFlow::confirmedAt).reversed()).toList();
    }


    /** 그때의 응답이 화면을 그만둔 것인가. "결제했어요" 뒤의 본인 확인을 그만두면 묶음은 결과 모름으로 닫힌다. */
    private boolean leftAt(Long rootId, Instant answeredAt) {
        return handoffRows(rootId).stream().map(ConnectorAction::handoff)
            .anyMatch(row -> row.outcome() == HandoffOutcome.STOPPED && answeredAt.equals(row.closedAt()));
    }


    /**
     * 그 하위 작업의 실행과, 그 일의 결과를 받아 전하는 답을 같은 구매로 본다. 답이 새로 맡긴 하위 작업은 함께 부탁한 다른 구매일 수 있어 막지 않는다. 닫은 뒤 사람이 고쳐 다시
     * 시킨 구매는 새 부탁이라 그 뒤에 시작한 실행과 결과 답을 막지 않는다.
     */
    private boolean sameDelegatedPurchase(PaymentRoot root, AgentExecution origin) {
        Long purchase = root.flow().scope().subtaskId();
        if (purchase == null) {
            // 직접 대화는 할 일을 닫아도 이어 가는 답이 없고, 한 질문에 상품이 여럿일 수 있어 여기서 막지 않는다
            return false;
        }
        if (origin.subtaskId() != null) {
            return purchase.equals(origin.subtaskId()) && !correctedAfter(origin, root.flow().stoppedAt());
        }
        // 결과 답을 이어 간 실행은 결과를 전하던 처음 실행으로 본다
        return subtasks.findById(purchase).filter(task -> firstRuns(origin).stream()
            .filter(run -> !task.queuedAt().isAfter(root.flow().stoppedAt()) || run.startedAt().isBefore(task.queuedAt()))
            .anyMatch(run -> deliveredTasks(run).stream().anyMatch(found -> found.id().equals(purchase)))).isPresent();
    }


    /** 응답한 뒤 사람이 하위 작업을 고쳐 다시 줄 세웠고, 그 뒤에 시작한 실행인가. 줄 선 시각 앞의 실행은 옛 지시의 것이다. */
    private boolean correctedAfter(AgentExecution origin, Instant answeredAt) {
        return origin.subtaskId() != null && subtasks.findById(origin.subtaskId()).filter(PaymentFlows::corrected).map(DelegatedSubtask::queuedAt)
            .filter(queued -> queued.isAfter(answeredAt) && !origin.startedAt().isBefore(queued)).isPresent();
    }


    /** 사람이 고쳐 다시 줄 세운 일인가. 새로 맡긴 일은 만들 때, 계획은 시작할 때 처음 줄을 서므로 고친 것이 아니다. */
    private static boolean corrected(DelegatedSubtask task) {
        return task.queuedAt().isAfter(task.createdAt()) && !task.queuedAt().equals(task.startRequestedAt());
    }


    /** "지금 하기" 로 다시 여는 중에 사람이 할 일을 닫았는데 닫힘 사건이 아직 묶음을 끝내지 않은 사이인가. */
    private boolean todoClosedWhileReopening(PaymentFlow flow) {
        return flow.phase() == PaymentPhase.REOPENING && flow.resumed() && flow.followUpId() != null && !followUps.isOpen(flow.followUpId());
    }


    /**
     * 다시 여는 중에 사람이 마치거나 그만둔 시각이다. 할 일을 닫아 끝난 묶음은 그 시각을 적어 둔다. 그 밖에는 넘기기 줄로 안다. 새 주문서를 넘겼으면 앞 넘기기가 대체되거나 미뤄져
     * 있으므로, 모든 넘기기를 사람이 닫았을 때만 다시 여는 중의 응답이다.
     */
    private Optional<Instant> reopeningAnsweredAt(PaymentRoot root) {
        if (root.flow().stoppedAt() != null) {
            return Optional.of(root.flow().stoppedAt());
        }
        List<ConnectorAction> handed = handoffRows(root.first().id());
        return handed.stream().allMatch(row -> row.handoff().outcome() == HandoffOutcome.DONE || row.handoff().outcome() == HandoffOutcome.STOPPED)
            ? handed.stream().map(row -> row.handoff().closedAt()).max(Instant::compareTo) : Optional.empty();
    }


    private List<ConnectorAction> handoffRows(Long rootId) {
        return actions.findByPaymentRootIdOrderByIdAsc(rootId).stream().filter(row -> row.handoff() != null).toList();
    }


    /**
     * 주문서 묶음의 지금 시도에서 사람이 이미 응답했는가. "결제했어요" 뒤에 추가 인증을 넘겨 새 줄이 생겨도 앞선 응답은 남는다. 할 일로 내렸다가 "지금 하기" 로 다시 시작했으면 내리기
     * 전의 응답은 세지 않는다.
     */
    private boolean answeredSheet(Long rootId) {
        List<ConnectorAction> handed = handoffRows(rootId);
        for (int i = handed.size() - 1; i >= 0 && handed.get(i).handoff().outcome() != HandoffOutcome.DEFERRED; i--) {
            if (answered(handed.get(i))) {
                return true;
            }
        }
        return false;
    }


    /** 처음 구매를 부탁한 질문과 서버가 이 구매에 받은 답을 같은 구매로 본다. 이어 가거나 다시 답해도 이 관계를 따른다. */
    private boolean samePurchaseQuestion(PaymentRoot root, AgentExecution origin) {
        List<AgentExecution> asked = firstRuns(origin);
        return purchaseRuns(root, origin).flatMap(source -> firstRuns(source).stream())
            .anyMatch(source -> asked.stream().anyMatch(run -> Objects.equals(source.id(), run.id())
                || run.questionMessageId() != null && Objects.equals(source.questionMessageId(), run.questionMessageId())));
    }


    private Stream<AgentExecution> purchaseRuns(PaymentRoot root, AgentExecution origin) {
        return Stream.concat(Stream.ofNullable(root.first().originExecutionId()), root.flow().answers().answerExecutionIds().stream())
            .map(executions::findById).flatMap(Optional::stream).filter(run -> sameConversation(run, origin));
    }


    /**
     * 그 실행이 하던 일을 처음 부탁받은 실행이다. 카드 글이나 질문 없는 이어 가기로 연 실행은 저장해 둔 앞 실행을 끝까지 따라간다. 서로 다른 일의 카드 글이 합쳐졌으면 여럿이고,
     * 이어 가지 않은 실행이면 자기 트리의 루트다. 카드 단추는 루트 번호를, 서버가 닫는 길은 카드를 띄운 자식 번호를 저장하므로 실행마다 루트로 맞춘다. 실행 번호는 화면이 보낸 값일 수 있어 같은
     * 사용자의 같은 대화에서 먼저 돈 실행만 따라간다.
     */
    private List<AgentExecution> firstRuns(AgentExecution run) {
        AgentExecution root = treeRoot(run);
        List<AgentExecution> before = continuedIds(root).stream().filter(id -> id < root.id()).map(executions::findById).flatMap(Optional::stream)
            .filter(found -> sameConversation(found, root)).toList();
        return before.isEmpty() ? List.of(root) : before.stream().flatMap(found -> firstRuns(found).stream()).toList();
    }


    /** 직접 대화의 답이 다른 에이전트에게 맡긴 실행이면 그 답의 실행이다. 하위 작업은 그 번호로 구매를 가리므로 자기 자신으로 둔다. */
    private AgentExecution treeRoot(AgentExecution run) {
        return run.subtaskId() != null || run.treeRootId().equals(run.id()) ? run
            : executions.findById(run.treeRootId()).filter(root -> sameConversation(root, run)).orElse(run);
    }


    private static boolean sameConversation(AgentExecution one, AgentExecution other) {
        return one.userId().equals(other.userId()) && Objects.equals(one.conversationId(), other.conversationId());
    }


    private Set<Long> continuedIds(AgentExecution run) {
        return continuedRuns.idsOf(run);
    }


    /** 그 화면을 넘긴 요청과 다른 사용자 질문에서 온 실행인가. 어느 쪽이든 질문을 모르면 거짓이다. */
    boolean otherRequest(ConnectorAction handed, AgentExecution caller) {
        Long asked = handed.originExecutionId() == null ? null : executions.findById(handed.originExecutionId()).map(this::questionOf).orElse(null);
        Long current = questionOf(caller);
        return asked != null && current != null && !asked.equals(current);
    }


    private Long questionOf(AgentExecution execution) {
        if (execution.questionMessageId() != null || Objects.equals(execution.treeRootId(), execution.id())) {
            return execution.questionMessageId();
        }
        return executions.findById(execution.treeRootId()).map(AgentExecution::questionMessageId).orElse(null);
    }


    /**
     * 그 범위에서 사람에게 넘겼거나, 구매가 맡은 탭에서 누구든 넘긴 주문서다. 하위 작업이 쉬는 동안 대화의 비서가 같은 탭을 넘길 수 있어 탭으로도 찾는다. 넘긴 줄을 찾지 못하면 언제
     * 돌려받았는지 몰라 어느 승인보다도 나중으로 둔다.
     */
    List<HandedScreen> sheets(Long userId, PaymentFlow.Scope scope, LastChoice choice) {
        var scoped = roots(userId, scope.conversationId()).stream().filter(root -> root.flow().scope().equals(scope));
        var onTabs = actions.findPaymentRootIdsOnTabs(userId, tabsOf(choice)).stream().flatMap(id -> peek(id).stream())
            .filter(root -> !root.flow().scope().equals(scope));
        return Stream.concat(scoped, onTabs).filter(root -> root.flow().kind() == PaymentKind.ORDER_SHEET)
            .map(root -> new HandedScreen(root.flow().orderSince(),
                handedRow(root.first().id(), root.flow()).map(row -> Optional.ofNullable(row.handoff().closedAt())).orElse(Optional.of(Instant.MAX)).orElse(null),
                root.flow().phase() == PaymentPhase.STOPPED))
            .toList();
    }


    /** 구매가 맡은 탭과 맡았다가 놓은 탭이다. 아직 맡은 탭이 없으면 비어 있다. */
    static Set<String> tabsOf(LastChoice choice) {
        var tabs = new HashSet<>(choice.pastTabs());
        if (choice.tab() != null) {
            tabs.addAll(List.of(choice.tab().first(), choice.tab().current()));
        }
        return tabs;
    }


    /** 앞선 승인으로 다시 제출하면 안 되는가. 넘긴 주문서를 아직 돌려받지 않았거나 승인한 뒤에 돌려받았으면 사람이 거기서 결제했을 수 있다. */
    private boolean sheetHanded(PaymentRoot locked) {
        var flow = locked.flow();
        var offerId = flow.choice().current().offerId();
        var choice = choices.choice(locked.first().userId(), offerId).orElse(null);
        var cardCreatedAt = choices.createdAt(locked.first().userId(), offerId).orElse(null);
        return choice == null || sheets(locked.first().userId(), flow.scope(), choice).stream()
            .anyMatch(sheet -> sheet.returnedAt() == null || sheet.mayHavePaid(choice, cardCreatedAt));
    }


    /** 결제 뒤 정리를 이어 간 turn 이 끝나면 화면을 다시 판단한다. turn 을 닫는 스레드를 붙잡지 않게 판단 실행기에서 돈다. */
    @PostConstruct
    void listenToTurnClose() {
        turns.addCloseListener(closed -> executor.submit(() -> wrapTurnEnded(closed.conversationId())));
    }


    /** 하위 작업의 실행은 turn 이 아니라 맡긴 실행으로 끝난다. 하위 작업의 상태를 저장한 뒤 정리의 끝을 판단한다. */
    @EventListener
    public void onSubtaskSettled(SubtaskDelegationSettled event) {
        executor.submit(() -> {
            Long subtaskId = subtaskExecutions.findSubtaskId(event.executionId());
            if (subtaskId != null) {
                wrapSubtaskEnded(subtaskId);
            }
        });
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void authHanded(ConnectorAction approval, Instant firstClaim, Instant now) {
        if (approval.paymentRootId() == null) {
            PaymentFlow.Scope scope = scopeOf(approval);
            approval.joinPayment(null);
            seal(approval, PaymentFlow.authentication(scope, firstClaim == null ? now : firstClaim, approval.id()), now);
            approval.restartPaymentClock(now);
            return;
        }
        // 이미 묶음에 든 승인 줄이다. 다시 누르기나 새 승인 카드의 결제가 다시 본인 확인을 요구했다
        lock(approval.paymentRootId()).ifPresent(locked -> {
            PaymentPhase phase = locked.flow().phase();
            if ((phase == PaymentPhase.RESUBMITTING || phase == PaymentPhase.REAPPROVING)
                && Objects.equals(locked.flow().attemptActionId(), approval.id())) {
                seal(locked.first(), locked.flow().handed(null), now);
                locked.first().restartPaymentClock(now);
            }
        });
    }


    /**
     * 주문서 넘기기를 묶음으로 만든다. 같은 범위에 다시 열기를 기다리는 묶음이 있으면 그 묶음의 새 넘기기로 붙이고 앞 넘기기를 {@code SUPERSEDED} 로 닫는다. 비서가 그 묶음과 다른
     * 주문이라고 밝혔으면 새 묶음으로 만들고, 다시 열던 묶음은 이 결제가 끝난 뒤 이어 가게 한다.
     *
     * @param besidesReopening 다시 여는 결제와 다른 주문이라고 밝혔는가
     * @return 다시 연 주문서가 처음과 다르면 다른 점을 말하는 글. 없으면 빈 값
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> orderSheetHanded(ConnectorAction handoff, PaymentSheet sheet, boolean besidesReopening, Instant now) {
        PaymentFlow.Scope scope = scopeOf(handoff);
        List<PaymentRoot> reopening = roots(handoff.userId(), scope.conversationId()).stream()
            .filter(found -> found.flow().kind() == PaymentKind.ORDER_SHEET && found.flow().phase() == PaymentPhase.REOPENING && found.flow().scope().equals(scope))
            .flatMap(found -> lock(found.first().id()).stream()).filter(found -> found.flow().phase() == PaymentPhase.REOPENING).toList();
        if (besidesReopening || reopening.isEmpty()) {
            handoff.joinPayment(null);
            seal(handoff, PaymentFlow.orderSheet(scope, now, sheet), now);
            handoff.restartPaymentClock(now);
            reopening.forEach(locked -> readAfterOtherSheet(locked, handoff.originExecutionId(), now));
            return Optional.empty();
        }
        PaymentRoot locked = reopening.getFirst();
        Long rootId = locked.first().id();
        List<ConnectorAction> previous = openHandoffs(rootId);
        PaymentFlow flow = locked.flow();
        handoff.joinPayment(rootId);
        actions.saveAndFlush(handoff);
        previous.forEach(row -> handoffs.close(row, false, HandoffOutcome.SUPERSEDED));
        ConnectorAction first = actions.findById(rootId).orElseThrow();
        seal(first, flow.handed(sheet), now);
        first.restartPaymentClock(now);
        return differences(flow.orderSheet(), sheet);
    }


    /**
     * 주문서를 다시 여는 사이 다른 주문서를 먼저 넘겼다. 비서가 다른 주문이라고 잘못 밝혔으면 사람이 그 화면에서 이 주문을 결제할 수 있다. 앞서 주문이 없다고 본 내역으로 다시 열지 않고,
     * 넘긴 결제가 끝난 뒤 내역부터 새로 읽게 한다.
     *
     * @param executionId 다른 주문서를 넘긴 실행
     */
    private void readAfterOtherSheet(PaymentRoot locked, Long executionId, Instant now) {
        startLookup(locked, locked.flow().resumed() ? PaymentEntry.RESUME : PaymentEntry.OPEN, now);
        PaymentFlow reading = codec.open(locked.first()).orElseThrow();
        afterCommit(() -> continuations.told(locked.first().id(), reading, executionId));
    }


    /**
     * 승인 카드가 없는 결제에서 사람이 결제 단추를 누른 뒤 따로 남은 본인 확인 화면을 넘겼다(설계 DECISION15). 같은 범위에서 결제 뒤 정리 중인 주문서 묶음이
     * 있으면 그 묶음의 두 번째 넘기기로 붙이고, 없으면 요약 없는 주문서 묶음을 새로 만든다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void verifyHanded(ConnectorAction handoff, Instant now) {
        PaymentFlow.Scope scope = scopeOf(handoff);
        Optional<PaymentRoot> wrapping = roots(handoff.userId(), scope.conversationId()).stream()
            .filter(found -> found.flow().kind() == PaymentKind.ORDER_SHEET && found.flow().scope().equals(scope))
            .filter(found -> found.flow().phase() == PaymentPhase.WRAPPING)
            .findFirst()
            .flatMap(found -> lock(found.first().id()))
            .filter(found -> found.flow().phase() == PaymentPhase.WRAPPING);
        if (wrapping.isEmpty()) {
            handoff.joinPayment(null);
            seal(handoff, PaymentFlow.orderSheet(scope, now, null), now);
            handoff.restartPaymentClock(now);
            return;
        }
        handoff.joinPayment(wrapping.get().first().id());
        actions.saveAndFlush(handoff);
        seal(wrapping.get().first(), wrapping.get().flow().handed(null), now);
        wrapping.get().first().restartPaymentClock(now);
    }


    @Override
    public FinishResult finished(ConnectorAction handoff, boolean done) {
        return finish(handoff, done ? Answer.DONE : Answer.STOP);
    }


    @Override
    public FinishResult givenBack(ConnectorAction handoff) {
        return finish(handoff, Answer.GIVEN_BACK);
    }


    private FinishResult finish(ConnectorAction handoff, Answer answer) {
        if (handoff.paymentRootId() == null) {
            return FinishResult.ALREADY_CLOSED;
        }
        // 배포가 끊길 일이 없다고 답한 뒤에는 카드를 닫지 않고 거절한다. 카드가 남아 다시 뜬 뒤 사람이 다시 누른다
        Admission admission = intake.admitFollowUp()
            .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_UPDATING, "the service is updating"));
        try (admission) {
            return finishAdmitted(handoff, answer);
        }
    }


    /** 사람이 결제 넘기기를 닫은 방법이다. */
    private enum Answer {
        /** 끝냈다고 눌렀다. 화면을 판단하고 남은 확정 단추를 누를 수 있다. */
        DONE,
        /** 그만두겠다고 눌렀다. */
        STOP,
        /** 브라우저를 돌려줬다. 응답은 남기고 내역만 읽는다. */
        GIVEN_BACK
    }


    /** 카드를 닫기 전부터 결과를 확인할 실행을 보낼 때까지 그 일의 브라우저 차례 자리를 지킨다. 화면 판단을 맡겼으면 판단이 끝날 때 놓는다. */
    private FinishResult finishAdmitted(ConnectorAction handoff, Answer answer) {
        Optional<PaymentJudgeSeat> held = judgeSeats.hold(handoff.userId(), handoff.originExecutionId());
        boolean[] judging = new boolean[1];
        try {
            return finishHeld(handoff, answer, held, judging);
        } finally {
            if (!judging[0]) {
                held.ifPresent(judgeSeats::release);
            }
        }
    }


    /** @param judging 자리를 화면 판단에 맡겼으면 첫 칸을 참으로 바꾼다. 그 자리는 판단이 끝날 때 놓는다 */
    private FinishResult finishHeld(ConnectorAction handoff, Answer answer, Optional<PaymentJudgeSeat> held, boolean[] judging) {
        Runnable[] after = new Runnable[1];
        FinishResult result = limiter.underUserLock(handoff.userId(), () -> new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(handoff.userId()).orElseThrow();
            PaymentRoot locked = lock(handoff.paymentRootId()).orElse(null);
            ConnectorAction row = actions.findById(handoff.id()).orElseThrow();
            boolean stopSheet = answer == Answer.STOP && locked != null && locked.flow().kind() == PaymentKind.ORDER_SHEET
                && !locked.flow().phase().ended() && row.handoff() != null && row.handoff().closedAt() == null && !verification(row);
            boolean closed = handoffs.close(row, stopSheet, answer == Answer.STOP ? HandoffOutcome.STOPPED : HandoffOutcome.DONE);
            if (!closed || locked == null) {
                return FinishResult.ALREADY_CLOSED;
            }
            Instant now = clock.instant();
            ConnectorAction first = actions.findById(locked.first().id()).orElseThrow();
            PaymentFlow flow = locked.flow();
            if (stopSheet) {
                after[0] = stopOrderSheet(new PaymentRoot(first, flow), now);
                return FinishResult.STOPPED;
            }
            if (flow.kind() == PaymentKind.LAST_CHOICE && (flow.phase() == PaymentPhase.HANDED || flow.phase() == PaymentPhase.CHECKING
                || flow.phase() == PaymentPhase.REOPENING || flow.phase() == PaymentPhase.REAPPROVING)) {
                revokeRetry(new PaymentRoot(first, flow));
                after[0] = startLookup(new PaymentRoot(first, flow), PaymentEntry.FINISH, now);
                return FinishResult.CHECKING;
            }
            boolean reopeningSheet = flow.kind() == PaymentKind.ORDER_SHEET && flow.phase() == PaymentPhase.REOPENING;
            if (reopeningSheet || answer != Answer.DONE && (flow.kind() == PaymentKind.AUTH || flow.kind() == PaymentKind.ORDER_SHEET)
                && (flow.phase() == PaymentPhase.HANDED || flow.phase() == PaymentPhase.CHECKING)) {
                // 제출한 결제는 인증을 그만둬도 결과를 확인하고, 돌려준 결제도 내역만 읽는다. 확정 단추를 누르지 않는다.
                // 주문서를 다시 여는 중이면 앞 화면은 이미 만료로 읽혔다. "결제했어요" 도 화면을 다시 판단하지 않고 내역만 읽는다.
                after[0] = startLookup(new PaymentRoot(first, flow), PaymentEntry.FINISH, now);
                return FinishResult.CHECKING;
            }
            if (flow.phase() == PaymentPhase.HANDED) {
                seal(first, flow.checking(PaymentEntry.FINISH), now);
                after[0] = () -> {
                    judging[0] = true;
                    judgeSeats.submit(handoff.paymentRootId(), held, () -> judgeSafely(handoff.paymentRootId(), handoff.id()));
                };
                return FinishResult.CHECKING;
            }
            PaymentFlow switched = flow.finishedWhileChecking();
            Instant waited = first.paymentWaitSince();
            if (switched != flow) {
                seal(first, switched, now);
            }
            boolean reading = flow.phase() == PaymentPhase.LOOKUP && flow.lookup() != null && flow.lookup().entry() == PaymentEntry.OPEN;
            after[0] = () -> {
                // 카드를 열 때 시작한 판단이 아직 돌면 그 판단이 이 마침을 처리한다. 그때까지 자리를 지킨다
                judging[0] = held.filter(seat -> judgeSeats.join(handoff.paymentRootId(), seat)).isPresent();
                if (reading) {
                    continuations.finishedWhileReading(handoff.paymentRootId(), waited);
                }
            };
            return FinishResult.CHECKING;
        }));
        if (after[0] != null) {
            after[0].run();
        }
        return result;
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean abandoned(ConnectorAction handoff, boolean releaseTab, HandoffOutcome outcome) {
        Long rootId = handoff.paymentRootId();
        lockWithUser(rootId);
        if (!handoffs.close(handoff, releaseTab, outcome)) {
            return false;
        }
        // 닫기의 일괄 갱신이 영속성 문맥을 비웠다. 잠그기 전에 올라와 있던 옛 상태가 아니라 지금 상태를 본다
        lock(rootId).filter(locked -> submittedVerification(locked.flow(), handoff)).ifPresent(locked -> {
            close(locked, false, clock.instant());
            log.info("인증을 기다리던 일을 그만둬 결제 묶음을 결과 모름으로 닫음 rootId={} phase={}", rootId, locked.flow().phase());
        });
        return true;
    }


    /** 이미 제출한 결제의 인증 화면을 사람이 쥐고 있거나, 그 화면을 연 직후의 판단이 도는 중인가. 승인 줄의 인증은 승인 줄을 끝내는 쪽이 묶음도 닫는다. */
    private boolean submittedVerification(PaymentFlow flow, ConnectorAction handoff) {
        boolean submitted = flow.kind() == PaymentKind.LAST_CHOICE || flow.kind() == PaymentKind.ORDER_SHEET && verification(handoff);
        return submitted && (flow.phase() == PaymentPhase.HANDED || flow.phase() == PaymentPhase.CHECKING);
    }


    /** 직접 결제 뒤의 추가 인증은 주문서 묶음에 속한다. 서버가 저장한 인증 안내로 구분한다. 안내를 풀지 못하면 제출 여부를 단정하지 않는다. */
    boolean verification(ConnectorAction row) {
        String note = bodies.handoffNote(row);
        return PaymentHandoffService.VERIFY_NOTE.equals(note) || row.handoff().note() != null && note == null;
    }


    /** 카드 닫힘 사건이 이어 가기를 청하기 전에 같은 사용자 잠금에서 하위 작업과 의존 줄을 그만둔다. */
    private Runnable stopOrderSheet(PaymentRoot locked, Instant now) {
        Long userId = locked.first().userId();
        Long subtaskId = locked.flow().scope().subtaskId();
        StoppedSubtasks stopped = subtaskId == null ? null : scheduler.stopSubtaskLocked(userId, subtaskId, now);
        if (stopped != null && stopped.approvedRunning()) {
            throw new ApiException(ErrorCode.CONNECTOR_ACTION_EXECUTING, "an approved action of this subtask is running");
        }
        // 하위 작업의 일괄 갱신이 영속성 문맥을 비웠으므로 묶음 첫 줄을 다시 읽는다.
        ConnectorAction first = actions.findById(locked.first().id()).orElseThrow();
        stop(new PaymentRoot(first, locked.flow()), now);
        Long conversationId = first.conversationId();
        var saved = notices.save(conversationId, "결제는 하지 않고 그만뒀어요.");
        return () -> {
            if (stopped != null) {
                scheduler.cleanUpStopped(userId, stopped);
            }
            saved.ifPresent(message -> notices.publish(conversationId, message));
        };
    }


    /**
     * 넘겨받은 화면을 열거나 접었다. 결제 묶음의 열린 넘기기를 열면 묶음이 {@code HANDED} 일 때만 화면 판단을 시작한다.
     *
     * @throws ApiException 그 대화의 넘기기가 아니면 {@code CONVERSATION_NOT_FOUND}
     */
    public void view(Long userId, Long conversationId, UUID handoffId, boolean opened) {
        ConnectorAction handoff = actions.findByPublicId(handoffId)
            .filter(found -> Objects.equals(found.userId(), userId) && Objects.equals(found.conversationId(), conversationId))
            .filter(found -> found.handoff() != null && found.handoff().need() != null)
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "conversation not found"));
        if (handoff.paymentRootId() == null || handoff.handoff().closedAt() != null || !PaymentBundleHandoffs.paymentStep(handoff)) {
            return;
        }
        // 배포가 끊길 일이 없다고 답한 뒤에는 판단을 시작하지 않고 HANDED 로 둔다. 다시 뜬 뒤 사람이 다시 열면 판단한다. 시계와 열었다는 표시는 그대로 적는다
        Optional<Admission> admitted = opened ? intake.admitFollowUp() : Optional.empty();
        try {
            Boolean judge = new TransactionTemplate(transactionManager).execute(status -> {
                users.findByIdForUpdate(userId).orElseThrow();
                PaymentRoot locked = lock(handoff.paymentRootId()).orElse(null);
                if (locked == null || locked.flow().phase().ended() || locked.flow().phase() == PaymentPhase.DEFERRED) {
                    return false;
                }
                Instant now = clock.instant();
                if (locked.flow().kind() == PaymentKind.LAST_CHOICE
                    && openHandoffs(locked.first().id()).stream().noneMatch(row -> row.id().equals(handoff.id()))) {
                    return false;
                }
                if (!opened) {
                    // 접었다. 다시 알림 시계를 처음부터 센다(스펙 REQ7)
                    if (locked.flow().phase() == PaymentPhase.HANDED || locked.flow().phase() == PaymentPhase.CHECKING) {
                        locked.first().restartPaymentClock(now);
                    }
                    return false;
                }
                // 열었다. 시계를 멈추고 한 번이라도 열었다고 적는다(설계 DECISION33)
                locked.first().restartPaymentClock(null);
                if (locked.flow().phase() == PaymentPhase.HANDED && admitted.isPresent()) {
                    seal(locked.first(), locked.flow().viewed().checking(PaymentEntry.OPEN), now);
                    return true;
                }
                if (!locked.flow().opened()) {
                    codec.seal(locked.first(), locked.flow().viewed(), locked.first().paymentWaitSince());
                }
                return false;
            });
            if (Boolean.TRUE.equals(judge)) {
                judgeSeats.submit(handoff.paymentRootId(), Optional.empty(), () -> judgeSafely(handoff.paymentRootId(), handoff.id()));
            }
        } finally {
            admitted.ifPresent(Admission::close);
        }
    }


    /**
     * 만료를 확인한 뒤 비서가 일하는 사이에 사람이 그 결제 카드의 화면을 열었다. 거기서 결제할 수 있으므로 내역 읽기를 새 번호로 다시 시작해 앞서 읽은 내역의 보고를 버린다. 다시 열던
     * 중이었다는 사실({@code retried})은 남긴다. 그 사이 사람이 마쳤다고 하면 이미 돌던 답의 주문서를 거절해야 한다. 이어 가는 일은 화면을 닫을 때 시킨다.
     */
    void screenOpened(UUID card) {
        ConnectorAction handoff = actions.findByPublicId(card).orElse(null);
        if (handoff == null || handoff.paymentRootId() == null) {
            return;
        }
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            PaymentRoot locked = lockWithUser(handoff.paymentRootId()).orElse(null);
            if (locked == null || openHandoffs(locked.first().id()).stream().noneMatch(row -> row.publicId().equals(card))) {
                return;
            }
            PaymentFlow flow = locked.flow();
            Instant now = clock.instant();
            if (flow.phase() == PaymentPhase.REAPPROVING) {
                // 화면을 닫으면 새 승인 카드를 준비하라고 다시 알린다. 카드가 붙었으면 기다림 시각이 그 카드의 만료 시각이라 덮지 않는다
                if (!flow.reapprovalCard()) {
                    // 사람이 앞 화면에서 결제할 수 있어, 앞 시도가 결제되지 않았다고 본 기록을 지우고 연 때를 남긴다. 새로 승인한 결제는 내역을 다시 확인한 뒤에 보낸다({@link OrderChecks})
                    seal(locked.first(), flow.viewed(now), now);
                }
            } else if (flow.phase() == PaymentPhase.REOPENING || flow.phase() == PaymentPhase.LOOKUP && flow.lookup().entry() == PaymentEntry.OPEN) {
                // 마지막 선택의 앞선 승인은 거둔다. 내역에 주문이 없으면 새로 고르게 한다
                revokeRetry(locked);
                startLookup(locked, PaymentEntry.OPEN, now);
            }
        });
    }


    /**
     * 비서가 읽은 주문 내역을 받는다(설계 「내역 대조」 의 들어온 길 표). {@code lookupId} 가 있으면 묶음이 그 번호로 내역을 기다릴 때만 받고, 없으면 대화의
     * "다시 찾기" 로 보아 같은 범위의 가장 최근 결과 모름 인증 묶음을 고른다.
     *
     * @param executionId 보고한 실행. 그 실행의 대화와 하위 작업이 묶음 범위와 같아야 한다
     * @return 비서가 할 일 하나를 말하는 도구 결과 글
     */
    public String report(Long userId, Long conversationId, Long executionId, UUID lookupId, PaymentOrderReport report) {
        Instant receivedAt = clock.instant();
        Long subtaskId = executionId == null ? null : subtaskExecutions.findSubtaskId(executionId);
        PaymentFlow.Scope scope = new PaymentFlow.Scope(subtaskId, conversationId);
        PaymentPhase expected = lookupId == null ? PaymentPhase.UNKNOWN : PaymentPhase.LOOKUP;
        // 1. 보고를 기다리는 묶음을 고르고, 판정 없이 정해지는 결과나 판정 재료를 만든다
        ReportTarget target = new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            Optional<PaymentRoot> found = roots(userId, conversationId).stream()
                .filter(root -> !ConnectorManifests.unavailable(root.first().connectorId()))
                .filter(root -> root.flow().scope().equals(scope))
                .filter(root -> lookupId == null
                    ? root.flow().phase() == PaymentPhase.UNKNOWN && root.flow().kind() != PaymentKind.ORDER_SHEET
                    : root.flow().phase() == PaymentPhase.LOOKUP && root.flow().lookup() != null
                        && lookupId.equals(root.flow().lookup().lookupId()))
                .findFirst();
            PaymentRoot locked = found.flatMap(root -> lock(root.first().id())).filter(root -> waitsFor(root, expected, lookupId)).orElse(null);
            if (locked == null) {
                return ReportTarget.reply(ignored(userId, scope, lookupId));
            }
            Instant now = clock.instant();
            Long rootId = locked.first().id();
            boolean choice = locked.flow().kind() == PaymentKind.LAST_CHOICE;
            if (choice && !currentExecution(subtaskId, executionId)) {
                return ReportTarget.reply(REPORT_IGNORED);
            }
            if (choice && lookupId == null) {
                // 대화에서 다시 찾기를 요청해도 번호 없는 보고는 증거로 쓰지 않는다. 조회만 다시 열고 재시도하지 않는다.
                var lookup = new PaymentFlow.Lookup(UUID.randomUUID(), EnumSet.allOf(PaymentOrderReport.Source.class), PaymentEntry.FINISH, now, false);
                var requested = locked.flow().lookingUp(lookup);
                seal(locked.first(), requested, now);
                return ReportTarget.reply(PaymentContinuations.instruction(requested, serviceTime.zone()));
            }
            List<PaymentApproval> opened = choice ? List.of() : approvals.of(rootId);
            PaymentSites sites = choice ? sites(userId, locked.flow().choice(), subtaskId, locked.flow().lookup().startedAt()) : PaymentSites.NONE;
            // 주문서 묶음은 주문 내역만 읽으라고 시켰다. 비서가 읽지 않은 결제 내역까지 적어도 찾은 주문을 버리지 않는다
            PaymentOrderReport read = locked.flow().answers().without(locked.flow().kind() == PaymentKind.ORDER_SHEET ? report.ordersOnly() : report);
            // 결제 전에 사용자가 다른 주문이라고 고른 줄은 이번 결제가 아니다. 판정에서만 빼고, 읽었는지와 중복 결제일 수 있는지는 빼기 전의 보고로 본다
            ToldOther told = choice ? doubts.toldOther(subtaskId).orElse(null) : null;
            PaymentOrderReport judged = told == null || doubts.recheckingChangedAnswer(subtaskId, locked.flow().lookup().startedAt()) ? read : read.without(told::includes);
            boolean onlyTold = judged.orders().isEmpty() && !read.orders().isEmpty();
            Optional<PaymentOrderMatch.Result> settled = PaymentOrderMatch.settled(locked.flow(), opened, judged)
                .or(() -> onlyTold ? Optional.of(PaymentOrderMatch.Result.AMBIGUOUS) : Optional.empty());
            return new ReportTarget(null, judged, read, told, rootId, opened, sites, settled.orElse(null), settled.isPresent() ? null
                : PaymentOrderMatch.expected(locked.flow(), opened, sites, List.of(), serviceTime.zone()),
                executionId != null ? executionId : locked.first().originExecutionId());
        });
        if (target.reply() != null) {
            return target.reply();
        }
        // 2. 같은 주문인지는 판정 모델이 정한다. 판정은 트랜잭션 밖에서 돈다
        PaymentOrderVerdict verdict = target.settled() != null ? PaymentOrderVerdict.settled(target.settled())
            : orderJudge.judge(userId, target.judgeExecutionId(), target.expected(), target.report(), serviceTime.zone());
        // 3. 다시 잠가 같은 조회를 아직 기다릴 때만 적는다(rule-68)
        Runnable[] after = new Runnable[1];
        String reply = new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            if (verdict.unanswered() && stops.stopped(target.judgeExecutionId())) {
                // 묶음은 그대로 둔다. 기다리던 확인은 시간 제한이 닫는다
                log.info("판정을 다시 묻는 사이 사람이 일을 멈춰 보고를 반영하지 않는다 userId={} rootId={}", userId, target.rootId());
                return REPORT_STOPPED;
            }
            PaymentRoot locked = lock(target.rootId()).filter(root -> waitsFor(root, expected, lookupId)).orElse(null);
            boolean choice = locked != null && locked.flow().kind() == PaymentKind.LAST_CHOICE;
            if (locked == null || choice && !currentExecution(subtaskId, executionId)) {
                return ignored(userId, scope, lookupId);
            }
            Instant now = clock.instant();
            PaymentOrderMatch.Result result = PaymentOrderMatch.accepted(locked.flow(), target.approvals(), target.report(), verdict.result(),
                verdict.matchedLine(), verdict.matchedOrder(), receivedAt, serviceTime.zone());
            boolean twin = PaymentOrderMatch.twin(locked.flow(), target.approvals(), target.report(), verdict.result(), verdict.matchedLine(), verdict.matchedOrder());
            boolean limited = !twin && verdict.result() == PaymentOrderMatch.Result.FOUND && result == PaymentOrderMatch.Result.AMBIGUOUS;
            boolean found = result == PaymentOrderMatch.Result.FOUND || result == PaymentOrderMatch.Result.PAYMENT_FOUND;
            boolean maybeTold = target.told() != null && found && !target.told().apartFrom(verdict.line(target.report()), locked.flow().choice().current().sentAt());
            boolean toldNone = target.told() != null && result == PaymentOrderMatch.Result.NONE && !doubts.recheckingChangedAnswer(subtaskId, locked.flow().lookup().startedAt());
            if (maybeTold || toldNone) {
                // 사용자가 잘못 골랐으면 그 주문이 이번 결제다. 그 줄이 보이지 않아도 없다고 보고 다시 결제하는 길로 가지 않는다
                result = PaymentOrderMatch.Result.AMBIGUOUS;
            }
            PaymentFlow.Lookup lookup = lookupId == null ? null : locked.flow().lookup();
            if (lookup != null && !locked.flow().timeAsked() && target.settled() == null && !limited && !twin && result == PaymentOrderMatch.Result.AMBIGUOUS
                && target.report().dateOnlySince(LocalDate.ofInstant(locked.flow().orderSince(), serviceTime.zone()))) {
                // 같은 번호로 계속 기다린다. 되묻기는 이 시도에서 한 번뿐이다
                List<PaymentOrderReport.Line> maybe = PaymentOrderMatch.toAsk(locked.flow(), target.approvals(), target.report(), verdict.result(), serviceTime.zone());
                seal(locked.first(), locked.flow().askedTime(maybe, serviceTime.zone()), now);
                log.info("결제 내역의 시각을 되묻는다 userId={} rootId={}", userId, target.rootId());
                return REPORT_ASK_TIME;
            }
            // 앞 보고에서 이번 결제일 수 있던 주문이다. 고쳐 적은 보고만으로 없다고 보고 다시 결제하는 길로 가지 않는다. 사용자가 답하지 않은 줄이 사라졌으면 같다
            boolean notRuledOut = lookup != null && result == PaymentOrderMatch.Result.NONE
                && (locked.flow().timeAsked() || !locked.flow().answers().missingFrom(target.report().orders(), serviceTime.zone()).isEmpty());
            if (notRuledOut) {
                result = PaymentOrderMatch.Result.AMBIGUOUS;
            }
            log.info("결제 내역 대조 userId={} rootId={} result={} judged={} verdict={} limited={}", userId, target.rootId(), result,
                target.settled() == null, verdict.result(), limited);
            var line = verdict.line(target.report());
            Long approvedKrw = approvedKrw(userId, locked.flow(), line, verdict.matchedOrder());
            String text = lookupId == null ? searchAgain(locked, result, line, target.read(), approvedKrw, now)
                : lookedUp(locked, result, line, target.read(), approvedKrw, target.sites().paidAttempt(result, verdict.matchedOrder(), verdict.matchedSite()),
                    result == PaymentOrderMatch.Result.AMBIGUOUS
                        ? PaymentOrderMatch.toAsk(locked.flow(), target.approvals(), target.report(), verdict.result(), serviceTime.zone()) : List.of(),
                    now, executionId, after);
            if (twin) {
                return text + "\n" + REPORT_TWIN;
            }
            if (limited) {
                return text + "\n" + REPORT_OVER_APPROVED;
            }
            if (maybeTold) {
                return text + "\n" + REPORT_TOLD_OTHER;
            }
            if (toldNone) {
                return text + "\n" + REPORT_TOLD_NONE;
            }
            if (notRuledOut) {
                return text + "\n" + REPORT_NOT_RULED_OUT;
            }
            if (verdict.result() == PaymentOrderMatch.Result.NONE && result == PaymentOrderMatch.Result.AMBIGUOUS) {
                // 서버가 뒤집은 판정이다. 모델이 적은 "없다" 는 이유를 주면 비서가 결제되지 않았다고 전할 수 있다
                return text + "\n" + REPORT_MAYBE_PAID;
            }
            return result == PaymentOrderMatch.Result.AMBIGUOUS && !verdict.reason().isBlank()
                ? text + "\n애매한 까닭(내역 판정의 글):\n" + ExternalData.wrap(verdict.reason()) : text;
        });
        if (after[0] != null) {
            after[0].run();
        }
        return reply;
    }


    /**
     * 받지 않은 보고의 답이다. 내역 읽기 번호가 이미 닫힌 결제의 것이면 그 결제의 정해진 결과도 적는다. 번호가 없으면 어느 결제의 보고인지 알 수 없어 완료라고는 적지
     * 않고, 결과 모름으로 닫힌 결제가 있을 때만 그 사실을 적는다. 대화의 비서에게는 그 대화의 결제를, 하위 작업에는 그 작업의 결제만 본다. 맞는 결제가 없는 번호면 결과를 적지 않는다.
     */
    private String ignored(Long userId, PaymentFlow.Scope scope, UUID lookupId) {
        List<PaymentFlow> found = roots(userId, scope.conversationId()).stream().map(PaymentRoot::flow).toList();
        if (lookupId == null) {
            return REPORT_IGNORED + (found.stream().anyMatch(flow -> flow.phase() == PaymentPhase.UNKNOWN && (scope.subtaskId() == null || flow.scope().equals(scope)))
                ? " 결과를 확인하지 못한 채 닫힌 결제가 있다. " + PaymentContinuations.UNKNOWN_RULE : "");
        }
        return REPORT_IGNORED + found.stream()
            .filter(flow -> flow.lookup() != null && lookupId.equals(flow.lookup().lookupId())).findFirst()
            .map(flow -> switch (flow.phase()) {
                case DONE -> " 이 결제는 이미 완료로 확인됐다.";
                case PAYMENT_CONFIRMED -> " 이 결제는 이미 완료로 확인됐고 주문 상세만 확인하지 못했다.";
                case UNKNOWN -> " " + flow.submitCountFact() + "이 결제는 결과를 확인하지 못한 채 닫혔다. 사용자가 내역의 주문은 다른 주문이라고 답하기 전에는 다시 결제하거나 구매하지 않는다. " + PaymentContinuations.UNKNOWN_RULE;
                default -> "";
            }).orElse("");
    }


    /** 보고한 실행이 그 하위 작업의 지금 실행인가. 마지막 선택 묶음은 다시 시작하기 전의 실행이 늦게 보낸 보고를 받지 않는다. */
    private boolean currentExecution(Long subtaskId, Long executionId) {
        return executionId != null && subtaskId != null
            && subtasks.findById(subtaskId).filter(task -> executionId.equals(task.currentExecutionId())).isPresent();
    }


    /** 그 묶음이 이 보고를 아직 기다리는가. 번호 없는 보고는 결과 모름 묶음, 번호 있는 보고는 같은 번호로 내역을 기다리는 묶음이다. */
    private static boolean waitsFor(PaymentRoot root, PaymentPhase expected, UUID lookupId) {
        return root.flow().phase() == expected && (lookupId == null || root.flow().lookup() != null && lookupId.equals(root.flow().lookup().lookupId()));
    }


    /**
     * 내역 보고의 대상이다. {@code reply} 가 있으면 판정 없이 그 글로 끝낸다.
     *
     * @param report 그 묶음이 읽으라고 한 내역으로 맞추고, 사용자가 다른 주문이라고 고른 줄을 뺀 보고. 판정에 준다
     * @param read 줄을 빼기 전의 보고
     * @param told 사용자가 다른 주문이라고 고른 주문들. 있으면 주문이 없다는 판정을 받지 않는다. 고른 적이 없으면 null
     * @param approvals 판정 기대값을 만든 승인값. 판정 답의 번호가 이 목록을 가리킨다
     * @param sites 마지막 선택의 시도와 내역 읽기의 사이트. 다른 묶음은 {@link PaymentSites#NONE}
     * @param settled 판정 없이 정해진 결과. 없으면 {@code expected} 로 판정 모델에 묻는다
     * @param judgeExecutionId 판정을 그 profile 로 돌릴 실행
     */
    private record ReportTarget(String reply, PaymentOrderReport report, PaymentOrderReport read, ToldOther told, Long rootId, List<PaymentApproval> approvals, PaymentSites sites, PaymentOrderMatch.Result settled,
        Map<String, Object> expected, Long judgeExecutionId) {

        static ReportTarget reply(String text) {
            return new ReportTarget(text, null, null, null, null, List.of(), PaymentSites.NONE, null, null, null);
        }
    }


    /** 열 때 확인한 만료와 현재 조회에서 확인한 두 내역의 부재가 함께 있어야 다시 준비한다. */
    private String choiceLookedUp(PaymentRoot locked, PaymentOrderMatch.Result result, Instant now) {
        var flow = locked.flow();
        var first = locked.first();
        var lookup = flow.lookup();
        if (result != PaymentOrderMatch.Result.NONE || flow.retried() || lookup.entry() == PaymentEntry.FINISH) {
            if (lookup.entry() == PaymentEntry.RESUME) {
                redefer(locked, now);
                return REPORT_RESUME_UNCLEAR;
            }
            close(locked, false, now);
            return flow.submitCountFact() + UNKNOWN_NEW_CARD;
        }
        Instant deadline = handedAt(first.id(), flow).map(at -> at.plus(properties.resubmitWithin())).orElse(null);
        if (lookup.entry() == PaymentEntry.OPEN && answeredAttempt(first.id(), flow)) {
            // 사람이 응답한 뒤 같은 시도의 인증 화면이 또 떴다. 새 화면이 만료됐어도 앞선 응답을 따라 다시 보내지 않고, 30분이 지났어도 새 선택을 저절로 띄우지 않는다
            close(locked, false, now);
            return flow.submitCountFact() + UNKNOWN_NEW_CARD;
        }
        doubts.ordersAbsent(flow.scope().subtaskId(), lookup.startedAt());
        // 이번 주문인지 묻던 것이 풀리지 않았으면 다시 준비하지도, 새 카드를 열라고 하지도 않는다
        var doubt = doubts.next(flow.scope().subtaskId());
        boolean retry = doubt.isEmpty() && lookup.entry() == PaymentEntry.OPEN && lookup.withinResubmit() && deadline != null && now.isBefore(deadline)
            && !sheetHanded(locked);
        if (!retry && !awaitingChoice(locked, now)) {
            // 고르지 않고 시간이 지난 앞 카드가 남아 있으면 새 카드를 열지 못한다
            choices.releaseFreshSelection(flow.scope().subtaskId(), first.id());
        }
        choices.recover(first.userId(), flow.choice().current().offerId(), first.id(), now, retry ? deadline : null,
            LastChoice.OrderCheck.of(lookup.lookupId(), lookup.startedAt(), true,
                // 합계를 모르고 보낸 시도의 금액은 내역에서 찾을 금액이 아니다
                flow.choice().current().totalUnread() ? null : new LastChoice.Price(flow.choice().current().orderTotalKrw(), flow.choice().current().chargeKrw())));
        var next = (retry ? flow.withPhase(PaymentPhase.REOPENING) : flow.reapproving()).unpaid(true);
        seal(first, next, now);
        return retry ? REPORT_PAYING_AGAIN
            : doubt.orElseGet(() -> PaymentContinuations.instruction(next, serviceTime.zone()));
    }


    /** 만료 확인과 두 내역 대조를 통과한 상태를 잠금 안에서 한 번만 소비한다. */
    void sendAgain(Long userId, PaymentFlow.Scope scope, Long rootId, ChoicePayment.Attempt attempt, Instant now) {
        var locked = lock(rootId).filter(root -> root.first().userId().equals(userId) && scope.equals(root.flow().scope())).orElseThrow();
        var flow = locked.flow();
        if (flow.phase() == PaymentPhase.REOPENING && handedAt(rootId, flow)
            .filter(at -> now.isBefore(at.plus(properties.resubmitWithin()))).isEmpty()) {
            throw new IllegalStateException("retry expired");
        }
        if (flow.phase() == PaymentPhase.REOPENING && answeredAttempt(rootId, flow)) {
            // 다시 열기는 이전 선택을 그대로 쓴다. 사람이 그 시도의 화면을 하나라도 마쳤거나 그만뒀으면 새 선택 없이 다시 보내지 않는다
            throw new IllegalStateException("handoff already answered");
        }
        var next = flow.sendingAgain(attempt);
        openHandoffs(rootId).forEach(row -> handoffs.close(row, false, HandoffOutcome.SUPERSEDED));
        seal(actions.findById(rootId).orElseThrow(), next, now);
    }


    boolean awaitingChoice(PaymentRoot locked, Instant now) {
        var flow = locked.flow();
        return flow.kind() == PaymentKind.LAST_CHOICE && choices.freshSelectionLive(flow.scope().subtaskId(), locked.first().id(), now);
    }


    /** 새로 받은 선택 카드를 사람이 보고 있는가. {@link #awaitingChoice} 와 달리 비서가 이어 할 차례면 거짓이다. */
    boolean choosing(PaymentRoot locked, Instant now) {
        var flow = locked.flow();
        return flow.kind() == PaymentKind.LAST_CHOICE && choices.freshSelectionWithPerson(flow.scope().subtaskId(), locked.first().id(), now);
    }


    /**
     * 다시 결제하기 전에 사람을 기다리는 중인가. 오른 금액을 확인하거나, 이 결제의 하위 작업이 올린 질문에 답하는 동안이고 앞선 승인의 기한까지다. 내역의 주문이 이번 주문인지 묻는 동안도 같다. 그만둔 하위 작업은 답을
     * 받아도 이어 갈 실행이 없어 세지 않는다.
     */
    boolean awaitingPerson(PaymentRoot locked, Instant now) {
        return reopenedChoice(locked).filter(choice -> choice.awaitingPrice(now) || now.isBefore(choice.expiresAt()) && asks.asking(List.of(subtask(locked)))).isPresent()
            || doubted(locked, now) && asks.asking(List.of(subtask(locked)));
    }


    /** 비서가 다시 이어 가기 시작한 때다. 사람이 오른 금액을 받았거나 질문에 답했으면 그때다. 앞선 승인의 기한이 지났으면 빈 값이다. */
    Optional<Instant> resumedAt(PaymentRoot locked, Instant now) {
        if (doubted(locked, now)) {
            return asks.answeredAt(subtask(locked));
        }
        return reopenedChoice(locked).filter(choice -> now.isBefore(choice.expiresAt()))
            .flatMap(choice -> Stream.concat(Stream.ofNullable(choice.resumeAt()), asks.answeredAt(subtask(locked)).stream()).max(Comparator.naturalOrder()));
    }


    /** 내역의 주문이 이번 주문인지 묻고 새 카드를 열기 전이며, 거둔 승인의 기한이 남았는가. */
    private boolean doubted(PaymentRoot locked, Instant now) {
        var flow = locked.flow();
        return flow.kind() == PaymentKind.LAST_CHOICE && flow.phase() == PaymentPhase.REAPPROVING
            && subtasks.findById(flow.scope().subtaskId()).filter(task -> !task.status().terminal()).isPresent()
            && choices.doubtfulUntil(flow.scope().subtaskId()).filter(now::isBefore).isPresent();
    }


    private DelegatedSubtask subtask(PaymentRoot locked) {
        return subtasks.findById(locked.flow().scope().subtaskId()).orElseThrow();
    }


    private Optional<LastChoice> reopenedChoice(PaymentRoot locked) {
        var flow = locked.flow();
        if (flow.kind() != PaymentKind.LAST_CHOICE || flow.phase() != PaymentPhase.REOPENING
            || subtasks.findById(flow.scope().subtaskId()).filter(task -> !task.status().terminal()).isEmpty()) {
            return Optional.empty();
        }
        return choices.reopened(locked.first().userId(), flow.choice().current().offerId(), locked.first().id());
    }


    void revokeRetry(PaymentRoot locked) {
        var flow = locked.flow();
        if (flow.kind() == PaymentKind.LAST_CHOICE && flow.phase() == PaymentPhase.REOPENING) {
            choices.revokeRetry(locked.first().userId(), flow.choice().current().offerId(), locked.first().id());
        } else if (flow.kind() == PaymentKind.LAST_CHOICE && flow.phase() == PaymentPhase.REAPPROVING) {
            choices.freshSelection(flow.scope().subtaskId(), locked.first().id()).ifPresent(row -> row.closeForStop());
        }
    }


    /**
     * 마지막 선택으로 낸 결제를 내역에서 찾았다. 구매 단계 기록의 실제 결제다. 다른 사이트에서 다시 냈을 수 있어 마지막 시도로 정하지 않고, 어느 사이트의 결제인지
     * 가릴 수 없으면 남기지 않는다({@link PaymentSites#paidAttempt}).
     */
    private void choicePaid(PaymentRoot locked, Optional<Integer> paidAttempt) {
        if (locked.flow().kind() == PaymentKind.LAST_CHOICE) {
            paidAttempt.ifPresentOrElse(index -> choices.paid(locked.first().userId(), locked.flow().choice().attempts().get(index).offerId()),
                () -> log.info("결제한 사이트를 가릴 수 없어 구매 단계를 남기지 않는다 rootId={}", locked.first().id()));
        }
    }


    /**
     * 마지막 선택의 시도마다 낸 사이트와, 이번 내역 읽기에서 비서가 연 사이트다. 내역 읽기는 로그인이나 브라우저 차례로 멈췄다가 새 실행으로 이어질 수 있어 그 하위
     * 작업의 실행을 모두 본다.
     */
    PaymentSites sites(Long userId, ChoicePayment choice, Long subtaskId, Instant since) {
        List<String> attempts = choice.attempts().stream().map(attempt -> choices.site(userId, attempt.offerId()).orElse("")).toList();
        // 브라우저 도구의 끝 줄에는 서버가 다룬 화면의 호스트를 적는다. 모델이 보고한 값이 아니다
        Set<String> read = events.findByExecutionIdInAndEventTypeAndOccurredAtGreaterThanEqual(subtaskExecutions.findIdsOf(subtaskId),
            ExecutionEventType.TOOL_COMPLETED, since).stream()
            .filter(event -> WithheldToolContent.browser(event.toolName()) && !Boolean.TRUE.equals(event.failed()))
            .flatMap(event -> LoginSites.site(event.detail()).stream()).collect(Collectors.toSet());
        return new PaymentSites(attempts, read);
    }


    /**
     * 기다리던 내역 읽기의 결과를 들어온 길대로 적는다.
     *
     * @param line 내역에서 이 주문으로 고른 줄. 고르지 않았으면 null
     * @param report 그 줄이 든 내역 보고
     * @param approvedKrw 그 줄의 금액과 견줄 승인한 금액. 모르면 null
     * @param paidAttempt 내역에서 찾은 결제를 낸 시도의 자리. 찾지 못했거나 가릴 수 없으면 빈 값
     * @param unclear 결과가 애매할 때 이번 결제일 수 있는 내역 줄
     * @param executionId 내역을 보고한 실행
     */
    private String lookedUp(PaymentRoot locked, PaymentOrderMatch.Result result, PaymentOrderReport.Line line, PaymentOrderReport report, Long approvedKrw,
        Optional<Integer> paidAttempt, List<PaymentOrderReport.Line> unclear, Instant now, Long executionId, Runnable[] after) {
        PaymentFlow flow = locked.flow();
        Long rootId = locked.first().id();
        if (result == PaymentOrderMatch.Result.FOUND) {
            var settlement = settlement(locked, line, report, approvedKrw);
            close(locked, PaymentPhase.DONE, settlement, now);
            choicePaid(locked, paidAttempt);
            return REPORT_DONE + settlement.over();
        }
        if (result == PaymentOrderMatch.Result.PAYMENT_FOUND) {
            close(locked, PaymentPhase.PAYMENT_CONFIRMED, settlement(locked, line, report, approvedKrw), now);
            choicePaid(locked, paidAttempt);
            return REPORT_PAYMENT_CONFIRMED;
        }
        if (flow.kind() == PaymentKind.LAST_CHOICE) {
            return choiceLookedUp(locked, result, now);
        }
        PaymentEntry entry = flow.lookup().entry();
        if (entry == PaymentEntry.RESUME) {
            return resumedLookedUp(locked, result, line, report, now, executionId);
        }
        if (entry != PaymentEntry.OPEN) {
            // 마침 단추 뒤다. 사람이 결제를 마쳤다고 했으니 다시 누르거나 다시 열지 않는다(스펙 DECISION4)
            close(locked, false, now);
            return REPORT_UNKNOWN;
        }
        boolean none = result == PaymentOrderMatch.Result.NONE;
        if (flow.kind() == PaymentKind.AUTH) {
            if (!none || flow.retried() || flow.attemptActionId() == null) {
                close(locked, false, now);
                return UNKNOWN_NEW_CARD;
            }
            if (flow.lookup().withinResubmit()) {
                seal(locked.first(), flow.retrying(PaymentPhase.RESUBMITTING), now);
                Long approvalId = flow.attemptActionId();
                after[0] = () -> executor.submit(() -> submissions.getObject().submit(rootId, approvalId));
                return REPORT_RESUBMITTING;
            }
            seal(locked.first(), flow.reapproving(), now);
            return PaymentContinuations.instruction(flow.reapproving(), serviceTime.zone());
        }
        if (answeredSheet(rootId)) {
            // "결제했어요" 뒤에 넘긴 추가 인증이 만료됐다. 이미 결제됐을 수 있어 다시 열지 않는다(스펙 DECISION4)
            close(locked, false, now);
            return REPORT_UNKNOWN;
        }
        if (!none) {
            Long card = openHandoffs(rootId).stream().map(ConnectorAction::id).reduce((before, last) -> last).orElse(null);
            if (card != null && !unclear.isEmpty()) {
                // 다시 열지 않고 지금 화면을 그대로 넘긴 채, 내역에서 본 줄을 짚어 방금 결제한 것인지 한 번 묻는다. 답은 answered 가 받는다
                List<PaymentOrderReport.Line> shown = unclear.stream().limit(ASK_LINES).toList();
                PaymentFlow asking = flow.asking(card, shown, unclear, now, serviceTime.zone());
                seal(locked.first(), asking, now);
                postNotice(locked.first(), askText(asking.answers().asked(), unclear.size() - shown.size()));
                return REPORT_ASKED;
            }
            // 짚을 줄이 없으면 주문 내역부터 확인하게 한다
            seal(locked.first(), flow.handed(null), now);
            postNotice(locked.first(), CHECK_ORDERS_FIRST);
            return REPORT_CHECK_ORDERS.formatted(stopStep(rootId));
        }
        if (flow.retried() && handoffRows(rootId).size() > 1) {
            // 다시 연 화면도 만료됐다. 더 열지 않고 결제 할 일로 내린다(스펙 REQ3, DECISION16)
            postNotice(locked.first(), EXPIRED_AGAIN);
            defer(locked, now);
            return REPORT_EXPIRED_AGAIN;
        }
        PaymentFlow reopening = flow.retrying(PaymentPhase.REOPENING);
        seal(locked.first(), reopening, now);
        afterCommit(() -> continuations.told(locked.first().id(), reopening, executionId));
        return continuations.reopenText(locked.first(), reopening);
    }


    /**
     * 할 일의 "지금 하기" 로 시작한 내역 읽기의 결과다(스펙 REQ8). 있음이면 완료로 닫고 할 일도 끝낸다. 애매하거나 읽지 못하면 새 승인 카드를 띄우지 않고 할 일로
     * 돌려 둔다. 없음이면 인증 묶음은 같은 승인으로 다시 누르지 않고 새 승인 카드부터, 주문서 묶음은 다시 열기 한 번을 새로 세어 주문서를 다시 맞춘다.
     */
    private String resumedLookedUp(PaymentRoot locked, PaymentOrderMatch.Result result, PaymentOrderReport.Line line, PaymentOrderReport report, Instant now, Long executionId) {
        PaymentFlow flow = locked.flow();
        if (result == PaymentOrderMatch.Result.FOUND) {
            close(locked, PaymentPhase.DONE, settlement(locked, line, report, null), now);
            return REPORT_DONE;
        }
        if (result != PaymentOrderMatch.Result.NONE) {
            redefer(locked, now);
            return REPORT_RESUME_UNCLEAR;
        }
        if (flow.kind() == PaymentKind.AUTH) {
            PaymentFlow next = flow.reapproving();
            seal(locked.first(), next, now);
            return PaymentContinuations.instruction(next, serviceTime.zone());
        }
        PaymentFlow reopening = flow.retrying(PaymentPhase.REOPENING);
        seal(locked.first(), reopening, now);
        afterCommit(() -> continuations.told(locked.first().id(), reopening, executionId));
        return continuations.reopenText(locked.first(), reopening);
    }


    /** 내역에서 본 줄의 금액과 시각만 짚는다. 상품 이름은 바깥 글이라 서버의 말에 섞지 않는다. */
    private String seenText(List<OrderAnswers.Seen> lines) {
        return lines.stream().map(line -> {
            String at = line.at() != null ? SEEN_AT.format(line.at().atZone(serviceTime.zone())) + "에 들어간 "
                : line.on() != null ? SEEN_ON.format(line.on()) + "에 들어간 " : "시각이 보이지 않는 ";
            return at + (line.amountKrw() == null ? "금액이 보이지 않는 주문" : String.format(Locale.KOREA, "%,d원 주문", line.amountKrw()));
        }).collect(Collectors.joining(", "));
    }


    /** 이 대화에서 답을 기다리는 결제마다 물은 주문의 금액과 시각을 적은 한 줄이다. */
    @Transactional(readOnly = true)
    public List<String> waitingQuestions(Long userId, Long conversationId) {
        return roots(userId, conversationId).stream().filter(this::awaitsAnswer).map(root -> seenText(root.flow().answers().asked())).toList();
    }


    /** @param more 짚지 못한 줄의 수. 답을 받으면 이어서 묻는다 */
    private String askText(List<OrderAnswers.Seen> lines, int more) {
        return "결제 화면이 만료됐어요. 주문 내역에 " + seenText(lines) + "이 보여요. " + (lines.size() > 1 ? "이 가운데 방금 결제한 주문이 있나요?" : "방금 결제한 주문이 맞나요?")
            + " 내역의 시각은 한국 시각과 다를 수 있어요. "
            + (more > 0 ? "확인할 주문이 " + more + "건 더 있어요. 모두 다른 주문이면 그렇다고 말씀해 주세요. 나머지도 이어서 여쭤볼게요."
                : "다른 주문이면 그렇다고 말씀해 주세요. 주문 내역을 한 번 더 확인하고 결제 화면을 다시 열어 드릴게요.");
    }


    /**
     * 내역의 주문이 방금 결제한 것인지 물은 데에 사용자가 대화에서 답했다. 답의 뜻은 비서가 읽는다. 서버는 물은 뒤에 사용자가 새로 보낸 메시지에서 시작한 답만 받는다. 예약 실행,
     * 이어 하기, 하위 작업은 사용자의 답을 받은 실행이 아니다.
     *
     * @param samePayment 방금 결제한 주문이 맞다는 답인가. 거짓이면 다른 주문이라 답한 줄을 빼고 내역을 새로 확인해, 이번 결제일 수 있는 주문이 없을 때만 같은 결제의 주문서를 다시 연다
     * @return 비서가 할 일 하나를 말하는 도구 결과 글
     */
    public String answered(Long userId, Long conversationId, Long executionId, boolean samePayment) {
        Runnable[] after = new Runnable[1];
        String reply = new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            Instant told = toldAt(conversationId, executionId).orElse(null);
            if (told == null) {
                return ANSWER_IGNORED;
            }
            List<PaymentRoot> asked = roots(userId, conversationId).stream().filter(root -> root.flow().answers().askedAt() != null).toList();
            List<PaymentRoot> waiting = asked.stream().filter(root -> awaitsAnswer(root, told)).toList();
            if (waiting.size() > 1) {
                return ANSWER_UNCLEAR;
            }
            PaymentRoot locked = waiting.stream().findFirst().flatMap(root -> lock(root.first().id())).filter(root -> awaitsAnswer(root, told)).orElse(null);
            if (locked == null) {
                return asked.isEmpty() ? ANSWER_IGNORED : ANSWER_AGAIN;
            }
            Instant now = clock.instant();
            Long rootId = locked.first().id();
            log.info("내역의 주문이 이번 결제인지 답을 받았다 userId={} rootId={} same={}", userId, rootId, samePayment);
            if (samePayment) {
                close(locked, true, now);
                return REPORT_DONE;
            }
            Set<PaymentOrderReport.Source> sources = EnumSet.of(PaymentOrderReport.Source.ORDERS);
            PaymentFlow answered = locked.flow().recheckingOrders(new PaymentFlow.Lookup(UUID.randomUUID(), sources, PaymentEntry.OPEN, now, false, executionId));
            boolean viewing = continuations.viewed(locked.first());
            PaymentFlow rechecking = viewing ? answered.screenSeen() : answered;
            seal(locked.first(), rechecking, now);
            if (rechecking.scope().subtaskId() != null) {
                after[0] = () -> lookups.request(rootId, sources);
                return ANSWER_RECHECKS;
            }
            if (viewing || continuations.otherScreenHeld(locked.first())) {
                after[0] = () -> lookups.request(rootId, sources);
                return viewing ? "사용자가 결제 화면을 보고 있어 주문 내역을 아직 열지 않는다. 화면을 닫으면 주문 내역을 한 번 더 확인한다고 알린다."
                    : "다른 결제 화면을 쓰는 중이라 주문 내역을 아직 열지 않는다. 그 화면을 돌려받으면 주문 내역을 한 번 더 확인한다고 알린다.";
            }
            after[0] = () -> {
                continuations.ownerChanged(rootId);
                continuations.resumeHeldLater(conversationId);
                continuations.told(rootId, rechecking, executionId);
            };
            return PaymentContinuations.instruction(rechecking, serviceTime.zone(), true);
        });
        if (after[0] != null) {
            after[0].run();
        }
        return reply;
    }


    /** 물은 뒤의 답이고 물은 카드가 아직 넘어가 있는가. */
    private boolean awaitsAnswer(PaymentRoot root, Instant told) {
        return awaitsAnswer(root) && told.isAfter(root.flow().answers().askedAt());
    }


    /** 물은 카드가 아직 넘어가 있어 답을 기다리는가. 새 카드가 떴으면 앞 카드에 대한 답을 쓰지 않는다. */
    private boolean awaitsAnswer(PaymentRoot root) {
        OrderAnswers answers = root.flow().answers();
        return root.flow().kind() == PaymentKind.ORDER_SHEET && root.flow().phase() == PaymentPhase.HANDED && answers.askedAt() != null
            && openHandoffs(root.first().id()).stream().anyMatch(row -> row.id().equals(answers.askedCard()));
    }


    /**
     * 이 실행을 시작한 사용자의 메시지를 쓴 때다. 답이 도는 동안 보낸 글은 다음 차례가 시작될 때 저장되므로 저장한 때가 아니라 글마다 받은 때를 보고, 여러 글을 합쳤으면 가장 이른
     * 것을 쓴다. 언제 썼는지 적히지 않은 앞선 글이 함께 갔으면 가장 이른 때로 보아 답으로 받지 않는다. 사용자가 이 대화에 직접 쓴 글에 답하는 실행이 아니면 빈 값이다.
     */
    private Optional<Instant> toldAt(Long conversationId, Long executionId) {
        return executions.findById(executionId)
            .filter(run -> run.subtaskId() == null && run.treeRootId().equals(run.id()) && run.questionMessageId() != null && !run.unattended())
            .flatMap(run -> messages.findById(run.questionMessageId()))
            .filter(message -> message.role() == MessageRole.USER && message.conversationId().equals(conversationId) && !message.typed().isEmpty())
            .map(message -> message.sentParts() != null && message.sentParts().newRequest() ? Instant.MIN
                : Stream.concat(Stream.of(message.createdAt()), message.sentParts() == null ? Stream.empty() : message.sentParts().parts().stream().map(SentParts.Part::sentAt))
                    .min(Instant::compareTo).orElseThrow());
    }


    /** 대화의 "다시 찾기" 결과다. 결과 모름 묶음은 없음일 때만 새 승인 카드로 가고 그 밖은 그대로 둔다. */
    private String searchAgain(PaymentRoot locked, PaymentOrderMatch.Result result, PaymentOrderReport.Line line, PaymentOrderReport report, Long approvedKrw,
        Instant now) {
        if (result == PaymentOrderMatch.Result.FOUND) {
            var settlement = settlement(locked, line, report, approvedKrw);
            close(locked, PaymentPhase.DONE, settlement, now);
            return REPORT_DONE + settlement.over();
        }
        if (result == PaymentOrderMatch.Result.NONE) {
            // 대화의 "다시 찾기" 로 다시 연 묶음은 "지금 하기" 의 시도가 아니다. 시간 제한은 할 일로 돌리지 않고 결과 모름으로 닫는다
            PaymentFlow next = locked.flow().reapproving().notResumed().unpaid(true);
            seal(locked.first(), next, now);
            return PaymentContinuations.instruction(next, serviceTime.zone());
        }
        return locked.flow().submitCountFact() + REPORT_UNKNOWN;
    }


    void postNotice(ConnectorAction first, String text) {
        if (first.conversationId() != null) {
            notices.post(first.conversationId(), text);
        }
    }


    private void judgeSafely(Long rootId, Long handoffRowId) {
        try {
            judge(rootId, handoffRowId);
        } catch (RuntimeException ex) {
            // 판단이 실패해도 묶음은 CHECKING 에 남지 않게 판단 실패로 적는다. 그것도 못 하면 시간 제한과 기동 정리가 닫는다
            log.warn("결제 화면 판단을 마치지 못했다 rootId={} kind={}", rootId, ex.getClass().getSimpleName());
            applyJudgement(rootId, PaymentJudgement.of(PaymentJudgement.Screen.UNREADABLE));
        }
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> reapproving(Long userId, Long subtaskId, Long conversationId, String product, Instant expiry) {
        PaymentFlow.Scope scope = new PaymentFlow.Scope(subtaskId, conversationId);
        for (PaymentRoot found : roots(userId, conversationId)) {
            PaymentFlow flow = found.flow();
            if (flow.kind() != PaymentKind.AUTH || flow.phase() != PaymentPhase.REAPPROVING || flow.reapprovalCard() || !flow.scope().equals(scope)) {
                continue;
            }
            Long rootId = found.first().id();
            PaymentRoot locked = lock(rootId).filter(again -> again.flow().phase() == PaymentPhase.REAPPROVING && !again.flow().reapprovalCard())
                .orElse(null);
            if (locked == null) {
                continue;
            }
            // 상품이 같은지 갈리면 붙이지 않는다. 다른 상품의 주문으로 원래 결제가 완료로 닫히지 않게 한다
            boolean same = approvals.of(rootId).stream().anyMatch(approval -> PaymentOrderMatch.sameProductStrict(approval.product(), product));
            if (!same) {
                return Optional.empty();
            }
            codec.seal(locked.first(), locked.flow().cardAttached(), expiry);
            log.info("새 승인 카드를 결제 묶음에 붙임 userId={} rootId={}", userId, rootId);
            return Optional.of(rootId);
        }
        return Optional.empty();
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void approvedForPayment(Long rootId, ConnectorAction approval) {
        lock(rootId).filter(locked -> locked.flow().phase() == PaymentPhase.REAPPROVING).ifPresent(locked -> {
            approval.joinPayment(rootId);
            codec.seal(locked.first(), locked.flow().attempt(approval.id()), locked.first().paymentWaitSince());
        });
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void reapprovalEnded(Long rootId, EndReason why) {
        if (rootId == null) {
            return;
        }
        PaymentRoot locked = lock(rootId).filter(found -> found.flow().phase() == PaymentPhase.REAPPROVING && found.flow().reapprovalCard())
            .orElse(null);
        if (locked == null) {
            return;
        }
        Long attempt = locked.flow().attemptActionId();
        ConnectorAction approval = attempt == null ? null : actions.findByIdForUpdate(attempt).orElse(null);
        Instant now = clock.instant();
        if (approval == null) {
            if (why == EndReason.FINAL) {
                stop(locked, now);
            }
            return;
        }
        switch (approval.status()) {
            case EXECUTING, WAITING -> {
                // 결제가 진행 중이거나 인증 중이다. 그 끝을 기다린다
            }
            case SUCCEEDED -> close(locked, true, now);
            case UNKNOWN -> close(locked, false, now);
            default -> {
                boolean reopened = AMOUNT_CHANGED.equals(approval.errorCode());
                if (why == EndReason.FINAL || !reopened) {
                    stop(locked, now);
                }
            }
        }
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void resubmitInterrupted(Long rootId, Long approvalActionId) {
        if (rootId == null) {
            return;
        }
        lock(rootId).filter(locked -> locked.flow().phase() == PaymentPhase.RESUBMITTING
            && Objects.equals(locked.flow().attemptActionId(), approvalActionId)).ifPresent(locked -> {
                // 승인 줄은 이미 끝 상태라 묶음만 닫는다. 기동 정리와 같은 phase 조건이라 먼저 닿은 쪽 하나만 닫는다
                close(locked, false, clock.instant());
                log.info("끊긴 다시 누르기의 결제 묶음을 결과 모름으로 닫음 rootId={}", rootId);
            });
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void authenticationEnded(Long rootId, Long approvalActionId) {
        if (rootId == null) {
            return;
        }
        lock(rootId).filter(locked -> locked.flow().phase() == PaymentPhase.HANDED && locked.flow().kind() == PaymentKind.AUTH
            && Objects.equals(locked.flow().attemptActionId(), approvalActionId)).ifPresent(locked -> {
                seal(locked.first(), locked.flow().withPhase(PaymentPhase.UNKNOWN), clock.instant());
                log.info("인증 기다림이 끝나 결제 묶음을 결과 모름으로 닫음 rootId={}", rootId);
            });
    }


    /** 카드가 붙은 묶음을 결제하지 않은 것으로 닫는다. */
    private void stop(PaymentRoot locked, Instant now) {
        seal(locked.first(), locked.flow().stopped(now), now);
        log.info("결제 묶음을 그만둠으로 닫음 rootId={}", locked.first().id());
    }


    /** 화면을 한 번 판단하고 결과를 적는다. 판단은 트랜잭션 밖에서 한다. */
    void judge(Long rootId, Long handoffRowId) {
        record Input(BrowserKey browserKey, Long originExecutionId, String tab, Instant handedAt, Map<String, Object> order) {
        }
        Input input = new TransactionTemplate(transactionManager).execute(status -> {
            ConnectorAction first = actions.findById(rootId).orElse(null);
            ConnectorAction handoff = actions.findById(handoffRowId).orElse(null);
            PaymentFlow flow = first == null ? null : codec.open(first).orElse(null);
            if (flow == null || handoff == null || handoff.handoff() == null || flow.phase() != PaymentPhase.CHECKING) {
                return null;
            }
            return new Input(browserKeys.of(handoff), handoff.originExecutionId(), handoff.handoff().tab(), handoff.handoff().at(),
                approvals.orderOf(flow, rootId));
        });
        if (input == null) {
            return;
        }
        applyJudgement(rootId, screens.judge(input.browserKey(), input.originExecutionId(), input.tab(), input.handedAt(), input.order()));
    }


    /** 판단 결과를 들어온 길대로 적는다. 결과를 적을 때 들어온 길을 다시 읽어, 판단 중 온 마침 단추를 따른다(설계 DECISION35). */
    void applyJudgement(Long rootId, PaymentJudgement judgement) {
        Runnable[] after = new Runnable[1];
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            PaymentRoot locked = lockWithUser(rootId).filter(found -> found.flow().phase() == PaymentPhase.CHECKING).orElse(null);
            if (locked == null) {
                return;
            }
            Instant now = clock.instant();
            PaymentFlow flow = locked.flow();
            boolean finish = flow.checkFrom() == PaymentEntry.FINISH;
            if (!finish) {
                if (judgement.screen() == PaymentJudgement.Screen.EXPIRED) {
                    after[0] = startLookup(locked, PaymentEntry.OPEN, now);
                } else {
                    seal(locked.first(), flow.withPhase(PaymentPhase.HANDED), now);
                }
                return;
            }
            if (flow.kind() == PaymentKind.LAST_CHOICE) {
                after[0] = startLookup(locked, PaymentEntry.FINISH, now);
                return;
            }
            // 사람이 직접 결제한 주문서는 화면이 완료로 바뀌어도 주문 내역을 대조해야 한다.
            boolean completed = flow.kind() == PaymentKind.AUTH && PaymentScreens.completed(judgement, approvals.of(rootId));
            if (completed) {
                close(locked, true, now);
            } else if (judgement.screen() == PaymentJudgement.Screen.ACTIVE) {
                seal(locked.first(), flow.withPhase(PaymentPhase.WRAPPING), now);
                // 인증 넘기기는 확정 단추를 먼저 본다. 승인 카드가 없는 결제는 이 길이 없다
                after[0] = flow.kind() == PaymentKind.AUTH && flow.attemptActionId() != null ? () -> confirmThenWrap(rootId)
                    : () -> wrapUp(rootId);
            } else {
                after[0] = startLookup(locked, PaymentEntry.FINISH, now);
            }
        });
        if (after[0] != null) {
            after[0].run();
        }
    }


    /** 넘긴 화면을 다시 판단할 재료다. */
    private record Screen(BrowserKey browserKey, Long originExecutionId, String tab, Instant handedAt, Map<String, Object> order, PaymentApproval approval) {
    }


    /** 결제 뒤 정리 중인 묶음의 넘긴 화면을 읽을 재료다. 정리 중이 아니거나 넘긴 탭을 모르면 빈 값이다. */
    private Optional<Screen> wrappingScreen(Long rootId) {
        return Optional.ofNullable(new TransactionTemplate(transactionManager).execute(status -> peek(rootId)
            .filter(found -> found.flow().phase() == PaymentPhase.WRAPPING)
            .flatMap(found -> handedRow(rootId, found.flow()).map(row -> new Screen(browserKeys.of(row), row.originExecutionId(),
                row.handoff().tab(), row.handoff().at(), approvals.orderOf(found.flow(), rootId),
                found.flow().attemptActionId() == null ? null : approvals.ofAction(found.flow().attemptActionId()).orElse(null))))
            .orElse(null)));
    }


    /**
     * 인증 넘기기의 마침 단추 뒤 화면이 아직 결제 중이다(설계 「확정 단추(REQ5)와 팝업(REQ6)」). 확정 단추 판단을 한 번 해, 보이는 값이 모두 승인값과 같을 때만 확정
     * 누르기 경계로 한 번 누른다. 다른 구매가 제출 중이면 끝난 뒤 이 판단부터 다시 한다. 누른 뒤에는 화면을 한 번 더 판단한다. 누르지 않았으면 승인 줄이 그사이 끝났을 때 내역 읽기로, 아니면 팝업 정리로 간다.
     */
    void confirmThenWrap(Long rootId) {
        confirmThenWrap(rootId, clock.instant().plus(PaymentSubmissions.TURN_WAIT));
    }


    private void confirmThenWrap(Long rootId, Instant until) {
        boolean waits = false;
        try {
            waits = confirmOrWait(rootId, until);
        } finally {
            if (!waits) {
                confirmWaiting.remove(rootId);
            }
        }
    }


    /** @return 다른 구매의 제출을 기다리게 되어 확정을 미뤘는가 */
    private boolean confirmOrWait(Long rootId, Instant until) {
        Screen screen = wrappingScreen(rootId).orElse(null);
        if (screen == null) {
            return false;
        }
        Long approvalId = peek(rootId).map(found -> found.flow().attemptActionId()).orElse(null);
        Long userId = screen.browserKey().userId();
        if (approvalId != null && !retries.free(userId, approvalId)) {
            confirmLater(rootId, userId, approvalId, until);
            return true;
        }
        ConfirmPress press = ConfirmPress.NOT_PRESSED;
        if (screen.approval() != null && approvalId != null) {
            Optional<PaymentConfirmTarget> target = screens.confirmTarget(screen.browserKey(), screen.originExecutionId(), scopeOf(rootId),
                screen.tab(), screen.order());
            if (target.isPresent() && PaymentScreens.confirmable(target.get(), screen.approval())) {
                press = submissions.getObject().confirm(rootId, approvalId, target.get().token());
            } else if (target.isPresent()) {
                log.info("확정 단추의 보이는 값이 승인값과 달라 누르지 않음 rootId={}", rootId);
            }
        }
        if (press == ConfirmPress.BUSY) {
            confirmLater(rootId, userId, approvalId, until);
            return true;
        }
        // 여기부터는 정리를 이어 가는 turn 이 돌 수 있다. 그 turn 의 끝은 정리의 끝이다
        confirmWaiting.remove(rootId);
        if (press == ConfirmPress.PRESSED) {
            wrapJudged(rootId, screens.judge(screen.browserKey(), screen.originExecutionId(), screen.tab(), screen.handedAt(), screen.order()), true);
            return false;
        }
        wrapWithoutPress(rootId, userId);
        return false;
    }


    private void confirmLater(Long rootId, Long userId, Long approvalId, Instant until) {
        confirmWaiting.add(rootId);
        retries.later(userId, approvalId, until, () -> {
            if (!executor.submit(() -> confirmThenWrap(rootId, until))) {
                // 맡지 못한 확정을 버리지 않고 기한 안에서 다시 기다린다
                confirmLater(rootId, userId, approvalId, until);
            }
        }, () -> {
            log.info("다른 구매의 제출이 끝나지 않아 확정 단추를 누르지 않음 rootId={}", rootId);
            confirmWaiting.remove(rootId);
            executor.submit(() -> wrapWithoutPress(rootId, userId));
        });
    }


    /** 확정 단추를 누르지 않았다. 승인 줄이 아직 인증 중이면 팝업 정리로, 그사이 끝났으면 내역 읽기로 간다. */
    private void wrapWithoutPress(Long rootId, Long userId) {
        Runnable[] after = new Runnable[1];
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            PaymentRoot locked = lock(rootId).filter(found -> found.flow().phase() == PaymentPhase.WRAPPING).orElse(null);
            if (locked == null) {
                return;
            }
            boolean authenticating = locked.flow().attemptActionId() != null
                && actions.findByIdForUpdate(locked.flow().attemptActionId()).map(PaymentFlows::waitingAuthentication).orElse(false);
            // 판단 사이에 수명 일정이 승인 줄을 끝냈으면 누르지 않고 내역 읽기의 대비 길로 간다
            after[0] = authenticating ? () -> wrapUp(rootId) : startLookup(locked, PaymentEntry.FINISH, clock.instant());
        });
        if (after[0] != null) {
            after[0].run();
        }
    }


    /**
     * 정리 중인 묶음의 화면 판단을 적는다. 완료 대조를 통과하면 완료, 아직 결제 중이고 {@code continueIfActive} 면 비서에게 팝업 정리를 시키고, 그 밖은 내역
     * 읽기의 대비 길로 간다. 확정 단추는 다시 누르지 않는다.
     */
    void wrapJudged(Long rootId, PaymentJudgement judgement, boolean continueIfActive) {
        Runnable[] after = new Runnable[1];
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            PaymentRoot locked = lockWithUser(rootId).filter(found -> found.flow().phase() == PaymentPhase.WRAPPING).orElse(null);
            if (locked == null) {
                return;
            }
            Instant now = clock.instant();
            PaymentFlow flow = locked.flow();
            // 사람이 직접 결제한 주문서는 화면이 완료로 바뀌어도 주문 내역을 대조해야 한다.
            boolean completed = flow.kind() == PaymentKind.AUTH && PaymentScreens.completed(judgement, approvals.of(rootId));
            if (completed) {
                close(locked, true, now);
            } else if (continueIfActive && judgement.screen() == PaymentJudgement.Screen.ACTIVE) {
                after[0] = () -> wrapUp(rootId);
            } else {
                after[0] = startLookup(locked, PaymentEntry.FINISH, now);
            }
        });
        if (after[0] != null) {
            after[0].run();
        }
    }


    /**
     * 대화의 turn 이 닫혔다. 그 대화 범위의 정리 중인 묶음 가운데 정리가 시작된 뒤 시작한 turn 이 끝났고 도는 실행이 없으면 화면을 한 번 더 판단해 완료나 내역
     * 읽기로 간다(설계 「확정 단추(REQ5)와 팝업(REQ6)」 의 마지막 줄). 확정 단추의 차례를 기다리는 묶음은 정리를 시작하지 않았으므로 고르지 않는다.
     */
    public void wrapTurnEnded(Long conversationId) {
        if (conversationId == null) {
            return;
        }
        try {
            AgentExecution latest = executions.findFirstByConversationIdOrderByIdDesc(conversationId).orElse(null);
            if (latest == null || latest.startedAt() == null || executions.existsByConversationIdAndStatus(conversationId, ExecutionStatus.RUNNING)) {
                return;
            }
            List<Long> due = roots(latest.userId(), conversationId).stream()
                .filter(found -> found.flow().phase() == PaymentPhase.WRAPPING && conversationId.equals(found.flow().scope().conversationId()))
                .filter(found -> found.first().paymentWaitSince() != null && !latest.startedAt().isBefore(found.first().paymentWaitSince()))
                .map(found -> found.first().id())
                .filter(rootId -> !confirmWaiting.contains(rootId))
                .toList();
            for (Long rootId : due) {
                Screen screen = wrappingScreen(rootId).orElse(null);
                if (screen != null) {
                    wrapJudged(rootId, screens.judge(screen.browserKey(), screen.originExecutionId(), screen.tab(), screen.handedAt(), screen.order()), false);
                }
            }
        } catch (RuntimeException ex) {
            // 다시 판단하지 못하면 시간 제한 일정이 결과 모름으로 닫는다
            log.warn("결제 뒤 정리의 끝을 판단하지 못했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
        }
    }


    /**
     * 멈춘 하위 작업에서 정리를 시킨 실행이 이미 끝난 묶음의 화면을 한 번 더 판단해 완료나 내역 읽기로 간다. 정리 글은 한 번만 주므로({@link PaymentContinuations#of})
     * 여기서 넘어가지 않으면 시간 제한까지 멈춘다. 확정 단추의 차례를 기다리는 묶음은 그 차례가 끝난 뒤 다시 본다.
     */
    private void wrapSubtaskEnded(Long subtaskId) {
        try {
            if (subtasks.findById(subtaskId).filter(row -> row.status() == SubtaskStatus.PAUSED).isEmpty()) {
                return;
            }
            for (ConnectorAction first : actions.findPaymentRootsOfSubtask(subtaskId)) {
                Long rootId = first.id();
                Screen screen = confirmWaiting.contains(rootId) || !continuations.delivered(subtaskId, first) ? null : wrappingScreen(rootId).orElse(null);
                if (screen == null) {
                    continue;
                }
                wrapJudged(rootId, screens.judge(screen.browserKey(), screen.originExecutionId(), screen.tab(), screen.handedAt(), screen.order()), false);
                if (peek(rootId).filter(found -> found.flow().phase().ended()).isPresent()) {
                    // 화면으로 완료를 확인해 내역 읽기를 시키지 않는다. 멈춘 하위 작업을 깨워 마무리하게 한다
                    continuations.wake(rootId);
                }
            }
        } catch (RuntimeException ex) {
            // 다시 판단하지 못하면 시간 제한 일정이 결과 모름으로 닫는다
            log.warn("하위 작업의 결제 뒤 정리의 끝을 판단하지 못했다 subtaskId={} kind={}", subtaskId, ex.getClass().getSimpleName());
        }
    }


    /** 비서에게 팝업 정리를 시킨다. 확정 단추를 기다리는 사이 하위 작업이 정리를 이미 돌았으면 다시 시키지 않고 바로 화면을 판단한다. */
    private void wrapUp(Long rootId) {
        continuations.wrapUp(rootId);
        peek(rootId).map(found -> found.flow().scope().subtaskId()).ifPresent(this::wrapSubtaskEnded);
    }


    /**
     * 만료를 확인한 뒤 비서 차례인 그 범위의 묶음과, 아직 닫히지 않은 넘기기 줄이다. 플러그인 승인 결제의 인증 묶음은 같은 줄로 인증 화면을 다시 넘기므로 뺀다.
     */
    Map<PaymentRoot, ConnectorAction> assistantHandoffs(Long userId, PaymentFlow.Scope scope) {
        Map<PaymentRoot, ConnectorAction> found = new LinkedHashMap<>();
        roots(userId, scope.conversationId()).stream()
            .filter(root -> root.flow().kind() != PaymentKind.AUTH && PaymentScreenTurns.ASSISTANT.contains(root.flow().phase()) && root.flow().scope().equals(scope))
            .forEach(root -> handedRow(root.first().id(), root.flow()).filter(row -> row.handoff().closedAt() == null).ifPresent(row -> found.put(root, row)));
        return found;
    }


    /** 넘긴 탭이 있는 넘기기 줄이다. 인증 묶음은 지금 시도의 승인 줄, 주문서 묶음은 가장 최근 결제 넘기기 줄이다. */
    Optional<ConnectorAction> handedRow(Long rootId, PaymentFlow flow) {
        if (flow.kind() == PaymentKind.AUTH) {
            return flow.attemptActionId() == null ? Optional.empty()
                : actions.findById(flow.attemptActionId()).filter(row -> row.handoff() != null && row.handoff().tab() != null);
        }
        return actions.findByPaymentRootIdOrderByIdAsc(rootId).stream()
            .filter(row -> PaymentBundleHandoffs.paymentStep(row) && row.handoff().tab() != null)
            .reduce((first, second) -> second);
    }


    /** 팝업 거절 단추 하나를 눌렀다고 센다. 정리 중이고 3번 전일 때만 센다. 기다림 시각은 그대로 둔다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean popupClicked(Long userId, Long rootId) {
        users.findByIdForUpdate(userId).orElseThrow();
        PaymentRoot locked = lock(rootId).filter(found -> found.flow().phase() == PaymentPhase.WRAPPING).orElse(null);
        if (locked == null || locked.flow().wrapClicks() >= MAX_WRAP_CLICKS) {
            return false;
        }
        codec.seal(locked.first(), locked.flow().wrapClicked(), locked.first().paymentWaitSince());
        return true;
    }


    private BrowserTabScope scopeOf(Long rootId) {
        return peek(rootId).map(found -> new BrowserTabScope(found.flow().scope().conversationId(), found.flow().scope().subtaskId())).orElse(null);
    }


    /** 내역 읽기를 시작한다. 30분 안인지는 이때 한 번 정해 적는다(설계 「30분을 판정하는 때」). 커밋 뒤 부를 이어 가기를 돌려준다. */
    Runnable startLookup(PaymentRoot locked, PaymentEntry entry, Instant now) {
        PaymentFlow flow = locked.flow();
        Set<PaymentOrderReport.Source> sources = flow.kind() != PaymentKind.ORDER_SHEET
            ? EnumSet.of(PaymentOrderReport.Source.PAYMENTS, PaymentOrderReport.Source.ORDERS) : EnumSet.of(PaymentOrderReport.Source.ORDERS);
        // 같은 승인으로 다시 준비하던 중이었거나 그 뒤 새로 시작한 읽기면 앞선 승인을 다시 쓰지 않는다
        boolean unused = flow.phase() != PaymentPhase.REOPENING && (flow.lookup() == null || flow.lookup().withinResubmit());
        boolean within = unused && handedAt(locked.first().id(), flow).map(at -> now.isBefore(at.plus(properties.resubmitWithin()))).orElse(false);
        Long answerExecutionId = flow.lookup() == null ? null : flow.lookup().answerExecutionId();
        seal(locked.first(), flow.lookingUp(new PaymentFlow.Lookup(UUID.randomUUID(), sources, entry, now, within, answerExecutionId)), now);
        Long rootId = locked.first().id();
        return () -> lookups.request(rootId, sources);
    }


    /** 지금 시도의 인증 넘기기를 넘긴 때다. 다시 누르기 30분은 이 시각부터 센다. */
    private Optional<Instant> handedAt(Long rootId, PaymentFlow flow) {
        if (flow.kind() == PaymentKind.LAST_CHOICE) {
            return handedRow(rootId, flow).map(row -> row.handoff().at());
        }
        if (flow.attemptActionId() == null) {
            return Optional.empty();
        }
        return actions.findById(flow.attemptActionId()).filter(row -> row.handoff() != null && row.handoff().need() == HandoffNeed.PAYMENT_AUTH)
            .map(row -> row.handoff().at());
    }


    /**
     * 묶음을 완료나 결과 모름으로 닫는다. 인증 묶음은 지금 시도의 승인 줄이 인증 중이면 같은 트랜잭션에서 닫고, 주문서 묶음은 열린 넘기기를 닫고 대화에 한
     * 줄을 남긴다.
     */
    void close(PaymentRoot locked, boolean done, Instant now) {
        close(locked, done ? PaymentPhase.DONE : PaymentPhase.UNKNOWN, done ? settlement(locked, null, null, null) : null, now);
    }


    /** 내역의 주문이 이번 주문이라고 답한 구매를 결과 모름으로 닫을 때의 글이다. 두 번 이상 보냈으면 다른 시도도 주문됐을 수 있어 중복을 봐 달라고 한다. 그런 답이 없으면 비어 있다. */
    private Optional<String> answeredSame(PaymentFlow flow) {
        int sent = flow.kind() == PaymentKind.LAST_CHOICE && flow.choice() != null ? flow.choice().attempts().size() : 0;
        return sent == 0 ? Optional.empty() : doubts.toldSame(flow.scope().subtaskId()).map(answer -> ANSWERED_SAME + (sent > 1 ? ANSWERED_SAME_TWICE.formatted(sent) : ""));
    }


    /** 결제 전 내역 확인에서 이미 들어간 주문을 찾아 완료로 닫는다. */
    void closeFound(PaymentRoot locked, PaymentSettlement settlement, Instant now) {
        // 다시 제출하기 전에 찾은 주문이라, 앞서 여러 번 제출했으면 어느 시도의 주문인지 모른다
        boolean several = locked.flow().choice() != null && locked.flow().choice().attempts().size() > 1;
        close(locked, PaymentPhase.DONE, several ? settlement.after(PaymentSettlement.Earlier.UNKNOWN) : settlement, now);
    }


    /**
     * 완료로 확인한 결제를 누가 냈는지 서버의 기록으로만 정한다. 주문서 묶음은 사람이 넘겨받은 화면이고 서버와 비서가 결제 단추를 누르지 않는다. 인증 묶음은 사람이 승인한 결제를
     * 제출해야 생긴다. 마지막 선택은 비서가 제출한 뒤에 사람도 다른 화면을 넘겨받았으면 그 화면에서 냈을 수 있어, 주문 시각이 그 사이가 아닐 때만 비서가 냈다고 본다.
     *
     * @param line 내역에서 이 주문으로 고른 줄. 내역으로 확인하지 않았으면 null
     * @param report 그 줄이 든 내역 보고. 내역으로 확인하지 않았으면 null
     * @param approvedKrw 그 줄의 금액과 견줄 승인한 금액. 모르면 null
     */
    private PaymentSettlement settlement(PaymentRoot locked, PaymentOrderReport.Line line, PaymentOrderReport report, Long approvedKrw) {
        var flow = locked.flow();
        Long amount = line == null ? null : line.amountKrw();
        return switch (flow.kind()) {
            case ORDER_SHEET -> PaymentSettlement.ofSheet(line, flow.orderSince(), serviceTime.zone());
            case AUTH -> new PaymentSettlement(PaymentSettlement.Payer.ASSISTANT, true, amount, approvedKrw);
            case LAST_CHOICE -> new PaymentSettlement(paidByAssistant(locked, line == null ? null : line.orderedAt()) ? PaymentSettlement.Payer.ASSISTANT
                : PaymentSettlement.Payer.UNKNOWN, true, amount, approvedKrw, flow.choice().earlier(line != null && PaymentOrderMatch.onlyCurrent(flow.choice(), report, line, serviceTime.zone())));
        };
    }


    /**
     * 내역의 줄과 견줄, 사람이 마지막 선택에서 승인한 금액이다. 카드 청구액이면 청구액끼리 견준다. 다른 결제 묶음이거나 어느 시도의 주문인지 모르면 null 이다.
     *
     * @param matchedOrder 판정 모델이 고른 시도의 번호(1부터). 모르면 null
     */
    Long approvedKrw(Long userId, PaymentFlow flow, PaymentOrderReport.Line line, Integer matchedOrder) {
        if (flow.choice() == null || line == null || matchedOrder == null || matchedOrder < 1 || matchedOrder > flow.choice().attempts().size()) {
            return null;
        }
        return choices.choice(userId, flow.choice().attempts().get(matchedOrder - 1).offerId()).map(LastChoice::price)
            .map(price -> "CHARGE".equals(line.amountKind()) ? price.chargeKrw() : price.orderTotalKrw()).orElse(null);
    }


    /** 시도마다 사용자가 카드에서 보고 승인한 금액이다. 합계를 읽은 시도는 봉인한 금액으로 견주므로 비운다. */
    List<Optional<Long>> estimates(Long userId, ChoicePayment choice) {
        return choice.attempts().stream().map(attempt -> attempt.totalUnread() ? choices.choice(userId, attempt.offerId()).map(LastChoice::price).map(LastChoice.Price::orderTotalKrw)
            : Optional.<Long>empty()).toList();
    }


    private boolean paidByAssistant(PaymentRoot locked, Instant orderedAt) {
        var flow = locked.flow();
        Long userId = locked.first().userId();
        // 내역의 시각은 분까지만 보일 수 있다
        Instant sentAt = flow.choice().attempts().getFirst().sentAt().truncatedTo(ChronoUnit.MINUTES);
        if (orderedAt != null && orderedAt.isBefore(sentAt)) {
            return false;
        }
        var choice = choices.choice(userId, flow.choice().current().offerId()).orElse(null);
        if (choice == null) {
            return false;
        }
        return handedScreens(userId, flow.scope(), choice).filter(screen -> screen.returnedAt() == null || !screen.returnedAt().isBefore(sentAt))
            .allMatch(screen -> orderedAt != null && !screen.covers(orderedAt));
    }


    /** 그 구매에서 사람에게 넘긴 주문서와 일반 카드다. 이 결제의 인증 카드는 세지 않는다. */
    Stream<HandedScreen> handedScreens(Long userId, PaymentFlow.Scope scope, LastChoice choice) {
        var plain = actions.findPlainHandoffs(userId, scope.subtaskId(), tabsOf(choice)).stream()
            .map(row -> new HandedScreen(row.handoff().at(), row.handoff().closedAt(), false));
        return Stream.concat(plain, sheets(userId, scope, choice).stream());
    }


    /** 새로 고르는 동안 사람이 연 앞 결제의 화면이다. 지금 보고 있으면 돌려받지 않은 것으로 보고, 닫았으면 마지막으로 연 때를 돌려받은 때로 본다. 보는 동안에는 내역 확인을 시작하지 않는다. */
    Optional<HandedScreen> viewedWhileChoosing(Long rootId) {
        return peek(rootId).filter(root -> root.flow().kind() == PaymentKind.LAST_CHOICE && root.flow().phase() == PaymentPhase.REAPPROVING).flatMap(root -> {
            Instant viewedAt = root.flow().choice().current().viewedAt();
            if (continuations.viewed(root.first())) {
                return Optional.of(new HandedScreen(viewedAt == null ? clock.instant() : viewedAt, null, false));
            }
            return Optional.ofNullable(viewedAt).map(at -> new HandedScreen(at, at, false));
        });
    }


    private void close(PaymentRoot locked, PaymentPhase phase, PaymentSettlement settlement, Instant now) {
        boolean done = phase != PaymentPhase.UNKNOWN;
        PaymentFlow flow = locked.flow();
        Long rootId = locked.first().id();
        Long userId = locked.first().userId();
        Long conversationId = locked.first().conversationId();
        boolean notPaidAgain = !done && surelyNotPaid(locked);
        revokeRetry(locked);
        if (flow.kind() != PaymentKind.AUTH) {
            openHandoffs(rootId).forEach(row -> handoffs.close(row, false, done ? HandoffOutcome.DONE : HandoffOutcome.UNAVAILABLE));
        }
        ConnectorAction first = actions.findById(rootId).orElseThrow();
        PaymentFlow closed = done ? flow.confirmed(phase, now) : flow.withPhase(phase);
        if (done && flow.followUpId() != null) {
            // 결제가 끝났으니 남은 결제 할 일도 끝냄으로 닫는다. 결과 모름은 사람이 확인하도록 할 일을 남긴다(설계 「할 일이 남은 묶음의 끝」)
            followUps.closeDone(flow.followUpId(), now);
            closed = closed.withFollowUp(null);
        }
        closed = closed.settled(settlement);
        if (!done) {
            // 이어 가는 실행에 결과를 모르는 결제로 알릴지 이 기록으로 가린다
            closed = closed.unpaid(notPaidAgain);
        }
        seal(first, closed, now);
        if (flow.kind() == PaymentKind.AUTH && flow.attemptActionId() != null) {
            actions.findByIdForUpdate(flow.attemptActionId()).ifPresent(approval -> payments.settleAuthentication(approval, done, now));
        } else if (conversationId != null) {
            notices.post(conversationId, phase == PaymentPhase.PAYMENT_CONFIRMED ? PAYMENT_CONFIRMED_NOTICE
                : done ? "결제 완료를 확인했어요." : flow.productName().map(name -> "「" + name + "」 ").orElse("") + (reopenFailed(rootId, closed)
                    ? closed.answers().answered() ? REOPEN_FAILED_BESIDES : REOPEN_FAILED
                    : notPaidAgain ? NOT_PAID_AGAIN : answeredSame(flow).orElse(ORDER_UNKNOWN)));
        }
        log.info("결제 묶음 닫음 userId={} rootId={} done={}", userId, rootId, done);
    }


    /**
     * 다시 결제하려던 마지막 선택이 결제되지 않은 것이 분명한가. 내역에 이 주문이 없음을 확인하기 시작한 뒤로 사람이 받은 화면이 하나도 없을 때만 그렇다. 사람은 어느 화면에서든
     * 주문했을 수 있다.
     */
    private boolean surelyNotPaid(PaymentRoot locked) {
        var flow = locked.flow();
        Long userId = locked.first().userId();
        return flow.kind() == PaymentKind.LAST_CHOICE && flow.phase() == PaymentPhase.REOPENING && !flow.resumed()
            && choices.choice(userId, flow.choice().current().offerId()).map(LastChoice::orderCheck).filter(LastChoice.OrderCheck::absent)
                .filter(check -> !actions.mayHaveHandedSince(userId, locked.first().id(), check.startedAt())).isPresent();
    }


    /** 자동으로 다시 할 맡긴 구매의 주문서를 다시 여는 중에 닫았는가. */
    private boolean reopenFailed(Long rootId, PaymentFlow closed) {
        return closed.scope().subtaskId() != null
            && neverReopened(closed, handoffRows(rootId).stream().map(ConnectorAction::handoff).toList());
    }


    /**
     * 내역에 주문이 없어 주문서를 다시 여는 중에 새 주문서를 넘기지 못하고 결과 모름으로 닫힌 결제인가. 결제되지 않았으므로 자동으로 다시 할 수 있다. "지금 하기" 로 다시 열던
     * 묶음은 사람이 할 일을 이미 닫았을 때만 결과 모름이 되고, 그때는 사람이 따로 결제했을 수 있어 넣지 않는다. 사람이 마치거나 그만둔 결제도 결제됐을 수 있어 넣지 않는다. 다시 여는 사이
     * 사람이 앞 화면을 열었으면 내역 읽기로 돌아가 닫히므로 해당하지 않는다.
     */
    static boolean neverReopened(PaymentFlow flow, List<ActionHandoff> handed) {
        return flow.kind() == PaymentKind.ORDER_SHEET && flow.phase() == PaymentPhase.UNKNOWN && flow.reopenFailed() && !flow.resumed()
            && answeredAt(flow, handed) == null;
    }


    /** 사람이 마지막으로 마치거나 그만둔 시각이다. 서버가 시간 제한이나 기동 정리로 닫은 {@code UNAVAILABLE} 은 응답이 아니다. 응답이 없으면 null 이다. */
    static Instant answeredAt(PaymentFlow flow, List<ActionHandoff> handed) {
        return Stream.concat(Stream.ofNullable(flow.stoppedAt()), handed.stream()
            .filter(row -> row.outcome() == HandoffOutcome.DONE || row.outcome() == HandoffOutcome.STOPPED).map(ActionHandoff::closedAt))
            .max(Comparator.naturalOrder()).orElse(null);
    }


    /**
     * 묶음을 결제 할 일로 내린다(스펙 REQ7, REQ8). 이미 이 묶음의 열린 할 일이 있으면 그 할 일을 다시 쓰고, 없으면 새로 만든다. 주문서 묶음은 열린 넘기기를 미룸으로
     * 닫는다. 인증 묶음의 넘기기는 부르는 쪽이 승인 줄과 함께 닫는다. 사용자 줄과 묶음 첫 줄을 잠근 트랜잭션 안에서 부른다.
     *
     * @return 묶음에 이어 둔 할 일 번호
     */
    long defer(PaymentRoot locked, Instant now) {
        PaymentFlow flow = locked.flow();
        Long rootId = locked.first().id();
        revokeRetry(locked);
        if (flow.kind() != PaymentKind.AUTH) {
            openHandoffs(rootId).forEach(row -> handoffs.close(row, false, HandoffOutcome.DEFERRED));
        }
        // 넘기기를 닫는 일괄 갱신이 영속성 문맥을 비울 수 있어 첫 줄을 다시 읽는다
        ConnectorAction first = actions.findById(rootId).orElseThrow();
        long todo = flow.followUpId() != null && followUps.isOpen(flow.followUpId()) ? flow.followUpId()
            : followUps.open(first.userId(), first.conversationId(), todoTitle(flow, first), rootId, now);
        seal(first, flow.deferred(todo), now);
        postNotice(first, flow.kind() != PaymentKind.ORDER_SHEET ? AUTH_DEFERRED_NOTICE : DEFERRED_NOTICE);
        log.info("결제 묶음을 할 일로 내림 userId={} rootId={} kind={}", first.userId(), rootId, flow.kind());
        return todo;
    }


    /**
     * "지금 하기" 로 다시 시작한 묶음을 할 일로 돌려 둔다. 할 일이 이미 닫혔거나 없으면 결과 모름으로 닫는다. 대화 알림은 남기지 않는다. 비서가 내역을
     * 보고한 결과면 보고 글이 안내하고, 보고 없이 돌리면 부르는 {@link PaymentTodos} 가 알린다.
     */
    void redefer(PaymentRoot locked, Instant now) {
        PaymentFlow flow = locked.flow();
        if (flow.followUpId() == null || !followUps.isOpen(flow.followUpId())) {
            close(locked, false, now);
            return;
        }
        if (flow.kind() == PaymentKind.LAST_CHOICE && flow.phase() == PaymentPhase.REAPPROVING) {
            choices.releaseFreshSelection(flow.scope().subtaskId(), locked.first().id());
        }
        seal(locked.first(), flow.deferred(flow.followUpId()), now);
        log.info("다시 시작한 결제 묶음을 할 일로 돌려 둠 userId={} rootId={}", locked.first().userId(), locked.first().id());
    }


    /** 결제 할 일의 제목이다. 일 이름이 있으면 "<일 이름> 결제 마치기", 없으면 상품이나 사이트 이름을 쓴다. */
    private String todoTitle(PaymentFlow flow, ConnectorAction first) {
        String name = null;
        if (flow.scope().subtaskId() != null) {
            name = subtasks.findById(flow.scope().subtaskId()).map(subtask -> {
                String title = subtaskTexts.title(subtask);
                return title != null && !title.isBlank() ? title : subtaskTexts.name(subtask);
            }).orElse(null);
        }
        if ((name == null || name.isBlank() || SubtaskTexts.UNREADABLE.equals(name)) && flow.sheet() != null) {
            name = flow.sheet().product() != null ? flow.sheet().product() : flow.sheet().siteName();
        }
        if (name == null || name.isBlank() || SubtaskTexts.UNREADABLE.equals(name)) {
            name = handoffs.titleOf(first.connectorId());
        }
        return name == null || name.isBlank() ? "결제 마치기" : name.strip() + " 결제 마치기";
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean authenticationEnding(Long rootId, Long approvalActionId) {
        // 사용자 줄, 묶음 첫 줄, 승인 줄은 부르는 쪽이 이 순서로 이미 잠갔다
        PaymentRoot locked = lock(rootId).orElse(null);
        if (locked == null) {
            return false;
        }
        PaymentFlow flow = locked.flow();
        if (flow.kind() != PaymentKind.AUTH || flow.phase() != PaymentPhase.HANDED || flow.opened()
            || !Objects.equals(flow.attemptActionId(), approvalActionId)) {
            return false;
        }
        // 한 번도 열지 않은 인증 넘기기다. 결과 모름 대신 할 일로 내린다(설계 DECISION33)
        defer(locked, clock.instant());
        return true;
    }


    @Override
    @Transactional(readOnly = true)
    public Map<Long, CardOutcome> cardOutcomes(Collection<Long> rootIds) {
        Map<Long, CardOutcome> out = new HashMap<>();
        for (Long rootId : new LinkedHashSet<>(rootIds)) {
            peek(rootId).ifPresent(found -> outcomeOf(found.flow()).ifPresent(outcome -> out.put(rootId, outcome)));
        }
        return out;
    }


    @Override
    @Transactional(readOnly = true)
    public Set<Long> reopenedPayments(Collection<ConnectorAction> handoffs) {
        return handoffs.stream()
            .filter(row -> row.paymentRootId() != null && peek(row.paymentRootId()).filter(found -> reopenedSheet(found.flow(), row) || reopenedAuthentication(found.flow(), row)).isPresent())
            .map(ConnectorAction::id).collect(Collectors.toSet());
    }


    @Override
    @Transactional(readOnly = true)
    public Set<Long> sentPayments(Collection<ConnectorAction> handoffs) {
        // 마지막 선택으로 산 묶음은 결제를 보낸 뒤에만 화면을 넘긴다. 주문서 묶음은 사람이 직접 결제한다
        return handoffs.stream()
            .filter(row -> row.handoff().need() == HandoffNeed.PAYMENT
                && peek(row.paymentRootId()).filter(found -> found.flow().kind() == PaymentKind.LAST_CHOICE).isPresent())
            .map(ConnectorAction::id).collect(Collectors.toSet());
    }


    @Override
    @Transactional(readOnly = true)
    public Map<Long, String> approvedShowtimes(Collection<ConnectorAction> handoffs) {
        Map<Long, String> out = new HashMap<>();
        for (ConnectorAction row : handoffs) {
            // 보내기 전에 넘긴 주문서는 어느 승인의 것인지 모른다. 짐작하지 않고 결제를 보낸 카드가 있을 때만 싣는다
            peek(row.paymentRootId()).map(found -> found.flow().choice())
                .flatMap(choice -> choices.approvedShowtime(row.userId(), choice.current().offerId()))
                .ifPresent(showtime -> out.put(row.id(), showtime));
        }
        return out;
    }


    /** 만료되거나 할 일로 내린 화면 대신 다시 연 주문서인가. 사람이 응답한 뒤에 붙는 추가 인증 화면은 다시 연 것이 아니다. */
    private boolean reopenedSheet(PaymentFlow flow, ConnectorAction row) {
        if (flow.kind() != PaymentKind.ORDER_SHEET || Objects.equals(row.id(), row.paymentRootId())) {
            return false;
        }
        return handoffRows(row.paymentRootId()).stream().filter(earlier -> earlier.id() < row.id()).reduce((first, second) -> second)
            .filter(earlier -> earlier.handoff().outcome() != HandoffOutcome.DONE).isPresent();
    }


    /**
     * 다시 눌러 새로 띄운 인증 화면인가. 마지막 선택으로 산 묶음은 인증 화면을 {@code PAYMENT} 로 넘긴다. 결과를 몰라 넘긴 탭 확인은 인증 화면이 아니라 뺀다. 다시 누르는 중({@code RESUBMITTING}, {@code REOPENING})에 아직 열려 있는 것은 만료된 앞 화면이라 뺀다. 마지막 선택으로 산
     * 묶음은 넘기기마다 줄이 달라, 다시 누른 뒤 처음 연 화면만 고른다.
     */
    private boolean reopenedAuthentication(PaymentFlow flow, ConnectorAction row) {
        HandoffNeed authentication = flow.kind() == PaymentKind.LAST_CHOICE ? HandoffNeed.PAYMENT : HandoffNeed.PAYMENT_AUTH;
        if (row.handoff() == null || row.handoff().need() != authentication) {
            return false;
        }
        if (!flow.retried() || flow.phase() == PaymentPhase.RESUBMITTING || flow.phase() == PaymentPhase.REOPENING) {
            return false;
        }
        return switch (flow.kind()) {
            case AUTH -> Objects.equals(flow.attemptActionId(), row.id());
            case LAST_CHOICE -> {
                Instant sentAt = flow.choice().current().sentAt();
                yield !row.handoff().at().isBefore(sentAt) && actions.findByPaymentRootIdOrderByIdAsc(row.paymentRootId()).stream()
                    .noneMatch(earlier -> earlier.id() < row.id() && earlier.handoff() != null && !earlier.handoff().at().isBefore(sentAt));
            }
            case ORDER_SHEET -> false;
        };
    }


    /** 카드가 볼 묶음의 끝이다. 할 일로 내린 적이 없는 묶음은 PR1 의 카드 상태를 그대로 두도록 빈 값이다. */
    private static Optional<CardOutcome> outcomeOf(PaymentFlow flow) {
        if (flow.phase() == PaymentPhase.DEFERRED) {
            return Optional.of(CardOutcome.DEFERRED);
        }
        if (flow.kind() == PaymentKind.LAST_CHOICE && flow.phase() == PaymentPhase.TODO_DONE) {
            return Optional.of(CardOutcome.STOPPED);
        }
        if (!flow.deferredOnce() && flow.kind() != PaymentKind.LAST_CHOICE) {
            return Optional.empty();
        }
        return switch (flow.phase()) {
            case DONE, PAYMENT_CONFIRMED, TODO_DONE -> Optional.of(CardOutcome.SUCCEEDED);
            case TODO_CLOSED, STOPPED -> Optional.of(CardOutcome.STOPPED);
            case UNKNOWN -> Optional.of(CardOutcome.FAILED);
            default -> Optional.empty();
        };
    }


    /** 묶음에 든 열린 넘기기 줄이다. */
    List<ConnectorAction> openHandoffs(Long rootId) {
        return actions.findByPaymentRootIdOrderByIdAsc(rootId).stream()
            .filter(row -> PaymentBundleHandoffs.closedByBundle(row) && row.handoff().closedAt() == null)
            .toList();
    }


    /**
     * 결제하지 않고 카드를 닫는 단추를 누르라는 말이다. 열린 카드가 없으면 비어 있다. 단추 이름은 카드 종류마다 다르고, 웹의 {@code handoffActions} 와 같아야 비서가
     * 없는 단추를 말하지 않는다.
     */
    private String stopStep(Long rootId) {
        List<ConnectorAction> open = openHandoffs(rootId);
        if (open.isEmpty()) {
            return "";
        }
        String button = switch (open.getLast().handoff().need()) {
            case PAYMENT -> "사지 않을래요";
            case PAYMENT_AUTH -> "인증하지 않을래요";
            default -> "그만할래요";
        };
        return "카드에서 \"" + button + "\" 단추를 누른 뒤 ";
    }


    /** 묶음 첫 줄을 잠그고 상태를 연다. 상태가 지워졌거나 열지 못하면 빈 값이다. 사용자 줄은 부르는 쪽이 먼저 잠근다. */
    Optional<PaymentRoot> lock(Long rootId) {
        return actions.findByIdForUpdate(rootId).flatMap(first -> codec.open(first).map(flow -> new PaymentRoot(first, flow)));
    }


    /**
     * 사용자 줄과 묶음 첫 줄을 차례로 잠그고 상태를 연다. 일정과 기동 정리처럼 사용자를 모르고 묶음 번호만 가진 쪽이 쓴다. 트랜잭션 안에서 부른다. 사용자 번호는 엔티티를 올리지
     * 않는 값 조회로 읽는다. 잠금 전에 첫 줄 엔티티를 올려 두면 사용자 잠금을 기다리는 동안 다른 요청이 바꾼 상태를 잠금 조회가 덮지 못해 옛 상태로 판단한다(rule-68).
     */
    public Optional<PaymentRoot> lockWithUser(Long rootId) {
        Long userId = actions.findUserIdById(rootId).orElse(null);
        if (userId == null) {
            return Optional.empty();
        }
        users.findByIdForUpdate(userId).orElseThrow();
        return lock(rootId);
    }


    /** 묶음 첫 줄과 상태를 잠그지 않고 읽는다. 잠금 순서를 지키지 않아도 되는 읽기에만 쓴다. */
    public Optional<PaymentRoot> peek(Long rootId) {
        return actions.findById(rootId).flatMap(first -> codec.open(first).map(flow -> new PaymentRoot(first, flow)));
    }


    /** 그 사용자가 그 대화에서 연 묶음 첫 줄과 상태를 최근 것부터 모두 읽는다. 잠그지 않는다. */
    List<PaymentRoot> roots(Long userId, Long conversationId) {
        return actions.findPaymentRoots(userId, conversationId).stream()
            .flatMap(first -> codec.open(first).map(flow -> new PaymentRoot(first, flow)).stream())
            .toList();
    }


    /** 상태를 봉인한다. 기다리는 상태와 할 일로 내린 상태면 이 시각을 기다림 시각으로 적고, 아니면 비운다. */
    void seal(ConnectorAction first, PaymentFlow flow, Instant now) {
        codec.seal(first, flow, flow.phase().timed() ? now : null);
        if (flow.phase() != PaymentPhase.HANDED) {
            // 다시 알림 시계는 사람이 화면을 받은 HANDED 에서만 돈다(스펙 REQ7)
            first.stopPaymentClock();
        }
        if (flow.phase().ended() || flow.phase() == PaymentPhase.DEFERRED) {
            // 이 화면 때문에 미룬 앞 결제의 확인을 이어 간다. 내역 읽기로 넘어간 결제는 그 이어 가기가 앞 결제부터 시킨다
            Long conversationId = first.conversationId();
            afterCommit(() -> continuations.resumeHeldLater(conversationId));
        }
    }


    PaymentFlow.Scope scopeOf(ConnectorAction row) {
        Long subtaskId = row.originExecutionId() == null ? null : subtaskExecutions.findSubtaskId(row.originExecutionId());
        return new PaymentFlow.Scope(subtaskId, row.conversationId());
    }


    /** 다시 연 주문서가 처음 보고와 다른 점이다. 상품, 수량, 금액만 본다. */
    static Optional<String> differences(PaymentSheet before, PaymentSheet after) {
        if (before == null || after == null) {
            return Optional.empty();
        }
        StringBuilder out = new StringBuilder();
        if (before.hasProduct() && after.hasProduct() && !Objects.equals(before.product(), after.product())) {
            out.append("상품이 「").append(before.product()).append("」에서 「").append(after.product()).append("」로 바뀌었다. ");
        }
        if (before.quantity() != null && after.quantity() != null && !before.quantity().equals(after.quantity())) {
            out.append("수량이 ").append(before.quantity()).append("개에서 ").append(after.quantity()).append("개로 바뀌었다. ");
        }
        if (before.amountKrw() != null && after.amountKrw() != null && !before.amountKrw().equals(after.amountKrw())) {
            out.append("금액이 ").append(before.amountKrw()).append("원에서 ").append(after.amountKrw()).append("원으로 바뀌었다. ");
        }
        return out.isEmpty() ? Optional.empty() : Optional.of(out.toString().trim() + " 사용자에게 다른 점을 알린다.");
    }


    /** 지금 트랜잭션이 커밋된 뒤 돌린다. 트랜잭션이 없으면 바로 돌린다. */
    static void afterCommit(Runnable task) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            task.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                task.run();
            }
        });
    }


    /**
     * 사람이 닫은 넘기기인가. 마침 단추("다 했어요", "인증하지 않을래요")뿐 아니라, 이어 하기가 같은 일을 다시 시키려고 놓은 것({@code UNAVAILABLE})과 대화가
     * 넘어가 닫은 것({@code MOVED_ON})도 든다. 이런 넘기기의 결제는 같은 승인이나 선택으로 다시 보내지 않는다(스펙 DECISION4).
     */
    static boolean answered(ConnectorAction row) {
        return row.handoff() != null && row.handoff().outcome() != null && ANSWERED.contains(row.handoff().outcome());
    }


    /**
     * 마지막 선택의 지금 시도에서 넘긴 화면 가운데 사람이 응답한 것이 있는가. 응답한 뒤 인증 화면이 또 떠 새 줄이 생겨도 앞선 응답은 남는다. 앞선 시도의 줄은 세지 않아 새로 고른
     * 선택의 결제를 막지 않는다.
     */
    private boolean answeredAttempt(Long rootId, PaymentFlow flow) {
        Instant sentAt = flow.choice().current().sentAt();
        return actions.findByPaymentRootIdOrderByIdAsc(rootId).stream().anyMatch(row -> answered(row) && !row.handoff().at().isBefore(sentAt));
    }


    /** 승인 줄 상태를 묶음 닫기에서 읽는다. */
    static boolean waitingAuthentication(ConnectorAction approval) {
        return approval.status() == ActionStatus.WAITING;
    }
}
