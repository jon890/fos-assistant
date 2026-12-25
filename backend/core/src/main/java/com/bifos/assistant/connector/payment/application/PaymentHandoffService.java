package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.payment.application.dto.PriorPayment;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentSheet;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 넘기기 도구 둘의 구현이다(docs/features/connectors/payment-handoff/design.md 의 「비서가 부르는 도구」). 넘기기 줄은 화면 조작의 사람 몫 넘기기와 같은
 * Control Plane 줄로 만들고, 묶음 전이는 {@link PaymentFlows} 가 한다.
 */
@Service
@RequiredArgsConstructor
public class PaymentHandoffService implements PaymentHandoffs {

    static final String REOPENED_NOTE = "결제 화면이 만료돼 새로 띄웠어요";
    /** 결제 뒤 인증 넘기기의 한 줄이다. 웹이 이 글로 인증 단계 카드를 고른다(web 의 needsVerification). */
    static final String VERIFY_NOTE = "추가 인증은 직접 진행해 주세요.";
    static final String HANDED = "결제 화면을 사람에게 넘겼다. 결제 단추와 본인 확인은 사람이 한다. 사람이 마칠 때까지 그 화면을 누르지 않는다.";
    static final String NO_CONVERSATION = "대화 밖의 실행이라 결제 화면을 넘기지 못했다. 사용자에게 직접 결제해 달라고 안내한다.";
    static final String STOPPED_PURCHASE = "사용자가 결제를 그만뒀다. 같은 주문서를 다시 넘기지 말고 이 구매 일을 끝낸다.";
    /** 자리에는 닫은 결제들을 넣는다. 지금 넘기려는 것이 같은 주문인지는 비서가 보고, 다른 주문이면 밝혀 다시 넘긴다(사용자 결정 2026-12-25). */
    static final String CLOSED_PAYMENT = "이 구매 일에서 사용자가 닫은 결제가 있다: %s. 넘기려는 것이 닫은 결제와 같은 주문이면 다시 넘기지 않는다. 그 결제의 단추를 누르라고 하거나 결제했는지 묻지 않고, "
        + "결제 여부는 주문 내역에서 확인해 보라고까지만 말한다. 사용자가 함께 부탁한 다른 상품의 주문이면 order 에 화면의 상품과 금액을 적고 order.differentOrder 를 true 로 주어 다시 넘긴다.";
    /** 닫은 결제가 있는 일에서 다른 주문을 넘긴 카드의 끝 문장이다. */
    private static final String CLOSED_NOTE_END = " 같은 주문이 아닌지 확인해 주세요.";
    /** 카드의 글 칸에 이름을 적을 닫은 결제 수의 상한이다. 웹이 이 칸을 200자에서 잘라, 나머지는 건수로 적고 상품 이름도 자른다. */
    private static final int CLOSED_NOTE_LIMIT = 2;
    private static final int CLOSED_NOTE_NAME = 40;
    static final String ANSWERED_REOPENING = "주문서를 다시 여는 동안 사용자가 이 결제를 마치거나 그만뒀다. 결제가 됐을 수 있으니 주문서를 다시 넘기지 말고 이 구매를 멈춘다. 주문 내역은 확인하라는 지시가 있을 때만 읽는다.";
    static final String ALREADY_HANDED = "주문서를 이미 사람에게 넘겼다. ";
    static final String SHEET_UNSETTLED = "그 결제가 아직 정리되지 않았다. 사람의 응답과 결과 확인을 기다린다.";
    static final String SHEET_REOPENING = "넘긴 주문서가 만료되고 주문 내역에 그 주문이 없어 다시 여는 중이다. 새 후보 카드를 띄우지 않고 앞에 넘긴 것과 같은 주문으로 이어 간다. "
        + "자리가 풀렸으면 같은 회차와 같은 자리를 다시 잡아 주문서까지 가고, browser_handoff 에 type 을 payment, tab 을 current, stage 를 ORDER_SHEET 로 주어 넘긴다. "
        + "넘기면서 주문이 없어 다시 열었다는 것과 화면에서 직접 결제해 달라는 것을 사용자에게 한 문장으로 말한다. 같은 자리를 잡을 수 없으면 다른 자리로 바꾸지 않고 그 사실을 알리고 끝낸다. 결제 단추는 누르지 않는다.";
    static final String CARD_SUBMITTED = "이 구매 일에서 후보 카드로 고른 결제를 이미 보냈다. 다른 주문이라고 밝혀도 주문서를 넘기지 않는다. 맡은 지시대로 결과를 확인하거나 확인한 만큼 알린다.";
    /** 자리에는 닫은 결제들을 넣는다. 넘기기와 달리 구분하는 칸이 도구의 첫 단계에 있다. */
    private static final String CLOSED_CHOICE = "이 구매 일에서 사용자가 닫은 결제가 있다: %s. 닫은 결제와 같은 주문이면 새 후보 카드를 띄우지 않고 닫은 사실을 알리고 끝낸다. "
        + "사용자가 함께 부탁한 다른 상품이거나, 사용자가 그 결제를 그만둔 뒤 새 카드로 다시 사 달라고 분명히 말했으면 differentOrder 를 true 로 주어 다시 부른다. 카드가 닫은 결제를 사용자에게 알린다.";
    static final String SHEET_ENDED = " 주문서를 다시 넘기지 않고, 맡은 지시대로 결과를 확인하거나 확인한 만큼 알린다.";
    private static final String TOOL = ControlPlaneActions.BROWSER_PAGE_ACT;

    private final AgentExecutionRepository executions;
    private final AppUserRepository users;
    private final ConnectorActionRepository actions;
    private final ConnectorActionBodies bodies;
    private final HandoffOpenings openings;
    private final ConnectorHandoffs handoffs;
    private final PaymentFlows flows;
    private final OrderChecks checks;
    private final LastChoiceOffers offers;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    @Override
    public Opened open(Long userId, Long originExecutionId, String tab, Stage stage, Order order) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            if (users.findByIdForUpdate(userId).isEmpty()) {
                return new Opened(false, NO_CONVERSATION);
            }
            AgentExecution origin = executions.findById(originExecutionId).orElse(null);
            if (origin == null || origin.conversationId() == null || !Objects.equals(origin.userId(), userId)) {
                return new Opened(false, NO_CONVERSATION);
            }
            Optional<String> refusal = stage == Stage.ORDER_SHEET ? sheetRefusal(origin, order) : Optional.empty();
            if (refusal.isPresent()) {
                return new Opened(false, refusal.get());
            }
            if (stage == Stage.ORDER_SHEET) {
                withdrawApproval(origin);
            }
            Instant now = clock.instant();
            var decision = new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.NONE);
            String dedupeKey = Sha256.hex("fos-payment-handoff:" + userId + ":" + originExecutionId + ":" + tab + ":" + UUID.randomUUID());
            ConnectorAction row = ConnectorAction.decided(userId, ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin,
                ControlPlaneActions.hermesTool(TOOL), TOOL, decision, true, dedupeKey, Sha256.hex(tab), now);
            openings.open(row, ActionHandoff.open(HandoffNeed.PAYMENT, tab, now), HandoffNotice.of(ControlPlaneActions.TITLE));
            if (stage == Stage.VERIFY) {
                bodies.noteHandoff(row, VERIFY_NOTE);
                flows.verifyHanded(row, now);
                return new Opened(true, HANDED);
            }
            Optional<String> differences = flows.orderSheetHanded(row, sheetOf(order), now);
            // 앞 카드를 닫는 갱신이 영속성 컨텍스트를 비우므로, 글을 적을 줄을 다시 읽는다. 앞의 줄에 적으면 저장되지 않는다
            ConnectorAction handed = actions.findById(row.id()).orElseThrow();
            if (!Objects.equals(handed.paymentRootId(), handed.id())) {
                // 다시 연 주문서다. 넘겨받은 화면이 새로 띄운 까닭을 보이게 한다
                bodies.noteHandoff(handed, REOPENED_NOTE);
            }
            // 새로 띄운 까닭은 넘기기 응답의 reopened 로도 알리므로, 두 번 결제를 막는 이 글이 칸을 쓴다(PaymentFlows.reopenedPayments)
            noteClosed(handed, origin);
            return new Opened(true, differences.map(text -> HANDED + " " + text).orElse(HANDED));
        });
    }


    @Override
    public HumanStep humanStep(Long userId, Long originExecutionId, String tab, Order order) {
        // 화면 조작의 사람 몫 넘기기가 만든 줄이다. 같은 실행과 탭의 넘기기는 하나라 그 키로 찾는다
        String dedupeKey = Sha256.hex("fos-browser-handoff:" + userId + ":" + originExecutionId + ":" + tab);
        return new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            ConnectorAction row = actions.findByDedupeKey(dedupeKey).filter(found -> found.handoff() != null && found.handoff().closedAt() == null).orElse(null);
            if (row != null && (row.handoff().need() != HandoffNeed.HUMAN_STEP || row.paymentRootId() != null)) {
                return HumanStep.HANDED;
            }
            AgentExecution origin = executions.findById(originExecutionId)
                .filter(found -> found.conversationId() != null && Objects.equals(found.userId(), userId)).orElse(null);
            Optional<String> refusal = origin == null ? Optional.empty() : sheetRefusal(origin, order);
            if (row == null) {
                // 앞서 거절해 닫은 카드는 다시 열지 않는다. 같은 탭에서 또 멈춰도 까닭을 준다
                return new HumanStep(refusal.orElse(null), null);
            }
            if (refusal.isPresent()) {
                handoffs.close(row, true, refusal.get().equals(STOPPED_PURCHASE) ? HandoffOutcome.STOPPED : HandoffOutcome.MOVED_ON);
                return new HumanStep(refusal.orElse(null), null);
            }
            if (origin != null) {
                withdrawApproval(origin);
            }
            Optional<String> differences = flows.orderSheetHanded(row, sheetOf(order), clock.instant());
            if (origin != null) {
                noteClosed(actions.findById(row.id()).orElseThrow(), origin);
            }
            return new HumanStep(null, differences.orElse(null));
        });
    }


    @Override
    public Optional<String> refusal(Long userId, Long originExecutionId, Order order) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            return executions.findById(originExecutionId).filter(found -> found.conversationId() != null && Objects.equals(found.userId(), userId))
                .flatMap(origin -> sheetRefusal(origin, order));
        });
    }


    /** 다시 여는 주문서는 사용자가 직접 결제한다. 남은 승인으로 비서가 나중에 또 결제하지 못하게 넘기는 잠금 안에서 거둔다. */
    private void withdrawApproval(AgentExecution origin) {
        if (flows.reopeningSheet(origin)) {
            offers.approved(origin).ifPresent(offers::withdraw);
        }
    }


    private static PaymentSheet sheetOf(Order order) {
        return order == null ? null : new PaymentSheet(order.siteName(), order.product(), order.options(), order.quantity(), order.amountKrw());
    }


    /** 사람이 이미 그만뒀거나 마친 구매면 주문서를 넘기지 않는 까닭이다. 사용자 줄을 잠근 트랜잭션 안에서 부른다. */
    private Optional<String> sheetRefusal(AgentExecution origin, Order order) {
        boolean differentOrder = order != null && order.differentOrder();
        if (flows.stoppedPurchase(origin)) {
            return Optional.of(STOPPED_PURCHASE);
        }
        if (flows.submittedCard(origin)) {
            return Optional.of(CARD_SUBMITTED);
        }
        // 확인했거나 결과를 모르는 결제가 있으면 다른 주문이라고 밝혀도 넘기지 못하므로, 밝히라고 안내하지 않는다
        Optional<String> ended = flows.handedSheetEnded(origin).map(reason -> reason + SHEET_ENDED);
        List<PaymentFlow> closed = differentOrder ? List.of() : flows.closedPayments(origin);
        if (!closed.isEmpty() && ended.isEmpty()) {
            return closedNotice(closed);
        }
        return flows.answeredReopening(origin, differentOrder) ? Optional.of(ANSWERED_REOPENING) : ended;
    }


    /** 화면을 읽을 때의 안내와 넘기기 거절이 같은 글을 쓴다. 닫은 결제가 없으면 비어 있다. */
    static Optional<String> closedNotice(List<PaymentFlow> closed) {
        return closedNotice(CLOSED_PAYMENT, closed);
    }


    /** 새 후보 카드를 받지 않을 까닭이다. 닫은 결제가 없으면 비어 있다. */
    static Optional<String> closedChoice(List<PaymentFlow> closed) {
        return closedNotice(CLOSED_CHOICE, closed);
    }


    private static Optional<String> closedNotice(String format, List<PaymentFlow> closed) {
        return closed.isEmpty() ? Optional.empty()
            : Optional.of(format.formatted(closed.stream().map(PaymentHandoffService::closedText).collect(Collectors.joining(", "))));
    }


    private static String closedText(PaymentFlow flow) {
        String facts = Stream.of(flow.siteName(), flow.amountKrw().map(amount -> amount + "원"), Optional.of(done(flow) ? "사용자가 마쳤다고 함" : "사용자가 그만둠"))
            .flatMap(Optional::stream).collect(Collectors.joining(", "));
        return flow.productName().map(name -> "「" + name + "」").orElse("상품 이름을 읽지 못한 결제") + "(" + facts + ")";
    }


    /** 같은 일에서 사용자가 닫은 결제를 새 카드에 함께 보인다. 비서가 다른 주문이라고 잘못 밝혀도 사용자가 두 번 결제하는 것을 알아챌 수 있다. */
    private void noteClosed(ConnectorAction row, AgentExecution origin) {
        closedNote(flows.closedPayments(origin).stream().map(PriorPayment::closed).toList()).ifPresent(note -> bodies.noteHandoff(row, note));
    }


    /** 닫은 결제를 카드에 적을 글이다. 넘기기 카드와 후보 카드가 함께 쓴다. */
    static Optional<String> closedNote(List<PriorPayment> closed) {
        if (closed.isEmpty()) {
            return Optional.empty();
        }
        String others = closed.size() > CLOSED_NOTE_LIMIT ? " 외 " + (closed.size() - CLOSED_NOTE_LIMIT) + "건도 닫으셨어요." : "";
        return Optional.of(closed.stream().limit(CLOSED_NOTE_LIMIT)
            .map(payment -> "앞서 " + payment.flow().productName().map(name -> "「" + shortened(name) + "」 결제").orElse("다른 결제") + "를 " + payment.told())
            .collect(Collectors.joining(" ")) + others + CLOSED_NOTE_END);
    }


    private static String shortened(String name) {
        return name.codePointCount(0, name.length()) > CLOSED_NOTE_NAME ? name.substring(0, name.offsetByCodePoints(0, CLOSED_NOTE_NAME)).strip() + "…" : name;
    }


    private static boolean done(PaymentFlow flow) {
        return flow.phase() == PaymentPhase.TODO_DONE;
    }


    @Override
    public String report(Long userId, Long originExecutionId, UUID lookupId, boolean readable, List<Line> orders) {
        return report(userId, originExecutionId, lookupId, readable, orders, null, null);
    }


    @Override
    public String report(Long userId, Long originExecutionId, UUID lookupId, boolean readable, List<Line> orders, Boolean ordersReadable, Boolean paymentsReadable) {
        AgentExecution origin = executions.findById(originExecutionId).orElse(null);
        if (origin == null || !Objects.equals(origin.userId(), userId)) {
            return PaymentFlows.REPORT_IGNORED;
        }
        List<PaymentOrderReport.Line> lines = orders.stream()
            .map(line -> new PaymentOrderReport.Line(line.product(), line.amountKrw(), line.quantity(), line.orderedAt(), line.orderedOn(),
                PaymentOrderReport.Source.valueOf(line.source()), line.status(), line.orderKey(), line.options(), line.amountKind()))
            .toList();
        var report = new PaymentOrderReport(readable, lines, ordersReadable, paymentsReadable);
        return Optional.ofNullable(lookupId).flatMap(id -> checks.report(origin, id, report))
            .orElseGet(() -> flows.report(userId, origin.conversationId(), originExecutionId, lookupId, report));
    }
}
