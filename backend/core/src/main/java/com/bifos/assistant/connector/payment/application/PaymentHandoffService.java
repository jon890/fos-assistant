package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.action.application.BrowserHandoffCards;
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
import com.bifos.assistant.connector.payment.application.dto.PriorPayment;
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
    static final String CLOSED_PURCHASE = "사용자가 이 결제의 할 일을 닫았고 결제했는지는 모른다. 같은 주문서를 다시 넘기지 말고 이 구매 일을 끝낸다. 결제했는지 묻지 않고 주문 내역에서 확인해 보라고까지만 말한다.";
    /** 자리에는 닫은 결제들과, 함께 있으면 내역에서 확인한 결제들을 넣는다. 지금 넘기려는 것이 같은 주문인지는 비서가 보고, 다른 주문이면 밝혀 다시 넘긴다(사용자 결정 2026-12-25). */
    static final String CLOSED_PAYMENT = "이 구매 일에서 사용자가 닫았거나 내역에서 확인된 결제가 있다: %s. 넘기려는 것이 이 가운데 하나와 같은 주문이면 다시 넘기지 않는다. 사용자가 닫은 결제는 그 단추를 누르라고 하거나 결제했는지 묻지 않고, "
        + "결제 여부는 주문 내역에서 확인해 보라고까지만 말한다. 내역에서 결제를 확인한 주문은 결제가 끝났다고 말한다. 사용자가 함께 부탁한 다른 상품의 주문이면 order 에 화면의 상품과 금액을 적고 order.differentOrder 를 true 로 주어 다시 넘긴다.";
    /** 자리에는 내역에서 확인한 결제들을 넣는다. 그 전부터 돌던 일이 같은 주문서를 다시 넘기는 것을 막고, 다른 상품이면 밝혀 넘기게 한다. */
    static final String CONFIRMED_PAYMENT = "이 구매 일에서 이미 결제가 확인된 주문이 있다: %s. 넘기려는 것이 같은 주문이면 다시 넘기지 말고 끝낸다. "
        + "사용자가 함께 부탁한 다른 상품의 주문이면 order 에 화면의 상품과 금액을 적고 order.differentOrder 를 true 로 주어 다시 넘긴다.";
    /** 자리에는 이 실행이 같은 탭에서 앞서 넘긴 결제들을 넣는다. 결과를 기다리는 중이라 같은 주문서를 또 넘기면 두 번 결제할 수 있다. */
    static final String EARLIER_PAYMENT = "이 화면에서 앞서 넘긴 결제가 있다: %s. 넘기려는 것이 같은 주문이면 다시 넘기지 말고 그 결제의 결과를 기다리거나 주문 내역에서 확인한다. "
        + "사용자가 함께 부탁한 다른 상품의 주문이면 order 에 화면의 상품과 금액을 적고 order.differentOrder 를 true 로 주어 다시 넘긴다.";
    /** 자리에는 같은 부탁을 받은 다른 일(답이나 하위 작업)이 앞서 넘긴 결제들을 넣는다. 카드가 둘 떠 두 번 결제하는 것을 막는다. */
    static final String RELATED_PAYMENT = "같은 부탁으로 앞서 넘긴 결제가 있다: %s. 넘기려는 것이 이 가운데 하나와 같은 주문이면 두 번 결제될 수 있으니 카드를 또 띄우지 말고 이 구매를 끝낸다. "
        + "카드가 열려 있는 결제는 그 카드에서 하면 된다고 말한다. 사용자가 닫은 결제는 그 단추를 누르라고 하거나 결제했는지 묻지 않는다. 내역에서 결제를 확인한 주문은 결제가 끝났다고 말한다. "
        + "결과를 모르거나 확인하는 중이거나 나중에 하기로 한 결제는 됐다거나 안 됐다고 단정하지 말고, 주문 내역을 확인해 보고 결제가 안 됐으면 다시 말해 달라고 안내한다. "
        + "사용자가 함께 부탁한 다른 상품의 주문이거나, 사용자가 앞 결제 뒤에 새 메시지로 한 번 더 사 달라고 분명히 부탁한 주문이면 order 에 화면의 상품과 금액을 적고 order.differentOrder 를 true 로 주어 다시 넘긴다.";
    /** 자리에는 결제했는지 아직 모르는 결제들을 넣는다. */
    private static final String UNKNOWN_FACT = "앞서 넘긴 주문서가 결제됐는지 아직 확인하지 못했다: %s. ";
    /** 다른 주문이라고 밝힌 카드를 띄운 답에 붙인다. 이 사실이 없으면 비서가 앞 결제를 결제 전이라고 짐작해 말한다. */
    private static final String UNSETTLED_PAYMENT = UNKNOWN_FACT + "그 결제가 됐다거나 안 됐다고 단정하지 않는다.";
    /** 자리에는 결제했는지 아직 모르는 결제들을 넣는다. 같은 주문이면 넘기지 않게 한다. */
    static final String UNKNOWN_PAYMENT = UNKNOWN_FACT + "같은 주문이면 주문서를 다시 넘기지 않는다. 내역을 확인하라는 지시를 받았으면 내역부터 읽어 보고하고, 받지 않았으면 "
        + "됐다거나 안 됐다고 단정하지 말고 여기서 끝낸다. 사용자가 함께 부탁한 다른 상품의 주문이면 order 에 화면의 상품과 금액을 적고 order.differentOrder 를 true 로 주어 다시 넘긴다.";
    static final String UNDECLARED_AFTER_PAYMENT = "이 화면에서 앞서 넘긴 결제가 있어 카드를 띄우지 않았다: %s. 다른 상품의 결제 단추면 handoff_reason 을 payment 로 하고 order 에 화면의 상품과 금액, "
        + "order.differentOrder 는 true 를 주어 다시 넘긴다. 결제 단추가 없는 화면이면 browser_handoff 로 넘긴다.";
    /** 카드 한 줄에 적는 지금 구매의 사실이다. 화면의 금액이 사람이 승인한 금액과 다르다. */
    static final String AMOUNT_NOTE = "화면에서 읽은 금액 %,d원이 승인하신 %,d원과 달라요.";
    /** 카드 한 줄에 적는 지금 구매의 사실이다. 그만두기와 다시 하기도 카드를 취소로 끝내므로 누가 취소했는지는 적지 않는다. */
    static final String CANCELLED_NOTE = "이 구매의 후보 카드는 취소됐어요. 그래도 사시려는 주문인지 확인해 주세요.";
    /** 닫은 결제가 있는 일에서 다른 주문을 넘긴 카드의 끝 문장이다. */
    private static final String CLOSED_NOTE_END = " 같은 주문이 아닌지 확인해 주세요.";
    /** 카드의 글 칸에 이름을 적을 닫은 결제 수의 상한이다. 웹이 이 칸을 200자에서 잘라, 나머지는 건수로 적고 상품 이름도 자른다. */
    private static final int CLOSED_NOTE_LIMIT = 2;
    private static final int CLOSED_NOTE_NAME = 40;
    static final String ANSWERED_REOPENING = "주문서를 다시 여는 동안 사용자가 이 결제를 마치거나 그만뒀다. 결제가 됐을 수 있으니 주문서를 다시 넘기지 말고 이 구매를 멈춘다. 주문 내역은 확인하라는 지시가 있을 때만 읽는다.";
    static final String ALREADY_HANDED = "주문서를 이미 사람에게 넘겼다. ";
    static final String SHEET_UNSETTLED = "그 결제가 아직 정리되지 않았다. 사람의 응답과 결과 확인을 기다린다.";
    static final String SHEET_REOPENING = "넘긴 주문서가 만료되고 주문 내역에 그 주문이 없어 다시 여는 중이다. 새 후보 카드를 띄우지 않고 앞에 넘긴 것과 같은 주문으로 이어 간다. "
        + "자리가 풀렸으면 같은 회차와 같은 자리를 다시 잡아 주문서까지 가고, browser_page_act 에 purchase 없이 결제 단추 하나만 마지막 click 단계로 두고 "
        + "handoff_required 를 true, handoff_reason 을 payment, order 에 화면의 주문 요약을 넣어 보내, 누르지 않고 넘긴다. "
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
    private final BrowserHandoffCards cards;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    @Override
    public Opened open(Long userId, Long originExecutionId, String tab, Stage stage, Order order) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            if (users.findByIdForUpdate(userId).isEmpty()) {
                return Opened.refused(Refusal.of(NO_CONVERSATION));
            }
            AgentExecution origin = executions.findById(originExecutionId).orElse(null);
            if (origin == null || origin.conversationId() == null || !Objects.equals(origin.userId(), userId)) {
                return Opened.refused(Refusal.of(NO_CONVERSATION));
            }
            Optional<Refusal> refusal = stage == Stage.ORDER_SHEET ? sheetRefusal(origin, order, List.of()) : Optional.empty();
            if (refusal.isPresent()) {
                return Opened.refused(refusal.get());
            }
            boolean besidesReopening = stage == Stage.ORDER_SHEET && besidesReopening(origin, order, List.of());
            Optional<String> fact = stage == Stage.ORDER_SHEET ? purchaseFact(origin, order) : Optional.empty();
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
                return Opened.handed(HANDED);
            }
            Optional<String> unsettled = unsettledNotice(origin, List.of());
            Optional<String> differences = flows.orderSheetHanded(row, sheetOf(order), besidesReopening, now);
            // 앞 카드를 닫는 갱신이 영속성 컨텍스트를 비우므로, 글을 적을 줄을 다시 읽는다. 앞의 줄에 적으면 저장되지 않는다
            ConnectorAction handed = actions.findById(row.id()).orElseThrow();
            if (!Objects.equals(handed.paymentRootId(), handed.id())) {
                // 다시 연 주문서다. 넘겨받은 화면이 새로 띄운 까닭을 보이게 한다
                bodies.noteHandoff(handed, REOPENED_NOTE);
            }
            // 새로 띄운 까닭은 넘기기 응답의 reopened 로도 알리므로, 두 번 결제를 막는 이 글이 칸을 쓴다(PaymentFlows.reopenedPayments)
            note(handed, origin, List.of(), fact);
            return Opened.handed(Stream.of(Optional.of(HANDED), differences, unsettled).flatMap(Optional::stream).collect(Collectors.joining(" ")));
        });
    }


    @Override
    public HumanStep humanStep(Long userId, Long originExecutionId, String tab, Order order) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            // 화면 조작의 사람 몫 넘기기가 만든 줄이다. 같은 실행과 탭의 열린 넘기기는 하나다
            List<ConnectorAction> handedOnTab = cards.all(userId, originExecutionId, tab);
            ConnectorAction row = BrowserHandoffCards.open(handedOnTab).orElse(null);
            if (row != null && (row.handoff().need() != HandoffNeed.HUMAN_STEP || row.paymentRootId() != null)) {
                return HumanStep.HANDED;
            }
            AgentExecution origin = executions.findById(originExecutionId)
                .filter(found -> found.conversationId() != null && Objects.equals(found.userId(), userId)).orElse(null);
            List<PaymentFlow> earlier = flows.earlierPayments(handedOnTab);
            Optional<Refusal> refusal = origin == null ? Optional.empty() : sheetRefusal(origin, order, earlier);
            if (row == null) {
                return new HumanStep(refusal.orElse(null), null);
            }
            if (refusal.isPresent()) {
                handoffs.close(row, true, refusal.get().stopped() ? HandoffOutcome.STOPPED : HandoffOutcome.MOVED_ON);
                return new HumanStep(refusal.orElse(null), null);
            }
            Optional<String> fact = origin == null ? Optional.empty() : purchaseFact(origin, order);
            if (origin != null) {
                withdrawApproval(origin);
            }
            Optional<String> unsettled = origin == null ? Optional.empty() : unsettledNotice(origin, earlier);
            boolean besidesReopening = origin != null && besidesReopening(origin, order, earlier);
            Optional<String> differences = flows.orderSheetHanded(row, sheetOf(order), besidesReopening, clock.instant());
            if (origin != null) {
                note(actions.findById(row.id()).orElseThrow(), origin, earlier, fact);
            }
            String told = Stream.of(differences, unsettled).flatMap(Optional::stream).collect(Collectors.joining(" "));
            return new HumanStep(null, told.isEmpty() ? null : told);
        });
    }


    @Override
    public Optional<Refusal> refusal(Long userId, Long originExecutionId, String tab, Order order) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            return executions.findById(originExecutionId).filter(found -> found.conversationId() != null && Objects.equals(found.userId(), userId))
                .flatMap(origin -> sheetRefusal(origin, order, flows.earlierPayments(cards.all(userId, originExecutionId, tab))));
        });
    }


    @Override
    public Optional<Refusal> undeclaredRefusal(Long userId, Long originExecutionId, String tab) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            List<PaymentFlow> earlier = flows.earlierPayments(cards.all(userId, originExecutionId, tab));
            return earlier.isEmpty() ? Optional.empty() : Optional.of(Refusal.of(UNDECLARED_AFTER_PAYMENT.formatted(closedTexts(earlier.stream()))));
        });
    }


    /** 넘긴 주문서는 사용자가 직접 결제한다. 남은 승인으로 비서가 나중에 또 결제하지 못하게 넘기는 잠금 안에서 거둔다. 더 사려면 새 카드로 승인받는다. */
    private void withdrawApproval(AgentExecution origin) {
        offers.approved(origin).ifPresent(offers::withdraw);
    }


    /**
     * 사람이 결제하기 전에 알아야 할 지금 구매의 사실이다. 승인을 거두면 승인한 금액을 알 수 없어 거두기 전에 부른다. 화면의 금액이 포인트를 쓰기 전 주문 합계일 수 있으므로 승인한
     * 합계와 청구액 어느 쪽과도 다를 때만 다르다고 한다.
     */
    private Optional<String> purchaseFact(AgentExecution origin, Order order) {
        if (offers.cancelled(origin.subtaskId())) {
            return Optional.of(CANCELLED_NOTE);
        }
        Long seen = order == null ? null : order.amountKrw();
        return seen == null ? Optional.empty() : offers.approved(origin).map(approved -> approved.choice().price())
            .filter(price -> seen != price.orderTotalKrw() && seen != price.chargeKrw())
            .map(price -> AMOUNT_NOTE.formatted(seen, price.chargeKrw()));
    }


    private static PaymentSheet sheetOf(Order order) {
        return order == null ? null : new PaymentSheet(order.siteName(), order.product(), order.options(), order.quantity(), order.amountKrw());
    }


    /**
     * 사람이 이미 그만뒀거나 마친 구매면 주문서를 넘기지 않는 까닭이다. 사용자 줄을 잠근 트랜잭션 안에서 부른다.
     *
     * @param earlier 같은 실행이 같은 탭에서 앞서 넘긴 결제
     */
    private Optional<Refusal> sheetRefusal(AgentExecution origin, Order order, List<PaymentFlow> earlier) {
        boolean differentOrder = order != null && order.differentOrder();
        if (flows.stoppedPurchase(origin)) {
            return Optional.of(new Refusal(true, STOPPED_PURCHASE));
        }
        if (flows.todoClosedPurchase(origin)) {
            return Optional.of(new Refusal(true, CLOSED_PURCHASE));
        }
        if (flows.submittedCard(origin)) {
            return Optional.of(Refusal.of(CARD_SUBMITTED));
        }
        // 다른 주문이라고 밝혀도 받지 않는 구매면, 밝히라고 안내하지 않는다
        if (flows.answeredReopening(origin, true)) {
            return Optional.of(Refusal.of(ANSWERED_REOPENING));
        }
        // 확인했거나 결과를 모르는 결제가 있으면 다른 주문이라고 밝혀도 넘기지 못하므로, 밝히라고 안내하지 않는다
        Optional<String> ended = flows.handedSheetEnded(origin).map(reason -> reason + SHEET_ENDED);
        if (!differentOrder && ended.isEmpty()) {
            // 밝히면 모두 건너뛰므로, 비서가 모두와 비교하게 아직 모르는 결제, 닫은 결제, 확인된 결제, 같은 부탁의 다른 일이 넘긴 결제를 한 번에 적는다
            List<PaymentFlow> unknown = flows.unknownPayments(origin);
            List<PaymentFlow> closed = flows.closedPayments(origin);
            List<PaymentFlow> confirmed = flows.confirmedPayments(origin);
            List<PaymentFlow> related = flows.relatedPayments(origin).stream().filter(flow -> !closed.contains(flow) && !confirmed.contains(flow)).toList();
            if (!unknown.isEmpty() || !closed.isEmpty() || !confirmed.isEmpty() || !related.isEmpty()) {
                String text = !related.isEmpty() ? RELATED_PAYMENT : !unknown.isEmpty() ? UNKNOWN_PAYMENT : closed.isEmpty() ? CONFIRMED_PAYMENT : CLOSED_PAYMENT;
                return Optional.of(Refusal.of(text.formatted(closedTexts(Stream.of(related, unknown, closed, confirmed, earlier).flatMap(List::stream).distinct()))));
            }
        }
        if (flows.answeredReopening(origin, differentOrder)) {
            return Optional.of(Refusal.of(ANSWERED_REOPENING));
        }
        return ended.or(() -> differentOrder || earlier.isEmpty() ? Optional.empty() : Optional.of(EARLIER_PAYMENT.formatted(closedTexts(earlier.stream())))).map(Refusal::of);
    }


    /**
     * 비서가 다시 여는 결제와 다른 주문이라고 밝혔는가. 밝히지 않으면 거절할 다른 결제가 있고 거절 글에 다시 여는 결제가 없으면, 그 결제들과 다르다는 말이라 다시 여는 주문서일 수 있다.
     * 그때는 카드를 둘 띄우지 않게 거짓으로 본다. 넘기기를 거절하지 않은 뒤에 부른다.
     *
     * @param earlier 같은 실행이 같은 탭에서 앞서 넘긴 결제
     */
    private boolean besidesReopening(AgentExecution origin, Order order, List<PaymentFlow> earlier) {
        if (order == null || !order.differentOrder()) {
            return false;
        }
        List<PaymentFlow> told = Stream.of(flows.relatedPayments(origin), flows.unknownPayments(origin), flows.closedPayments(origin), flows.confirmedPayments(origin), earlier)
            .flatMap(List::stream).toList();
        return told.isEmpty() || told.stream().anyMatch(flow -> flow.phase() == PaymentPhase.REOPENING);
    }


    /**
     * 카드를 띄운 비서에게 알릴, 결과를 아직 모르는 앞 결제다. 확인하는 중이거나 확인하지 못했다. 새 카드를 묶음으로 만들기 전에 부른다. 그런 결제가 없으면 비어 있다.
     *
     * <p>새 카드에 적는 {@link #note} 와 다음이 다르다. 내역에 없는 것을 확인한 결제는 결과를 알므로 뺀다. 자기 주문서를 다시 여는 때에는 다른 일의 결제를 넣지 않는다.
     */
    private Optional<String> unsettledNotice(AgentExecution origin, List<PaymentFlow> earlier) {
        List<PaymentFlow> absent = flows.absentPayments(origin);
        List<PaymentFlow> unsettled = Stream.of(flows.checkingPayments(origin), flows.unknownPayments(origin), flows.unansweredPayments(origin),
            Stream.concat(earlier.stream(), flows.relatedPayments(origin).stream()).filter(flow -> ChoiceSubmissions.AFTER_SENT.contains(flow.phase()) || flow.phase() == PaymentPhase.UNKNOWN).toList())
            .flatMap(List::stream).distinct().filter(flow -> !absent.contains(flow)).toList();
        return unsettled.isEmpty() ? Optional.empty() : Optional.of(UNSETTLED_PAYMENT.formatted(closedTexts(unsettled.stream())));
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
            : Optional.of(format.formatted(closedTexts(closed.stream())));
    }


    /** 이미 산 상품의 이름과 사이트, 금액이다. 없으면 비어 있다. */
    static Optional<String> boughtNames(List<PaymentFlow> bought) {
        return bought.isEmpty() ? Optional.empty() : Optional.of(closedTexts(bought.stream()));
    }


    private static String closedTexts(Stream<PaymentFlow> payments) {
        return payments.map(PaymentHandoffService::closedText).collect(Collectors.joining(", "));
    }


    private static String closedText(PaymentFlow flow) {
        String facts = Stream.of(flow.siteName(), flow.amountKrw().map(amount -> amount + "원"), Optional.of(switch (flow.phase()) {
            case TODO_DONE -> "사용자가 마쳤다고 함";
            case TODO_CLOSED -> "사용자가 할 일을 닫았고 결제했는지는 모름";
            case STOPPED -> "사용자가 그만둠";
            case DONE, PAYMENT_CONFIRMED -> "내역에서 결제를 확인함";
            case DEFERRED -> "사용자가 나중에 하기로 함";
            case UNKNOWN -> "결제 결과를 확인하지 못함";
            case HANDED -> "사용자에게 넘긴 카드가 열려 있음";
            default -> "결제 결과를 확인하는 중";
        }))
            .flatMap(Optional::stream).collect(Collectors.joining(", "));
        return flow.productName().map(name -> "「" + name + "」").orElse("상품 이름을 읽지 못한 결제") + "(" + facts + ")";
    }


    /**
     * 같은 일에서 사용자가 닫았거나 내역에서 확인한 결제, 같은 화면에서 앞서 넘긴 결제, 같은 부탁의 다른 일이 넘긴 결제를 새 카드에 함께 보인다. 비서가 다른 주문이라고 잘못 밝혀도 사용자가 두 번 결제하는 것을 알아챌 수 있다. 이름은 몇 건만 적으므로 화면에 남아 있기 쉬운 방금 넘긴 결제와 결과를 모르는 결제를 앞에 둔다.
     * 내역에 주문이 없는 것을 확인한 뒤 새 주문서 없이 닫힌 결제는 비서에게 주는 안내와 같은 기준으로 뺀다.
     *
     * @param fact 지금 구매의 사실. 있으면 한 줄의 맨 앞에 둔다. 카드의 글은 200자에서 잘리므로 앞 결제의 이름은 하나만 잇는다
     */
    private void note(ConnectorAction row, AgentExecution origin, List<PaymentFlow> earlier, Optional<String> fact) {
        List<PaymentFlow> latest = earlier.reversed();
        List<PaymentFlow> related = flows.relatedPayments(origin);
        List<PaymentFlow> absent = flows.absentPayments(origin);
        List<PaymentFlow> closed = Stream.of(latest.stream().limit(1), latest.stream().filter(flow -> unsettled(flow.phase())),
            flows.unknownPayments(origin).stream(), flows.unansweredPayments(origin).stream(),
            related.stream().filter(flow -> unsettled(flow.phase())), flows.handedAfter(row.paymentRootId()).stream(), flows.closedPayments(origin).stream(), flows.confirmedPayments(origin).stream(),
            related.stream(), latest.stream()).flatMap(found -> found).distinct().filter(flow -> !absent.contains(flow)).toList();
        // 이 구매의 주문서를 그만뒀다는 글이 있으면 그때 함께 취소된 카드를 또 말하지 않는다
        boolean stopTold = closed.stream().anyMatch(flow -> flow.phase() == PaymentPhase.STOPPED && Objects.equals(flow.scope().subtaskId(), origin.subtaskId()));
        Optional<String> told = fact.filter(found -> !stopTold || !found.equals(CANCELLED_NOTE));
        Optional<String> prior = closedNote(closed.stream().map(PriorPayment::of).toList(), told.isPresent() ? 1 : CLOSED_NOTE_LIMIT);
        String text = Stream.of(told, prior).flatMap(Optional::stream).collect(Collectors.joining(" "));
        if (!text.isEmpty()) {
            bodies.noteHandoff(row, text);
        }
    }


    /** 앞선 결제를 카드에 적을 글이다. 넘기기 카드와 후보 카드가 함께 쓴다. */
    static Optional<String> closedNote(List<PriorPayment> closed) {
        return closedNote(closed, CLOSED_NOTE_LIMIT);
    }


    private static Optional<String> closedNote(List<PriorPayment> closed, int limit) {
        if (closed.isEmpty()) {
            return Optional.empty();
        }
        String others = closed.size() > limit ? " 외 " + (closed.size() - limit) + "건이 더 있어요." : "";
        return Optional.of(closed.stream().limit(limit)
            .map(payment -> "앞서 " + payment.flow().productName().map(name -> "「" + shortened(name) + "」 결제").orElse("다른 결제") + payment.told())
            .collect(Collectors.joining(" ")) + others + CLOSED_NOTE_END);
    }


    /** 결제 결과를 아직 모르는가. */
    private static boolean unsettled(PaymentPhase phase) {
        return switch (phase) {
            case DONE, PAYMENT_CONFIRMED, TODO_DONE, TODO_CLOSED, STOPPED, DEFERRED -> false;
            default -> true;
        };
    }


    private static String shortened(String name) {
        return name.codePointCount(0, name.length()) > CLOSED_NOTE_NAME ? name.substring(0, name.offsetByCodePoints(0, CLOSED_NOTE_NAME)).strip() + "…" : name;
    }


    @Override
    public String report(Long userId, Long originExecutionId, UUID lookupId, Report read) {
        AgentExecution origin = executions.findById(originExecutionId).orElse(null);
        if (origin == null || !Objects.equals(origin.userId(), userId)) {
            return PaymentFlows.REPORT_IGNORED;
        }
        List<PaymentOrderReport.Line> lines = read.orders().stream()
            .map(line -> new PaymentOrderReport.Line(line.product(), line.amountKrw(), line.quantity(), line.orderedAt(), line.orderedOn(),
                PaymentOrderReport.Source.valueOf(line.source()), line.status(), line.orderKey(), line.options(), line.amountKind(), line.timeZoneShown(), site(line.site())))
            .toList();
        var empties = read.emptyHistories().stream()
            .map(empty -> new PaymentOrderReport.EmptyHistory(PaymentOrderReport.Source.valueOf(empty.source()), empty.seenText(), empty.viewedRange(), site(empty.site()))).toList();
        var report = new PaymentOrderReport(read.readable(), lines, read.ordersReadable(), read.paymentsReadable(), empties);
        return Optional.ofNullable(lookupId).flatMap(id -> checks.report(origin, id, report))
            .orElseGet(() -> flows.report(userId, origin.conversationId(), originExecutionId, lookupId, report));
    }


    @Override
    public String answered(Long userId, Long originExecutionId, boolean samePayment) {
        return executions.findById(originExecutionId).filter(origin -> Objects.equals(origin.userId(), userId) && origin.conversationId() != null)
            .map(origin -> flows.answered(userId, origin.conversationId(), originExecutionId, samePayment)).orElse(PaymentFlows.ANSWER_IGNORED);
    }


    /** 비서가 적은 주소나 호스트의 등록 도메인이다. 시도의 사이트와 같은 꼴로 맞춘다. 가게 이름처럼 주소가 아니면 모르는 것으로 둔다. */
    private static String site(String written) {
        return written == null ? null : LoginSites.urlSite(written.contains("://") ? written.strip() : "https://" + written.strip()).orElse(null);
    }
}
