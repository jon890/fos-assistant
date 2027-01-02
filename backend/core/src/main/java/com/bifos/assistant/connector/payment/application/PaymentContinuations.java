package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.domain.LinkAddress;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.port.PaymentSubtaskInputs;
import com.bifos.assistant.connector.approval.domain.PaymentBundleHandoffs;
import com.bifos.assistant.connector.payment.application.port.PaymentOrderLookup;
import com.bifos.assistant.connector.payment.application.support.OrderDoubts;
import com.bifos.assistant.connector.payment.application.support.OriginStops;
import com.bifos.assistant.connector.payment.application.support.PaymentLeftScreens;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentKind;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentSettlement;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.dto.SentPayment;
import com.bifos.assistant.orchestration.subtask.application.port.UnconfirmedPayments;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 묶음의 일을 이어 간다(docs/features/connectors/payment-handoff/design.md 의 「두 경계」 의 이어 가기). 맡긴 일이면 그 하위 작업을 다시 실행하고, 없으면
 * 그 대화의 기본 비서 turn 을 연다. 정해 둔 글은 사용자 메시지로 저장하지 않는다. 사람이 연 화면이나 누른 단추가 시작한 일이라 사람 없음 표시를 달지 않는다.
 *
 * <p>글은 묶음의 지금 상태로 정한다. 하위 작업은 다시 실행할 때 {@link PaymentSubtaskInputs} 로 같은 글을 읽는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentContinuations implements PaymentOrderLookup, PaymentSubtaskInputs, UnconfirmedPayments {

    private static final DateTimeFormatter CONFIRMED_AT = DateTimeFormatter.ofPattern("M월 d일 HH:mm");
    /** 사용자가 닫은 결제를 이어 가는 담당과 결과를 전하는 비서가 함께 받는 글이다. 화면에는 결제 전 주문서가 남아 있을 수 있다. */
    private static final String ENDED_RULE = " 이 주문은 다시 결제하거나 구매하지 않는다. 화면에 주문서가 남아 있어도 이 결제의 단추를 누르라고 하거나 그 화면을 다시 넘기지 않고, "
        + "결제했는지 묻지 않는다. 결제 여부는 주문 내역에서 확인해 보라고까지만 말한다. 사용자가 함께 부탁했고 아직 사지 않은 다른 상품이 있으면 그 상품은 이어서 한다.";
    /** 확인을 마친 결제를 이어 가는 담당이 받는 글이다. 내역의 시각이나 번호로 다시 의심해 사용자가 답한 것을 또 묻지 않게 한다. */
    private static final String CONFIRMED_NEXT = " 확인이 끝난 결제이므로 내역을 다시 읽거나 그 주문이 맞는지 다시 묻지 않고, 결과에도 확인하지 못했다고 적지 않는다. "
        + "agent_report 의 결제 확인 칸은 applied 로 적는다. 사용자가 함께 부탁했고 아직 하지 않은 일이 있으면 이어서 하고, 없으면 achieved=true 로 보고한다.";
    private static final String TODO_DONE_ENDED = "사용자가 이 결제를 마쳤다고 알리고 닫았다. 결제 내역으로 확인한 것은 아니다.";
    private static final String TODO_CLOSED_ENDED = "사용자가 할 일을 닫았고 결제했는지는 모른다.";
    private static final String STOPPED_ENDED = "사용자가 이 결제를 그만뒀다고 알리고 닫았다.";
    /** 할 일로 내린 주문서다. 할 일을 이어 가지 않고 새로 넘기면 같은 주문의 결제 카드가 하나 더 열린다. */
    private static final String SHEET_DEFERRED = "마치지 못한 결제를 할 일로 옮겼다. 이미 결제됐을 수 있으니 새로 넘기지 않고, 사용자에게 주문 내역을 확인한 뒤 할 일의 \"지금 하기\" 로 이어 가라고 알린다.";
    /** 비서가 결제를 제출한 뒤 닫힌 묶음에 앞세운다. */
    private static final String SUBMITTED = "비서가 이 결제를 제출한 적이 있고 결제가 됐는지는 확인하지 못했다. ";
    /** 결과 모름으로 닫힌 결제의 글에 늘 붙인다. 결과를 전하는 비서가 내역에서 비슷한 줄을 보고 완료라고 말하지 않게 한다. */
    static final String UNKNOWN_RULE = "내역에 비슷한 결제완료 줄이 보여도 이번 결제가 완료됐다고도 안 됐다고도 말하지 않는다. "
        + "이번 결제인지 확정하지 못했다고 먼저 알리고 사용자에게 주문 내역 확인을 부탁한다.";
    private static final String SUBMITTED_UNKNOWN = "이미 결제 제출을 시도했다. 결제 결과가 확인되지 않았으므로, 사용자가 내역의 주문은 다른 주문이라고 답하기 전에는 다시 결제하거나 구매하지 않는다. " + UNKNOWN_RULE;

    private static final String SENT_UNCONFIRMED = "이미 결제 제출을 시도했고 결제 결과를 아직 확인하지 못했다. 다시 결제하거나 구매하지 않는다.";
    /** 결제가 됐을 수 있고 결과를 모르는 상태다. 사람이 아직 응답하지 않은 {@code HANDED} 와, 내역에 주문이 없는 것을 확인하고 다시 여는 상태는 들지 않는다. */
    private static final Set<PaymentPhase> UNCONFIRMED = Set.of(PaymentPhase.CHECKING, PaymentPhase.WRAPPING, PaymentPhase.LOOKUP, PaymentPhase.DEFERRED, PaymentPhase.UNKNOWN);

    /** 줄이 없다는 보고에 화면에서 본 근거를 함께 적게 한다. 근거가 없으면 서버가 읽지 못한 것으로 본다. */
    static final String EMPTY_GROUND = "줄이 없는 내역은 emptyHistories 에 화면이 보인 글과 본 기간, 조건을 적는다. 적지 않으면 읽지 못한 것으로 본다. ";
    /** 브라우저 작업 지식은 처음 제출한 뒤의 내역만 읽으라고 적는다. 비서가 두 글을 함께 받으면 하루 앞선 줄을 뺄 수 있어 어느 쪽을 따를지 적는다. */
    static final String PERIOD_FIRST = "작업 지식에 적힌 기간과 다르면 이 기간을 따른다. ";

    /** 주문서를 다시 넘기는 법이다. */
    private static final String REOPEN_SHEET = "주문서를 다시 열고 배송지, 쿠폰, 결제 수단을 처음과 같게 맞춘 뒤 "
        + "browser_page_read 로 읽은 결과의 안내대로 browser_page_act 의 handoff_required 로 결제 단추 앞에서 넘긴다. "
        + "넘기면서 사용자가 화면에서 할 일을 한 문장으로 말한다. 결제 단추는 누르지 않는다.";
    /** 다른 주문이라는 답을 받고 주문서를 다시 열라고 이어 시키는 횟수다. 하지 않고 끝나면 한 번만 더 시킨다. */
    private static final int REOPEN_INPUTS = 2;

    private final ConnectorActionRepository actions;
    private final PaymentFlowCodec codec;
    private final LastChoiceOffers choices;
    private final OrderDoubts doubts;
    private final AppUserRepository users;
    private final HandoffLoginContinuation conversations;
    private final SubtaskScheduler subtasks;
    private final ServiceTimeProperties serviceTime;
    private final BackgroundTasks tasks;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ObjectProvider<BrowserScreens> screens;
    private final UserBrowserRepository browsers;
    private final CardBrowserKeys keys;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final PaymentLeftScreens left;
    private final OriginStops stops;
    /** 화면을 닫은 뒤 이어 간 묶음과 그때의 기다림 시각이다. 같은 기다림을 두 번 시키지 않는다. */
    private final Map<Long, Instant> resumedAfterView = new ConcurrentHashMap<>();
    /** 같은 대화의 다른 결제 화면을 사람이 쥐어 내역 읽기를 미룬 묶음과 그 대화다. 앞서 넘긴 결제부터 시킨다. 서버가 다시 뜨면 기동 정리가 그 묶음을 닫는다. */
    private final Map<Long, Long> heldLookups = new ConcurrentSkipListMap<>();
    /** 묶음마다 대화의 비서에게 마지막으로 시킨 내역 읽기다. 여러 알림이 겹쳐도 한 읽기를 두 번 열지 않는다. */
    private final Map<Long, Reading> startedLookups = new ConcurrentHashMap<>();
    /** 묶음마다 대화의 비서에게 주문서를 다시 열라고 이어 시킨 횟수다. */
    private final Map<Long, Reopened> reopened = new ConcurrentHashMap<>();
    /** 묶음마다 도구 결과로 할 일을 주었거나 다시 열라고 이어 시킨 마지막 실행이다. 바로 그 실행을 사용자가 멈췄으면 이어 시키지 않는다. */
    private final Map<Long, Long> toldExecutions = new ConcurrentHashMap<>();


    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void request(Long rootId, Set<PaymentOrderReport.Source> sources) {
        toldExecutions.remove(rootId);
        ConnectorAction first = actions.findById(rootId).orElse(null);
        boolean opened = first != null && codec.open(first).filter(flow -> flow.lookup() != null && flow.lookup().entry() == PaymentEntry.OPEN).isPresent();
        if (!opened) {
            resume(rootId);
        } else if (!viewed(first)) {
            screenClosed(rootId);
        }
        // 사람이 만료된 화면을 아직 보고 있으면 화면을 닫을 때 시킨다({@link PaymentScreenTurns})
    }


    /** 비서 차례인 묶음이지만 사람이 그 결제 화면을 보고 있다. 화면을 닫을 때까지 비서에게 시키지 않는다. */
    private boolean held(ConnectorAction first, PaymentFlow flow) {
        return PaymentScreenTurns.ASSISTANT.contains(flow.phase()) && viewed(first);
    }


    /** 사람이 그 결제 묶음의 열린 화면을 지금 보고 있는가. */
    boolean viewed(ConnectorAction first) {
        return actions.findByPaymentRootIdOrderByIdAsc(first.id()).stream()
            .anyMatch(row -> PaymentBundleHandoffs.closedByBundle(row) && row.handoff().closedAt() == null
                && screens.getObject().viewing(row.userId(), row.publicId()));
    }


    /** 사람이 만료된 결제 화면을 보고 있지 않다. 기다리는 일을 한 번만 시킨다. */
    void screenClosed(Long rootId) {
        ConnectorAction first = actions.findById(rootId).orElse(null);
        if (first == null) {
            return;
        }
        Instant since = first.paymentWaitSince();
        if (since != null && claim(rootId, since).filter(asked -> !asked.isBefore(since)).isEmpty()) {
            resume(rootId);
        } else {
            readOwnerAgain(first);
        }
    }


    /**
     * 만료된 결제 화면의 내역을 읽을 차례에 사람이 카드를 마쳤다. 사람이 화면을 보느라 미룬 읽기가 있으면 지금 시킨다. 카드가 닫힌 뒤에 온 화면 닫힘은 아무 일도 시키지
     * 않기 때문이다. 이미 시킨 읽기는 다시 시키지 않는다.
     *
     * @param before 마치기 전의 기다림 시각. 마침은 기다림 시각을 새로 적는다
     */
    public void finishedWhileReading(Long rootId, Instant before) {
        ConnectorAction first = actions.findById(rootId).orElse(null);
        Instant since = first == null ? null : first.paymentWaitSince();
        if (since == null) {
            return;
        }
        Optional<Instant> asked = claim(rootId, since);
        if (asked.isEmpty() || asked.get().isBefore(since) && !asked.get().equals(before)) {
            resume(rootId);
        } else {
            readOwnerAgain(first);
        }
    }


    /**
     * 그 기다림의 일을 시켰다고 적는다. 화면 닫힘과 마침이 함께 와도 앞선 기다림이 뒤의 것을 덮지 않는다.
     *
     * @return 그 전에 적어 둔 기다림 시각. 없으면 빈 값이다
     */
    private Optional<Instant> claim(Long rootId, Instant since) {
        AtomicReference<Instant> asked = new AtomicReference<>();
        resumedAfterView.compute(rootId, (id, before) -> {
            asked.set(before);
            return before == null || before.isBefore(since) ? since : before;
        });
        return Optional.ofNullable(asked.get());
    }


    /** 결제 카드가 만든 사람 차례가 끝났을 수 있다. 다른 카드가 열려 있으면 다시 읽어도 사람 차례로 남는다. 다시 읽지 못해도 비서에게 시키는 일은 그대로 한다. */
    private void readOwnerAgain(ConnectorAction first) {
        try {
            events.publishEvent(new BrowserOwnerChanged(first.userId()));
        } catch (RuntimeException ex) {
            log.warn("결제를 이어 가기 전에 브라우저 차례를 다시 읽지 못했다 rootId={} kind={}", first.id(), ex.getClass().getSimpleName());
        }
    }


    /** 결제 뒤 화면의 팝업을 정리하게 한다. */
    public void wrapUp(Long rootId) {
        resume(rootId);
    }


    /** 사용자의 답을 받아 지금 실행이 바로 주문서를 다시 연다. 비서에게 새로 시키지 않고 브라우저가 누구 차례인지만 다시 읽는다. */
    void ownerChanged(Long rootId) {
        actions.findById(rootId).ifPresent(this::readOwnerAgain);
    }


    /**
     * 도는 답에 도구 결과로 내역을 읽거나 주문서를 다시 열라고 했다. 그 답이 다른 상품의 결제 화면을 먼저 넘기거나 하지 않고 끝날 수 있어, 나중에 이어 갈 확인으로 적는다. 하위
     * 작업은 실행이 끝날 때 묶음의 상태를 다시 읽으므로 적지 않는다.
     *
     * @param executionId 그 도구 결과를 받은 실행
     */
    void told(Long rootId, PaymentFlow flow, Long executionId) {
        if (flow.scope().subtaskId() == null && owed(flow)) {
            if (executionId != null) {
                toldExecutions.put(rootId, executionId);
            }
            heldLookups.put(rootId, flow.scope().conversationId());
        }
    }


    /** 비서가 아직 하지 않았으면 이어 시킬 일인가. 내역 읽기와, 다른 주문이라는 답을 받고 주문서를 다시 여는 일이다. */
    private static boolean owed(PaymentFlow flow) {
        return Reading.of(flow) != null;
    }


    /** 주문서를 다시 맞춰 넘기거나 새 승인 카드를 준비하게 한다. */
    void reprepare(Long rootId) {
        resume(rootId);
    }


    /**
     * 할 일이 닫혀 끝난 묶음의 하위 작업을 깨워 기다림을 다시 읽게 한다. 이어 갈 글은 없다. 하위 작업이 없는 대화 묶음은 할 일이 없다.
     *
     * <p>할 일이 닫힌 사건의 커밋 뒤 단계에서도 불린다. 그 자리는 끝난 트랜잭션이 아직 묶여 있어 활성 트랜잭션 밖에서만 도는 사용자 잠금이 거절하므로, 부르는 쪽과
     * 상관없이 늘 새 스레드에서 한다.
     */
    void wake(Long rootId) {
        try {
            tasks.start("payment-wake-" + rootId, () -> wakeSubtask(rootId));
        } catch (RuntimeException | Error ex) {
            log.warn("결제 할 일이 닫힌 하위 작업을 깨우는 스레드를 띄우지 못했다 rootId={} kind={}", rootId, ex.getClass().getSimpleName());
        }
    }


    private void wakeSubtask(Long rootId) {
        try {
            ConnectorAction first = actions.findById(rootId).orElse(null);
            PaymentFlow flow = first == null ? null : codec.open(first).orElse(null);
            if (flow != null && flow.scope().subtaskId() != null) {
                subtasks.requestResume(first.userId(), flow.scope().subtaskId());
            }
        } catch (RuntimeException ex) {
            log.warn("결제 할 일이 닫힌 하위 작업을 깨우지 못했다 rootId={} kind={}", rootId, ex.getClass().getSimpleName());
        }
    }


    /** 그 대화에서 다른 결제 화면 때문에 미룬 내역 읽기를 시킨다. 화면을 쥔 결제가 끝날 때 부른다. 커밋 뒤 단계에서도 부르므로 새 스레드에서 한다. */
    void resumeHeldLater(Long conversationId) {
        if (conversationId == null || !heldLookups.containsValue(conversationId)) {
            return;
        }
        try {
            tasks.start("payment-held-lookup-" + conversationId, () -> resumeHeld(conversationId));
        } catch (RuntimeException | Error ex) {
            log.warn("미룬 결제 내역 읽기를 시키는 스레드를 띄우지 못했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
        }
    }


    /** 알림을 놓쳐 남은 미룬 내역 읽기를 시킨다. 시간 제한 일정이 부른다. */
    void resumeHeld() {
        Set.copyOf(heldLookups.values()).forEach(this::resumeHeld);
    }


    /** 미룬 결제의 화면을 사람이 다시 보고 있으면 그대로 남긴다. 화면을 닫을 때 {@link #screenClosed} 가 시키고, 그 알림을 놓치면 다음 차례에 시킨다. */
    private void resumeHeld(Long conversationId) {
        heldLookups.forEach((rootId, conversation) -> {
            if (!conversation.equals(conversationId)) {
                return;
            }
            try {
                ConnectorAction first = actions.findById(rootId).orElse(null);
                PaymentFlow flow = first == null ? null : codec.open(first).orElse(null);
                if (flow == null || !owed(flow)) {
                    heldLookups.remove(rootId);
                } else if (!blocked(first, flow) && heldLookups.remove(rootId) != null) {
                    restartHeldWait(rootId, conversation);
                    resume(rootId);
                }
            } catch (RuntimeException ex) {
                log.warn("미룬 결제 내역 읽기를 시키지 못했다 rootId={} kind={}", rootId, ex.getClass().getSimpleName());
            }
        });
    }


    /** 기다림 시각을 적지 못하면 미룬 것으로 되돌려 다음 차례에 다시 시킨다. 지운 채 두면 확인을 시키지 못하고 시간 제한에 닫힌다. */
    private void restartHeldWait(Long rootId, Long conversationId) {
        try {
            restartWait(rootId);
        } catch (RuntimeException ex) {
            heldLookups.put(rootId, conversationId);
            throw ex;
        }
    }


    /** 미룬 내역 읽기를 이제 시키므로 시간 제한을 처음부터 센다. */
    private void restartWait(Long rootId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Long userId = actions.findUserIdById(rootId).orElseThrow();
            users.findByIdForUpdate(userId).orElseThrow();
            ConnectorAction first = actions.findByIdForUpdate(rootId).orElseThrow();
            codec.open(first).filter(PaymentContinuations::owed).ifPresent(flow -> codec.seal(first, flow, now));
        });
        // 화면을 닫은 뒤 이미 시킨 기다림이면, 늦게 온 닫힘 알림이 바뀐 시각을 새 기다림으로 보고 또 시키지 않게 한다
        resumedAfterView.computeIfPresent(rootId, (id, since) -> now);
    }


    /**
     * 대화의 비서가 이 묶음의 일을 지금 시작해도 되는가. 이어 가기를 열기 직전에 한 번만 묻는다. 이 결제나 다른 결제의 화면을 사람이 쥐었으면 읽을 수 없으므로 내역 읽기를 미루고
     * 거짓이다. 그사이 새 읽기로 바뀌었거나 끝난 읽기, 다른 알림이 먼저 연 읽기도 거짓이다.
     *
     * @param reading 시키려는 내역 읽기나 다시 열기. 그 밖의 일이면 null 이고 늘 참이다
     */
    private boolean ready(Long rootId, Reading reading) {
        if (reading == null) {
            return true;
        }
        ConnectorAction first = actions.findById(rootId).orElse(null);
        PaymentFlow flow = first == null ? null : codec.open(first).orElse(null);
        Reading now = Reading.of(flow);
        if (now == null || !Objects.equals(now.lookupId(), reading.lookupId()) || !Objects.equals(now.answerId(), reading.answerId())) {
            return false;
        }
        Long conversationId = flow.scope().conversationId();
        if (stops.stopped(toldExecutions.get(rootId))) {
            // 사용자가 답을 멈췄다. 하지 않고 끝난 것이 아니므로 다시 시키지 않는다
            heldLookups.remove(rootId);
            return false;
        }
        // 먼저 적고 본다. 보는 사이 그 화면이 끝나도 어느 한쪽은 이어 간다. 둘 다 이어 가면 아래에서 먼저 적은 쪽만 연다
        heldLookups.put(rootId, conversationId);
        if (blocked(first, flow)) {
            log.info("결제 화면이 열려 있어 결제를 이어 가기를 미룸 rootId={}", rootId);
            return false;
        }
        heldLookups.remove(rootId);
        if (reading.answerId() != null) {
            int times = reopened.compute(rootId, (id, last) -> Reopened.next(last, reading.answerId())).times();
            if (times < REOPEN_INPUTS) {
                // 하지 않고 끝나면 한 번 더 시킨다. 넘겼으면 묶음의 상태가 바뀌어 다음 차례에 지운다
                heldLookups.put(rootId, conversationId);
            }
            return times <= REOPEN_INPUTS;
        }
        AtomicReference<Reading> before = new AtomicReference<>();
        startedLookups.compute(rootId, (id, last) -> {
            before.set(last);
            return reading.follows(last) ? reading : last;
        });
        return reading.follows(before.get());
    }


    /** 이 결제나 다른 결제의 화면을 사람이 쥐고 있는가. 주문서를 다시 여는 일은 로그인처럼 비서가 사람에게 넘긴 다른 카드가 열려 있는 동안에도 기다린다. */
    private boolean blocked(ConnectorAction first, PaymentFlow flow) {
        return viewed(first) || otherScreenHeld(first)
            || flow.phase() == PaymentPhase.REOPENING && actions.mayHaveHandedSince(first.userId(), first.id(), clock.instant());
    }


    /**
     * 주문서를 다시 열라고 이어 시킨 횟수다. 사용자가 새로 답하면 처음부터 센다.
     *
     * @param answerId 다른 주문이라는 답을 받은 실행
     */
    private record Reopened(Long answerId, int times) {

        static Reopened next(Reopened last, Long answerId) {
            return new Reopened(answerId, last == null || !last.answerId().equals(answerId) ? 1 : last.times() + 1);
        }
    }

    /**
     * 비서에게 시키는 내역 읽기나, 다른 주문이라는 답을 받고 주문서를 다시 여는 일이다.
     *
     * @param lookupId 내역 읽기의 번호. 다시 여는 일이면 null
     * @param answerId 다시 여는 일이면 다른 주문이라는 답을 받은 실행. 내역 읽기면 null
     * @param again 주문 시각을 되물은 뒤 사람이 결제를 마쳐, 같은 번호로 내역을 새로 읽는 것인가
     */
    private record Reading(UUID lookupId, Long answerId, boolean again) {

        /** 이어 시킬 차례가 아니면 null 이다. */
        static Reading of(PaymentFlow flow) {
            if (flow != null && reopensAfterAnswer(flow)) {
                return new Reading(null, flow.answers().lastAnswer(), false);
            }
            return flow == null || flow.phase() != PaymentPhase.LOOKUP || flow.lookup() == null ? null
                : new Reading(flow.lookup().lookupId(), null, flow.timeAsked() && flow.lookup().entry() == PaymentEntry.FINISH);
        }


        /** 마지막으로 시킨 읽기 다음에 시킬 것인가. 같은 읽기나 이미 새로 읽은 번호의 앞 읽기면 아니다. */
        boolean follows(Reading last) {
            return last == null || !lookupId.equals(last.lookupId()) || again && !last.again();
        }
    }


    /** 같은 대화의 다른 결제 화면을 사람이 쥐었거나 서버가 확인하는 중인가. 그동안에는 비서가 이 결제의 내역을 읽지 못한다. */
    boolean otherScreenHeld(ConnectorAction first) {
        return otherRoots(first).anyMatch(other -> codec.open(other).filter(flow -> screenHeld(other, flow)).isPresent());
    }


    private boolean screenHeld(ConnectorAction first, PaymentFlow flow) {
        if (flow.phase() == PaymentPhase.CHECKING || flow.phase() == PaymentPhase.WRAPPING) {
            return true;
        }
        // 만료를 확인한 화면은 카드가 열려 있어도 사람이 보고 있지 않으면 비서 차례다
        return PaymentScreenTurns.ASSISTANT.contains(flow.phase()) ? viewed(first)
            : bundleHandoffs(first).anyMatch(handoff -> openNow(first, handoff));
    }


    /** 이번에 켠 브라우저에서 넘긴 열린 카드인가. 그 전에 넘긴 카드의 화면은 이미 없어 사람이 쥔 것으로 세지 않는다. 브라우저 차례를 정하는 기준({@code BrowserHumanCards})과 같다. */
    private boolean openNow(ConnectorAction first, ActionHandoff handoff) {
        return handoff.closedAt() == null
            && browsers.find(keys.of(first)).map(UserBrowser::screenSince).filter(since -> !handoff.at().isBefore(since)).isPresent();
    }


    /**
     * 다른 결제 화면 때문에 이 결제의 내역을 읽을 시간이 모자랐는가. 그 화면이 열려 있거나, 닫히거나 비서 차례가 된 지 시간 제한이 지나지 않았으면 참이다.
     *
     * <p>사람이 화면을 열고 그대로 떠나면 그 화면은 끝나는 때가 없다. 그래서 미루기 시작한 때부터 {@code holdLimit} 가 지나면 열려 있어도 그때 끝난 것으로 본다. 미루기 시작한 때는
     * 내역 읽기를 시작한 뒤 처음 넘긴 다른 화면의 시각이라, 화면을 거듭 넘겨도 늘어나지 않는다.
     *
     * @param startedAt 이 결제의 내역 읽기를 시작한 시각
     * @param before 시간 제한이 지난 것으로 보는 시각
     */
    boolean lookupHeldSince(ConnectorAction first, Instant startedAt, Instant before, Duration holdLimit) {
        List<ConnectorAction> others = otherRoots(first).toList();
        Instant heldFrom = others.stream().flatMap(other -> bundleHandoffs(other)
            .filter(handoff -> handoff.closedAt() == null ? openNow(other, handoff) : !handoff.closedAt().isBefore(startedAt)))
            .map(ActionHandoff::at).min(Comparator.naturalOrder()).filter(at -> at.isAfter(startedAt)).orElse(startedAt);
        if (heldFrom.plus(holdLimit).isBefore(before)) {
            return false;
        }
        return others.stream().anyMatch(other -> codec.open(other).filter(flow -> screenHeld(other, flow)
            || flow.phase() == PaymentPhase.LOOKUP && other.paymentWaitSince() != null && !other.paymentWaitSince().isBefore(before)
            || bundleHandoffs(other).anyMatch(handoff -> handoff.closedAt() != null && !handoff.closedAt().isBefore(before))).isPresent());
    }


    /**
     * 주문서를 다시 여는 일이 로그인처럼 사람에게 넘긴 다른 카드를 기다리느라 시간이 모자랐는가. 그 카드가 열려 있거나 닫힌 지 시간 제한이 지나지 않았으면 참이다. 다시 열 차례가 된 때부터
     * {@code holdLimit} 가 지나면 카드가 열려 있어도 그때 끝난 것으로 본다. 보는 카드는 {@link #blocked} 와 같다. 비서가 보낸 결제를 다시 준비하는 일은 늘리지 않는다.
     *
     * @param before 시간 제한이 지난 것으로 보는 시각
     */
    boolean reopeningHeldSince(ConnectorAction first, PaymentFlow flow, Instant before, Duration holdLimit) {
        return flow.kind() == PaymentKind.ORDER_SHEET && !first.paymentWaitSince().plus(holdLimit).isBefore(before)
            && actions.mayHaveHandedSince(first.userId(), first.id(), before);
    }


    private Stream<ConnectorAction> otherRoots(ConnectorAction first) {
        return first.conversationId() == null ? Stream.empty()
            : actions.findPaymentRoots(first.userId(), first.conversationId()).stream().filter(other -> !other.id().equals(first.id()));
    }


    private Stream<ActionHandoff> bundleHandoffs(ConnectorAction first) {
        return actions.findByPaymentRootIdOrderByIdAsc(first.id()).stream().filter(PaymentBundleHandoffs::closedByBundle).map(ConnectorAction::handoff);
    }


    private void resume(Long rootId) {
        ConnectorAction first = actions.findById(rootId).orElse(null);
        heldLookups.remove(rootId);
        if (first == null) {
            return;
        }
        // 이 결제의 화면 때문에 미룬 앞 결제가 있으면 그 확인부터 시킨다
        codec.open(first).map(flow -> flow.scope().conversationId()).ifPresent(this::resumeHeld);
        try {
            // 화면을 닫은 뒤에 만료를 확인했으면 닫을 때는 아직 사람 차례였다. 시키기 전에 언제나 다시 읽는다
            readOwnerAgain(first);
            PaymentFlow flow = codec.open(first).orElse(null);
            String text = flow == null ? null : text(first, flow);
            if (text == null) {
                return;
            }
            if (flow.scope().subtaskId() != null) {
                subtasks.requestResume(first.userId(), flow.scope().subtaskId());
                return;
            }
            Long continuedFrom = (reopensAfterAnswer(flow) ? Optional.of(flow.answers().lastAnswer())
                : Optional.ofNullable(flow.lookup()).map(PaymentFlow.Lookup::answerExecutionId)).orElseGet(() -> handedBy(first));
            users.findById(first.userId()).ifPresent(user -> conversations.continueQuietly(
                new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()), flow.scope().conversationId(),
                continuedFrom, text, () -> ready(rootId, Reading.of(flow)), executionId -> {
                    if (reopensAfterAnswer(flow)) {
                        toldExecutions.put(rootId, executionId);
                    }
                }));
        } catch (RuntimeException ex) {
            // 이어 가지 못하면 묶음은 기다리는 상태로 남고 시간 제한이 결과 모름으로 닫는다
            log.warn("결제 묶음을 이어 가지 못했다 rootId={} kind={}", rootId, ex.getClass().getSimpleName());
        }
    }


    /**
     * 이어 가는 답이 브라우저 차례 자리를 물려받을 실행이다. 다시 연 주문서나 추가 인증은 묶음을 연 실행이 아니라 이어 간 실행이 넘기므로 마지막으로 넘긴 실행을 고른다. 넘긴
     * 줄이 없으면 묶음을 연 실행이다.
     */
    private Long handedBy(ConnectorAction first) {
        return actions.findByPaymentRootIdOrderByIdAsc(first.id()).stream().filter(row -> row.handoff() != null)
            .map(ConnectorAction::originExecutionId).filter(Objects::nonNull).reduce((before, last) -> last).orElse(first.originExecutionId());
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<State> of(Long subtaskId, Long resuming) {
        Set<Long> roots = new HashSet<>();
        boolean busy = false;
        boolean deferred = false;
        boolean resumed = false;
        String input = null;
        boolean delivered = false;
        for (ConnectorAction first : actions.findPaymentRootsOfSubtask(subtaskId)) {
            boolean pressed = first.id().equals(resuming);
            // 이어 갈 글이 생기는지만 본다. 시각은 글에 쓰지 않는다
            PaymentFlow flow = codec.open(first).map(opened -> pressed ? opened.resumedLookup(opened.orderSince()) : opened).orElse(null);
            if (flow == null || flow.phase() == PaymentPhase.HANDED || flow.phase().ended()) {
                continue;
            }
            roots.add(first.id());
            boolean told = !pressed && delivered(subtaskId, first) && !(reopensAfterAnswer(flow) && succeededSince(subtaskId, first) < REOPEN_INPUTS);
            var fresh = flow.kind() == PaymentKind.LAST_CHOICE && flow.phase() == PaymentPhase.REAPPROVING
                ? choices.freshSelection(subtaskId, first.id()).orElse(null) : null;
            // 할 일로 내린 묶음은 할 일이 닫히거나 "지금 하기" 를 누를 때까지 하위 작업을 끝내지 않고 붙잡는다(설계 「다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)」)
            if (flow.phase() == PaymentPhase.CHECKING || flow.phase() == PaymentPhase.RESUBMITTING || held(first, flow)) {
                busy = true;
            } else if (flow.phase() == PaymentPhase.DEFERRED) {
                deferred = true;
            } else if (flow.phase() == PaymentPhase.WRAPPING && told) {
                // 정리는 한 번만 시킨다. 그 실행이 끝나면 서버가 화면을 판단해 완료나 내역 읽기로 넘긴다
                busy = true;
            } else if (fresh != null && !(flow.resumed() && doubts.awaitsAnswerOrRecheck(subtaskId))) {
                // 조회 지시만으로 다시 실행하지 않는다. 새 답이나 화면 반환이 오면 이어 갈 수 있도록 미보고 지시로 남긴다.
                if (input == null && flow.resumed() && choices.chosenSelection(fresh).filter(choice -> awaitingOrderReport(first.userId(), subtaskId, choice)).isPresent()) {
                    input = "결제 전 주문 내역 확인 결과를 아직 보고하지 않았다. 결제를 다시 제출하지 않는다.";
                    delivered = true;
                }
                continue;
            } else if (input == null || delivered) {
                // 아직 시키지 않은 묶음이 있으면 그것부터 시킨다. 보고 없이 끝난 일은 다시 시키지 않고 시간 제한이 닫는다
                // 내역에 애매한 주문이 있어 승인을 거뒀으면 "내역에 없다" 는 글로 새 카드를 열게 하지 않는다
                String text = inDoubt(flow, subtaskId).isPresent() ? doubts.next(subtaskId).orElse(null) : text(first, flow);
                if (text != null && (input == null || !told)) {
                    input = text;
                    delivered = told;
                    resumed = flow.resumed() && !told;
                }
            }
        }
        return roots.isEmpty() ? Optional.empty() : Optional.of(new State(roots, busy || deferred && !resumed, input, delivered, resumed));
    }


    /** 조회 번호를 받지 않았거나 이전 확인 뒤 화면을 다시 돌려받았어도, 새 확인 없이 성공으로 끝내지 않는다. */
    private boolean awaitingOrderReport(Long userId, Long subtaskId, LastChoice choice) {
        var check = choice.orderCheck();
        if (check != null && !check.absent()) {
            return !check.maybeOrdered();
        }
        return actions.findPlainHandoffs(userId, subtaskId, PaymentFlows.tabsOf(choice)).stream()
            .map(row -> row.handoff().closedAt())
            .anyMatch(at -> at != null && (choice.chosenAt() == null || !at.isBefore(choice.chosenAt())) && (check == null || !check.absentSince(at)));
    }


    @Override
    @Transactional(readOnly = true)
    public SentPayment sentPayment(Long subtaskId) {
        // 내역에 주문이 없다고 확인하고 다시 준비하거나 다시 고르는 결제는 결과가 정해진 것이다. 읽은 주문이 이번 주문인지 사람에게 묻는 중이면 아직 정해지지 않았다
        return actions.findPaymentRootsOfSubtask(subtaskId).stream().map(codec::open).flatMap(Optional::stream)
            .filter(flow -> flow.kind() != PaymentKind.ORDER_SHEET && !flow.phase().ended())
            .filter(flow -> !OrderChecks.SENT_BEFORE.contains(flow.phase()) || inDoubt(flow, subtaskId).isPresent())
            .map(flow -> flow.phase() == PaymentPhase.DEFERRED ? SentPayment.DEFERRED : SentPayment.CHECKING)
            .max(Comparator.naturalOrder()).orElse(SentPayment.NONE);
    }


    /** 내역에 이번 주문인지 가릴 수 없는 줄이 있어 새 카드를 열기 전에 사람에게 묻는 중이면 그 확인이다. 새 카드가 열리면 비어 있다. */
    private Optional<LastChoice.OrderCheck> inDoubt(PaymentFlow flow, Long subtaskId) {
        return flow.kind() == PaymentKind.LAST_CHOICE && flow.phase() == PaymentPhase.REAPPROVING ? choices.doubtful(subtaskId) : Optional.empty();
    }


    /** 묶음이 지금 일을 기다리기 시작한 뒤에 시작한 그 하위 작업의 실행이 이미 성공으로 끝났는가. 브라우저 차례에 막혀 화면을 만지지 못한 실행은 세지 않아 차례가 오면 다시 시킨다. 실패한 실행은 지금처럼 하위 작업의 실패가 끝을 정한다. */
    boolean delivered(Long subtaskId, ConnectorAction first) {
        AgentExecution last = subtaskExecutions.findLastSucceededOwn(subtaskId);
        return last != null && last.startedAt() != null && first.paymentWaitSince() != null && last.startedAt().isAfter(first.paymentWaitSince())
            && subtaskExecutions.countBrowserWait(last.id()) == 0;
    }


    private long succeededSince(Long subtaskId, ConnectorAction first) {
        return subtaskExecutions.countSucceededOwnSince(subtaskId, first.paymentWaitSince());
    }


    /**
     * 주문서를 다시 열라는 글을 한 번 받은 하위 작업이 넘기지 않고 끝나 한 번 더 시킨 참인가. 그 끝이 시간 제한 안이면 두 번째 실행을 기다린다.
     *
     * @param before 시간 제한이 지난 것으로 보는 시각
     */
    boolean reopeningAgain(ConnectorAction first, PaymentFlow flow, Instant before) {
        Long subtaskId = flow.scope().subtaskId();
        if (subtaskId == null || !reopensAfterAnswer(flow) || first.paymentWaitSince() == null || succeededSince(subtaskId, first) != 1) {
            return false;
        }
        AgentExecution last = subtaskExecutions.findLastSucceededOwn(subtaskId);
        return last != null && last.finishedAt() != null && !last.finishedAt().isBefore(before);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> noRetryReason(Long subtaskId, Instant since) {
        // 내역의 주문이 이번 주문이거나 모르겠다고 답한 구매를 다시 시키면 비서가 같은 것을 또 묻는다
        return paymentReason(subtaskId, since, (first, flow) -> reason(first, flow, false)).or(() -> doubts.ended(subtaskId));
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> failureReason(Long subtaskId, Instant since) {
        return results(subtaskId, since, false, (first, flow) -> reason(first, flow, true));
    }


    /**
     * 사람에게 넘긴 주문서 가운데 결제를 확인했거나 결과를 아직 모르거나 할 일로 내린 것의 까닭이다. 할 일로 내린 것은 자동으로 다시 하지 않는 판정에는 넣지 않는다.
     * 사람이 닫은 결제는 {@link PaymentFlows#closedPayments} 가 본다.
     *
     * @param startedAt 실행이 시작한 시각. 그 전에 확인을 마친 결제는 뺀다. null 이면 빼지 않는다
     */
    Optional<String> sheetReasons(Long subtaskId, Instant since, Instant startedAt) {
        return paymentReason(subtaskId, since, (first, flow) -> {
            if (flow.kind() != PaymentKind.ORDER_SHEET || flow.phase().closedByUser() || confirmedBefore(flow, startedAt)) {
                return Optional.empty();
            }
            return flow.phase() == PaymentPhase.DEFERRED ? deferredSheet(first, flow) : sheetReason(first, flow);
        });
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> endedPayment(Long subtaskId, Instant since) {
        List<Reason> reasons = new ArrayList<>();
        for (ConnectorAction first : actions.findPaymentRootsOfSubtask(subtaskId)) {
            codec.open(first).flatMap(flow -> Reason.of(flow.stoppedAt(), flow, endedText(flow))).filter(reason -> since == null || !reason.at().isBefore(since)).ifPresent(reasons::add);
        }
        return joined(reasons);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> confirmedInput(Long paymentRootId) {
        return actions.findById(paymentRootId).flatMap(codec::open).filter(flow -> flow.phase().confirmed())
            .map(flow -> flow.productName().map(name -> "「" + name + "」: ").orElse("") + confirmedText(flow) + CONFIRMED_NEXT);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> paymentFacts(Long subtaskId, Instant since) {
        return results(subtaskId, since, true, (first, flow) -> switch (flow.phase()) {
            case DONE, PAYMENT_CONFIRMED -> Reason.of(flow.orderSince(), flow, confirmedText(flow));
            case UNKNOWN -> reason(first, flow, true);
            case TODO_DONE, TODO_CLOSED, STOPPED -> Reason.of(flow.stoppedAt(), flow, endedText(flow));
            default -> Optional.empty();
        });
    }


    /**
     * 결제마다의 결과에 사용자가 답한 사실을 더한다. 결제를 보내지 않고 끝나 묶음이 없는 구매도 같다.
     *
     * <p>모르겠다고 답한 뒤에 결제를 확인했거나 사용자가 닫았으면 옛 사실이라 넣지 않는다. 결과 모름으로 닫힌 구매나 재개 후 성공한 구매에서 이번 주문이라고 답했으면, 물었던 그 결제의 글에만 그 답을 넣는다.
     */
    private Optional<String> results(Long subtaskId, Instant since, boolean includeResumed, BiFunction<ConnectorAction, PaymentFlow, Optional<Reason>> reasonOf) {
        var same = doubts.toldSame(subtaskId);
        Long asked = same.flatMap(fact -> choices.doubtfulPayment(subtaskId)).orElse(null);
        var payments = paymentReason(subtaskId, since, (first, flow) -> {
            if (first.id().equals(asked) && flow.kind() == PaymentKind.LAST_CHOICE) {
                if (flow.phase() == PaymentPhase.UNKNOWN) {
                    return answeredSame(flow, same.orElseThrow());
                }
                if (includeResumed && resumedAnswer(subtaskId, flow)) {
                    // 재승인 때 상품이 바뀔 수 있어 이전 제출의 상품과 금액을 사용자 답에 붙이지 않는다.
                    return Optional.of(new Reason(flow.choice().current().sentAt(), "재개 뒤 물어본 주문", null,
                        flow.submitCountFact() + "앞서 결제를 제출했지만 그 결과는 확인하지 못했다. " + answerText(flow, same.orElseThrow())));
                }
            }
            return reasonOf.apply(first, flow);
        });
        var unsure = doubts.told(subtaskId).filter(fact -> choices.doubtful(subtaskId).filter(check -> settledSince(subtaskId, check.startedAt())).isEmpty());
        var parts = Stream.of(payments, unsure).flatMap(Optional::stream).toList();
        return parts.isEmpty() ? Optional.empty() : Optional.of(String.join("\n", parts));
    }


    /** 재개한 구매는 답을 전한 뒤에도 재승인 단계에 남는다. 질문한 내역을 읽은 뒤 다시 제출했으면 앞선 답으로 결과를 알리지 않는다. */
    private boolean resumedAnswer(Long subtaskId, PaymentFlow flow) {
        return flow.phase() == PaymentPhase.REAPPROVING && flow.resumed() && flow.choice() != null
            && choices.doubtful(subtaskId).filter(check -> !flow.choice().current().sentAt().isAfter(check.startedAt())).isPresent();
    }


    /** 이번 주문이라고 답한 사실이다. 두 번 이상 제출했으면 다른 시도도 주문됐을 수 있어 중복을 봐 달라는 말을 잇는다. */
    private static Optional<Reason> answeredSame(PaymentFlow flow, String answer) {
        return Reason.of(flow.choice() == null ? flow.orderSince() : flow.choice().current().sentAt(), flow,
            flow.submitCountFact() + SUBMITTED + answerText(flow, answer));
    }


    private static String answerText(PaymentFlow flow, String answer) {
        return answer + (flow.submitCountFact().isEmpty() ? "" : " " + PaymentSettlement.Earlier.UNKNOWN.fact());
    }


    private boolean settledSince(Long subtaskId, Instant since) {
        return actions.findPaymentRootsOfSubtask(subtaskId).stream().map(codec::open).flatMap(Optional::stream)
            .map(flow -> flow.phase().confirmed() ? flow.confirmedAt() : flow.phase().closedByUser() ? flow.stoppedAt() : null)
            .anyMatch(at -> at != null && at.isAfter(since));
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> unconfirmedPayment(Long subtaskId, Instant since) {
        return paymentReason(subtaskId, since, (first, flow) -> UNCONFIRMED.contains(flow.phase()) && !closedUnpaid(flow) ? unconfirmedReason(first, flow) : Optional.empty());
    }


    /** 넘긴 주문서는 까닭이 없으면 내역에서 결제되지 않은 것을 확인한 것이다. 비서가 보낸 결제는 까닭이 없어도 결과를 모른다. */
    private Optional<Reason> unconfirmedReason(ConnectorAction first, PaymentFlow flow) {
        if (flow.kind() != PaymentKind.ORDER_SHEET) {
            return reason(first, flow, true).or(() -> Reason.of(flow.orderSince(), flow, SENT_UNCONFIRMED));
        }
        return flow.phase() == PaymentPhase.DEFERRED ? deferredSheet(first, flow) : sheetReason(first, flow);
    }


    private Optional<Reason> deferredSheet(ConnectorAction first, PaymentFlow flow) {
        return Reason.of(lastClosedAt(handed(first)), flow, SHEET_DEFERRED);
    }


    /** 결과 모름으로 닫혔지만 내역에서 결제되지 않은 것을 확인한 마지막 선택인가. */
    private static boolean closedUnpaid(PaymentFlow flow) {
        return flow.phase() == PaymentPhase.UNKNOWN && flow.choice() != null && flow.choice().current().unpaid();
    }


    @Override
    @Transactional(readOnly = true)
    public boolean unconfirmed(Long subtaskId, Instant since) {
        return paymentReason(subtaskId, since,
            (first, flow) -> flow.phase() == PaymentPhase.UNKNOWN ? reason(first, flow, true) : Optional.empty()).isPresent();
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> unknownPayment(DelegatedSubtask subtask, Instant since) {
        return paymentReason(subtask.id(), since,
            (first, flow) -> flow.phase() == PaymentPhase.UNKNOWN || flow.phase() == PaymentPhase.LOOKUP ? reason(first, flow, true) : Optional.empty())
                .or(() -> choices.unknownPayment(subtask.userId(), subtask.conversationId(), subtask.id()))
                .or(() -> sentPayment(subtask.id()) == SentPayment.CHECKING ? Optional.of(SUBMITTED_UNKNOWN) : Optional.empty());
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> deferred(Long subtaskId) {
        return actions.findPaymentRootsOfSubtask(subtaskId).stream().map(codec::open).flatMap(Optional::stream)
            .filter(flow -> flow.phase() == PaymentPhase.DEFERRED)
            .map(flow -> flow.kind() == PaymentKind.ORDER_SHEET ? SHEET_DEFERRED : SUBMITTED + PaymentFlows.AUTH_DEFERRED_NOTICE)
            .distinct().reduce((left, right) -> left + " " + right);
    }


    /** 서버가 완료를 확인한 결제의 사실이다. 누가 냈는지도 함께 적어, 결과를 전하는 비서가 비서의 결제를 하지 않은 일로 전하지 않게 한다. 확인하지 못했으면 null 이다. */
    private static String confirmedText(PaymentFlow flow) {
        String fact = switch (flow.phase()) {
            case DONE -> PaymentFlows.REPORT_DONE + " 다시 결제하거나 구매하지 않는다.";
            case PAYMENT_CONFIRMED -> PaymentFlows.PAYMENT_CONFIRMED_RESULT;
            default -> null;
        };
        if (fact == null || flow.settlement() == null) {
            return fact;
        }
        var earlier = flow.settlement().earlier();
        return fact + " " + flow.settlement().fact() + (earlier == null ? "" : " " + flow.submitCountFact() + earlier.fact());
    }


    /** 사용자가 닫은 결제의 사실이다. 이어 가는 글, 결과 글, 자동으로 다시 하지 않는 까닭이 같은 글을 쓴다. 그렇게 닫히지 않았으면 null 이다. */
    private static String endedText(PaymentFlow flow) {
        String fact = switch (flow.phase()) {
            case TODO_DONE -> TODO_DONE_ENDED;
            case TODO_CLOSED -> TODO_CLOSED_ENDED;
            case STOPPED -> STOPPED_ENDED;
            default -> null;
        };
        // 주문서 넘기기는 사람이 단추를 누른다. 나머지 종류는 비서가 제출한 뒤에만 묶음이 할 일로 내려간다
        return fact == null ? null : (flow.kind() == PaymentKind.ORDER_SHEET ? "" : flow.submitCountFact() + SUBMITTED) + fact + ENDED_RULE;
    }


    /** 결제마다의 까닭을 나중 결제부터 한 줄씩 모두 전한다. */
    private Optional<String> paymentReason(Long subtaskId, Instant since, BiFunction<ConnectorAction, PaymentFlow, Optional<Reason>> reasonOf) {
        List<Reason> reasons = new ArrayList<>();
        for (ConnectorAction first : actions.findPaymentRootsOfSubtask(subtaskId)) {
            codec.open(first).flatMap(flow -> reasonOf.apply(first, flow)).filter(reason -> since == null || !reason.at().isBefore(since))
                .ifPresent(reasons::add);
        }
        return joined(reasons);
    }


    /** @param result 결과를 전하는 글이면 참, 자동으로 다시 하지 않는 까닭이면 거짓이다. 조회 중인 마지막 선택과 결과 모름인 인증 결제는 결과 글에만 적는다 */
    private Optional<Reason> reason(ConnectorAction first, PaymentFlow flow, boolean result) {
        return switch (flow.kind()) {
            case ORDER_SHEET -> sheetReason(first, flow);
            case LAST_CHOICE -> choiceReason(flow, result);
            case AUTH -> result && flow.phase() == PaymentPhase.UNKNOWN ? Reason.of(flow.orderSince(), flow, SUBMITTED_UNKNOWN)
                : Reason.of(flow.stoppedAt(), flow, endedText(flow));
        };
    }


    private static Optional<String> joined(List<Reason> reasons) {
        boolean several = reasons.size() > 1;
        return reasons.stream().sorted(Comparator.comparing(Reason::at).reversed()).map(reason -> reason.line(several))
            .reduce((left, right) -> left + "\n" + right);
    }


    /** 그 시각 전에 확인을 마친 주문서 결제를 한 줄로 전한다. */
    Optional<String> confirmedSheets(Long subtaskId, Instant startedAt) {
        List<String> names = sheets(subtaskId).filter(flow -> confirmedBefore(flow, startedAt))
            .map(flow -> flow.productName().map(name -> "「" + name + "」")
                .orElseGet(() -> CONFIRMED_AT.format(flow.confirmedAt().atZone(serviceTime.zone())) + " 에 확인한 결제(이름은 기록에 없다. 앞 결과에서 무엇을 결제했는지 확인한다)"))
            .toList();
        return names.isEmpty() ? Optional.empty() : Optional.of(String.join(", ", names));
    }


    @Override
    @Transactional(readOnly = true)
    public boolean handedSheet(Long subtaskId) {
        return sheets(subtaskId).findAny().isPresent();
    }


    private Stream<PaymentFlow> sheets(Long subtaskId) {
        return actions.findPaymentRootsOfSubtask(subtaskId).stream().flatMap(first -> codec.open(first).stream())
            .filter(flow -> flow.kind() == PaymentKind.ORDER_SHEET);
    }


    private static boolean confirmedBefore(PaymentFlow flow, Instant startedAt) {
        return startedAt != null && flow.phase().confirmed() && flow.confirmedAt() != null && startedAt.isAfter(flow.confirmedAt());
    }


    /**
     * 이번 지시의 주문서 결제를 자동으로 다시 하지 않는 까닭이다. 다시 하면 새 주문서를 넘겨 같은 주문을 두 번 결제할 수 있다(스펙 DECISION4). 사람이 고쳐 다시 시키면 줄 선
     * 시각이 더 뒤라 걸리지 않는다.
     */
    private Optional<Reason> sheetReason(ConnectorAction first, PaymentFlow flow) {
        List<ActionHandoff> handed = handed(first);
        Instant answeredAt = PaymentFlows.answeredAt(flow, handed);
        return answeredAt != null ? Reason.of(answeredAt, flow, answeredReason(flow)) : Reason.of(unansweredAt(flow, handed), flow, unansweredReason(flow));
    }


    /**
     * 사람의 응답 없이 결제됐거나 결제됐을 수 있게 된 시각이다. 내역에 주문이 없어 주문서를 다시 여는 중에 서버가 닫은 결제는 새 주문서를 넘기기 전이라 결제되지 않았다. 이때는
     * null 이라 다시 할 수 있다.
     */
    private static Instant unansweredAt(PaymentFlow flow, List<ActionHandoff> handed) {
        if (flow.phase() == PaymentPhase.LOOKUP && flow.lookup() != null) {
            return flow.lookup().startedAt();
        }
        return PaymentFlows.neverReopened(flow, handed) ? null : lastClosedAt(handed);
    }


    private List<ActionHandoff> handed(ConnectorAction first) {
        return actions.findByPaymentRootIdOrderByIdAsc(first.id()).stream().map(ConnectorAction::handoff).filter(Objects::nonNull).toList();
    }


    private static Instant lastClosedAt(List<ActionHandoff> handed) {
        return handed.stream().map(ActionHandoff::closedAt).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
    }


    private static String answeredReason(PaymentFlow flow) {
        return switch (flow.phase()) {
            case CHECKING, WRAPPING -> "사용자가 결제를 마쳤다고 했고 결제 결과를 아직 확인하지 못했다. 다시 구매하지 않는다.";
            case LOOKUP -> "사용자가 결제 화면을 닫았고 결제 결과를 아직 확인하지 못했다. 다시 구매하지 않는다.";
            case UNKNOWN -> "사용자가 결제 화면을 닫은 뒤 결제 결과가 확인되지 않았다. 다시 결제하거나 구매하지 않는다. " + UNKNOWN_RULE;
            case DONE, PAYMENT_CONFIRMED -> confirmedText(flow);
            case TODO_DONE, TODO_CLOSED, STOPPED -> endedText(flow);
            default -> null;
        };
    }


    private static String unansweredReason(PaymentFlow flow) {
        return switch (flow.phase()) {
            case LOOKUP -> "결제 화면이 만료돼 주문 내역을 확인하는 중이고 결제 결과를 아직 모른다. 다시 구매하지 않는다.";
            case UNKNOWN -> "결제 화면이 닫힌 뒤 결제 결과가 확인되지 않았다. 다시 결제하거나 구매하지 않는다. " + UNKNOWN_RULE;
            case DONE, PAYMENT_CONFIRMED -> confirmedText(flow);
            default -> null;
        };
    }


    private static Optional<Reason> choiceReason(PaymentFlow flow, boolean includeLookup) {
        if (flow.choice() == null) {
            return Optional.empty();
        }
        Instant at = flow.stoppedAt() == null ? flow.choice().current().sentAt() : flow.stoppedAt();
        return Reason.of(at, flow, switch (flow.phase()) {
            case DONE, PAYMENT_CONFIRMED -> confirmedText(flow);
            case UNKNOWN -> flow.submitCountFact() + SUBMITTED_UNKNOWN;
            case TODO_DONE, TODO_CLOSED, STOPPED -> endedText(flow);
            case LOOKUP -> includeLookup ? flow.submitCountFact() + "결제를 제출했고 결과를 확인하지 못했다. 다시 구매하지 않는다." : null;
            default -> null;
        });
    }


    /** @param at 이번 지시의 결제인지 보고, 여럿이면 순서를 정할 시각 */
    private record Reason(Instant at, String product, Long amountKrw, String text) {

        private static Optional<Reason> of(Instant at, PaymentFlow flow, String text) {
            return at == null || text == null ? Optional.empty() : Optional.of(new Reason(at, flow.productName().orElse(null), flow.amountKrw().orElse(null), text));
        }


        private String line(boolean several) {
            // 같은 상품을 따로 산 결제도 가려 읽도록 여럿이면 금액을 함께 적는다
            String amount = several && amountKrw != null ? "(" + String.format("%,d", amountKrw) + "원)" : "";
            return (product != null ? "「" + product + "」" + amount + ": " : several ? "상품 이름을 읽지 못한 결제" + amount + ": " : "") + text;
        }
    }


    /**
     * 이번 시도의 결제 화면을 사람에게 넘긴 적이 있는가. 마지막 선택은 누른 뒤 인증이 보이지 않으면 넘기지 않고 내역을 읽는다. 그때 늦게 뜬 인증은 비서가 넘겨야 하므로 화면이
     * 끝났다고 적지 않는다. 앞선 시도의 넘기기는 세지 않는다.
     */
    private boolean handedOver(ConnectorAction first, PaymentFlow flow) {
        return flow.kind() != PaymentKind.LAST_CHOICE || flow.choice() != null
            && handed(first).stream().anyMatch(handoff -> !handoff.at().isBefore(flow.choice().current().sentAt()));
    }


    /** 사용자가 내역의 주문은 다른 주문이라고 답해, 내역을 새로 확인한 뒤 주문서를 다시 여는 중인가. */
    private static boolean reopensAfterAnswer(PaymentFlow flow) {
        return flow.kind() == PaymentKind.ORDER_SHEET && flow.phase() == PaymentPhase.REOPENING && flow.answers().lastAnswer() != null;
    }


    /** 묶음의 지금 상태로 비서가 이어 할 글이다. 할 일이 없으면 null 이다. */
    private String text(ConnectorAction first, PaymentFlow flow) {
        return reopensAfterAnswer(flow) ? reopenText(first, flow) : instruction(flow, serviceTime.zone(), handedOver(first, flow));
    }


    /**
     * 주문서를 다시 열라는 글이다. 다른 주문이라는 답을 받은 뒤면 그 답과 확인이 끝난 사실, 넘겼던 주문서의 주소를 함께 적는다. 적지 않으면 비서가 내역에 남아 있는 그 주문을 다시 보고
     * 멈춘다. 주소는 비서에게 줄 주소의 공용 규칙({@link LinkAddress})을 지난 것만 이 글에 쓰고, 지나지 못하면 주소 없이 준다.
     */
    String reopenText(ConnectorAction first, PaymentFlow flow) {
        if (!reopensAfterAnswer(flow)) {
            return instruction(flow, serviceTime.zone());
        }
        String address = actions.findByPaymentRootIdOrderByIdAsc(first.id()).stream().filter(PaymentBundleHandoffs::closedByBundle)
            .reduce((before, last) -> last).flatMap(row -> left.handedAddress(row.id())).flatMap(LinkAddress::shareable)
            .map(url -> "넘겼던 주문서의 주소는 " + url + " 이다. browser_page_open 으로 이 주소부터 열고, 만료됐다고 나오면 장바구니나 상품에서 주문서를 새로 연다. ").orElse("");
        return "[결제 다시 열기] 결제 화면이 만료됐고, 서버가 내역에서 본 주문이 이번 결제인지 묻자 사용자가 다른 주문이라고 답했다. 그 주문을 빼면 주문 내역에 이번 주문이 없다. "
            + "주문 내역 확인은 끝났으므로 내역을 더 열거나 읽지 않는다. 같은 상품과 금액의 주문이 보여도 사용자가 이번 결제가 아니라고 한 주문이다. 그 주문을 까닭으로 멈추거나 이미 결제됐다고 전하지 않는다. "
            + address + REOPEN_SHEET;
    }


    /** 넘긴 화면이 끝났다고 적을 근거가 없을 때의 이어 갈 글이다. */
    static String instruction(PaymentFlow flow, ZoneId zone) {
        return instruction(flow, zone, false);
    }


    /**
     * 묶음 상태에 맞는 이어 갈 글이다. 비서가 할 일이 없는 상태면 null 이다. 모델이 글의 시각을 사용자에게 그대로 옮길 수 있어 서비스 시간대로 적는다.
     *
     * @param handedOver 이번 시도의 결제 화면을 사람에게 넘겼고 그 차례가 끝났는가
     */
    static String instruction(PaymentFlow flow, ZoneId zone, boolean handedOver) {
        if (flow.kind() == PaymentKind.LAST_CHOICE) {
            if (flow.phase() == PaymentPhase.REOPENING) {
                // 재시도 조건과 인상 확인은 상품 카드의 재개 입력에서 읽는다.
                return null;
            }
            if (flow.phase() == PaymentPhase.REAPPROVING) {
                return "[구매 다시 선택] 두 내역에 이 주문이 없어 지금 가격과 조건을 다시 조회한다. purchase_candidates로 새 카드를 열고 사람의 선택을 기다린다. 이전 선택으로 결제하지 않는다.";
            }
        }
        return switch (flow.phase()) {
            case LOOKUP -> flow.lookup() == null ? null : lookupText(flow, zone, handedOver ? screenOver(flow.lookup().entry()) : "");
            case WRAPPING -> "[결제 정리] 사용자가 결제를 마쳤다. 넘겼던 결제 화면에 팝업이 있으면 닫기나 거절 쪽 단추로 닫고 주문 완료 화면까지 간다. "
                + "가입, 구독, 약관 동의, 금액이 늘어나는 단추는 누르지 않는다. 판단하기 어려우면 사람에게 넘긴다.";
            case REOPENING -> "[결제 다시 열기] 결제 화면이 만료됐고 주문 내역에 그 주문이 없다. " + REOPEN_SHEET;
            case REAPPROVING -> flow.reapprovalCard() ? null
                : "[결제 다시 준비] 결제 승인 시간이 지났고 주문 내역에 그 주문이 없다. 같은 상품의 지금 판매처와 가격을 다시 확인해 주문서와 승인 카드를 다시 "
                    + "준비한다. 지난 승인으로 결제하지 않는다.";
            default -> null;
        };
    }


    /** 넘긴 화면이 왜 끝났는지다. 적지 않으면 비서가 사람이 아직 화면을 쓰는 줄 알고 내역을 열지 않은 채 기다린다. 마침은 결제했다는 근거가 아니고, 대화의 "다시 찾기" 도 마침으로 들어와 누가 닫았는지는 적지 않는다. */
    private static String screenOver(PaymentEntry entry) {
        return switch (entry) {
            case OPEN -> "넘겼던 결제 화면은 만료됐고 사용자는 그 화면을 보고 있지 않다. ";
            case FINISH, SEARCH_AGAIN -> "넘겼던 결제 화면은 이미 끝났다. ";
            case RESUME -> "넘겼던 결제 화면은 닫혔고 사용자가 할 일에서 이어 가라고 했다. ";
        } + "사람을 더 기다리지 않고 지금 내역을 연다. 화면은 이미 끝나 내역을 열어도 인증이 끊기지 않는다. 결제가 됐는지는 내역으로만 정한다. ";
    }


    private static String lookupText(PaymentFlow flow, ZoneId zone, String screenOver) {
        if (flow.kind() == PaymentKind.LAST_CHOICE) {
            return "[주문 확인] " + flow.orderSince().atZone(zone).toOffsetDateTime().truncatedTo(ChronoUnit.SECONDS) + "에 보낸 결제를 결제와 주문 두 내역에서 찾는다. " + screenOver + "browser_page_open 으로 그 사이트의 두 내역을 직접 열어 읽고, 열어 보지 않은 내역을 읽지 못했다고 보고하지 않는다. 그보다 하루 앞선 줄부터 지금까지의 줄은 이번 주문이 아니라고 생각해도 빼지 않고 적는다. " + PERIOD_FIRST + "새 주문이나 결제는 하지 않는다. "
                + "payment_orders_report에 lookupId=" + flow.lookup().lookupId() + ", ordersReadable, paymentsReadable과 둘 다 읽었는지 readable을 적는다. "
                + "각 줄에 source, orderKey(주문 구별 표식), product, options(옵션이 없는 상품이면 빈 배열, 보이지 않으면 뺀다), quantity, orderedAt, status(주문 성립 또는 결제 내역의 결제완료가 확인된 줄만 CONFIRMED, 취소·대기·불확실하면 보이는 상태), "
                + "amountKrw와 amountKind(주문 합계 ORDER_TOTAL, 청구액 CHARGE)를 보이는 대로 적는다. 읽지 못한 내역은 빈 내역으로 보고하지 않는다. " + EMPTY_GROUND + "한쪽 내역의 조회가 막혀도 이미 읽은 줄을 빠뜨리지 말고 payment_orders_report를 반드시 부른다. "
                + "결제완료 내역을 확인했지만 주문 상세만 읽지 못했으면 확인한 결제 사실과 못 읽은 주문 상세를 나누어 보고한다. 결제 대신 조회를 넘기거나 구매를 다시 시도하지 않는다.";
        }
        String where = flow.kind() == PaymentKind.AUTH ? "결제 내역과 주문 내역" : "주문 내역";
        String since = flow.orderSince().atZone(zone).toOffsetDateTime().truncatedTo(ChronoUnit.SECONDS).toString();
        return "[결제 확인] " + since + (flow.kind() == PaymentKind.AUTH ? "에 보낸" : "에 넘긴") + " 결제의 결과를 확인해야 한다. " + screenOver + "browser_page_open 으로 그 사이트의 " + where + "을 읽는다. "
            + (flow.kind() == PaymentKind.ORDER_SHEET ? "내역 주소를 연 직후 읽기가 화면이 바뀌었다는 오류(page_changed)로 막히면 같은 주문 내역 주소를 한 번 다시 열어 읽는다. " : "")
            + "읽은 주문 후보를 payment_orders_report 로 lookupId=" + flow.lookup().lookupId() + " 와 함께 보고한다. 그보다 하루 앞선 줄부터 지금까지의 줄은 이번 주문이 아니라고 생각해도 빼지 않고 적는다. " + PERIOD_FIRST
            + "보이는 상품, options(옵션이 없는 상품이면 빈 배열, 보이지 않으면 뺀다), 금액, 수량, 주문 시각(시각이 보이면 orderedAt, 날짜만 보이면 orderedOn)만 적고, 읽지 못한 내역이 있으면 readable 을 false 로 둔다. " + EMPTY_GROUND + "결제 단추와 주문 단추는 누르지 않는다.";
    }
}
