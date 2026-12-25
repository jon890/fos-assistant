package com.bifos.assistant.connector.payment.application;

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
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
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
    /**
     * 결제 앱으로 요청까지 한 넘기기의 안내 글이다. 카드의 한 줄은 {@link #VERIFY_NOTE} 를 그대로 써서, 이 글을 모르는 웹도 결제 전 화면이 아니라 결제 뒤의 인증
     * 카드를 보인다.
     */
    static final String APP_GUIDE = "휴대폰의 결제 앱에서 승인해 주세요.";
    /** 요청 단추를 누른 뒤 새 창이 떴을 때의 안내 글이다. 카드의 한 줄은 {@link #APP_GUIDE} 와 같은 까닭으로 {@link #VERIFY_NOTE} 를 쓴다. */
    static final String WINDOW_GUIDE = "새로 뜬 창에서 이어서 진행해 주세요.";
    /** 웹이 카드 안내로 받는 글자 수의 상한이다(web 의 handoff.ts). */
    private static final int MAX_GUIDE = 80;
    static final String HANDED = "결제 화면을 사람에게 넘겼다. 결제 단추와 본인 확인은 사람이 한다. 사람이 마칠 때까지 그 화면을 누르지 않는다.";
    static final String NO_CONVERSATION = "대화 밖의 실행이라 결제 화면을 넘기지 못했다. 사용자에게 직접 결제해 달라고 안내한다.";
    static final String STOPPED_PURCHASE = "사용자가 결제를 그만뒀다. 같은 주문서를 다시 넘기지 말고 이 구매 일을 끝낸다.";
    static final String ANSWERED_REOPENING = "주문서를 다시 여는 동안 사용자가 이 결제를 마치거나 그만뒀다. 결제가 됐을 수 있으니 주문서를 다시 넘기지 말고 이 구매를 멈춘다. 주문 내역은 확인하라는 지시가 있을 때만 읽는다.";
    private static final String TOOL = ControlPlaneActions.BROWSER_PAGE_ACT;

    private final AgentExecutionRepository executions;
    private final AppUserRepository users;
    private final ConnectorActionRepository actions;
    private final ConnectorActionBodies bodies;
    private final HandoffOpenings openings;
    private final ConnectorHandoffs handoffs;
    private final PaymentFlows flows;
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
            Optional<String> refusal = stage == Stage.ORDER_SHEET ? sheetRefusal(origin) : Optional.empty();
            if (refusal.isPresent()) {
                return new Opened(false, refusal.get());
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
            PaymentSheet sheet = order == null ? null
                : new PaymentSheet(order.siteName(), order.product(), order.options(), order.quantity(), order.amountKrw());
            Optional<String> differences = flows.orderSheetHanded(row, sheet, now);
            if (!Objects.equals(row.paymentRootId(), row.id())) {
                // 다시 연 주문서다. 넘겨받은 화면이 새로 띄운 까닭을 보이게 한다
                bodies.noteHandoff(row, REOPENED_NOTE);
            }
            return new Opened(true, differences.map(text -> HANDED + " " + text).orElse(HANDED));
        });
    }


    @Override
    public Optional<String> humanStep(Long userId, Long originExecutionId, String tab) {
        // 화면 조작의 사람 몫 넘기기가 만든 줄이다. 같은 실행과 탭의 넘기기는 하나라 그 키로 찾는다
        String dedupeKey = Sha256.hex("fos-browser-handoff:" + userId + ":" + originExecutionId + ":" + tab);
        return new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            ConnectorAction row = actions.findByDedupeKey(dedupeKey).filter(found -> found.handoff() != null && found.handoff().closedAt() == null).orElse(null);
            if (row != null && (row.handoff().need() != HandoffNeed.HUMAN_STEP || row.paymentRootId() != null)) {
                return Optional.<String>empty();
            }
            AgentExecution origin = executions.findById(originExecutionId)
                .filter(found -> found.conversationId() != null && Objects.equals(found.userId(), userId)).orElse(null);
            Optional<String> refusal = origin == null ? Optional.empty() : sheetRefusal(origin);
            if (row == null) {
                // 앞서 거절해 닫은 카드는 다시 열지 않는다. 같은 탭에서 또 멈춰도 까닭을 준다
                return refusal;
            }
            if (refusal.isPresent()) {
                handoffs.close(row, true, refusal.get().equals(STOPPED_PURCHASE) ? HandoffOutcome.STOPPED : HandoffOutcome.MOVED_ON);
                return refusal;
            }
            flows.orderSheetHanded(row, null, clock.instant());
            return Optional.<String>empty();
        });
    }


    /** 사람이 이미 그만뒀거나 마친 구매면 주문서를 넘기지 않는 까닭이다. 사용자 줄을 잠근 트랜잭션 안에서 부른다. */
    private Optional<String> sheetRefusal(AgentExecution origin) {
        if (flows.stoppedPurchase(origin)) {
            return Optional.of(STOPPED_PURCHASE);
        }
        return flows.answeredReopening(origin) ? Optional.of(ANSWERED_REOPENING) : Optional.empty();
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
        return flows.report(userId, origin.conversationId(), originExecutionId, lookupId, new PaymentOrderReport(readable, lines, ordersReadable, paymentsReadable));
    }


    /** 이 결제의 것인지 모르는 다른 창이 함께 떴을 때의 안내 글이다. 도메인을 잘라 보이면 다른 사이트로 읽히므로, 길면 도메인을 통째로 뺀다. */
    static String besideGuide(String otherSites) {
        String named = besideText(otherSites.isEmpty() ? "" : "(" + otherSites + ")");
        return named.length() <= MAX_GUIDE ? named : besideText("");
    }


    private static String besideText(String sites) {
        return "앱에 승인 요청이 갔을 수 있어요. 새로 뜬 다른 창" + sites + "은 이 결제의 창인지 확인하지 못했어요.";
    }
}
