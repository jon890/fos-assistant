package com.bifos.assistant.connector.payment.application.service;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.payment.application.PaymentApprovals;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement.Screen;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.mcp.payment.application.port.SentPayments;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제를 보낸 화면의 기억을 결제 묶음의 시도 기록에 둔다. 묶음을 봉인한 칸 안에 있어 새 칸이나 표가 없다. 기억을 고칠 때는 묶음의 상태와 기다림 시각을 그대로 둔다.
 */
@Service
@RequiredArgsConstructor
public class SentPaymentRecords implements SentPayments {
    private final ConnectorActionRepository actions;
    private final PaymentFlowCodec codec;
    private final PaymentFlows flows;
    private final PaymentApprovals approvals;
    private final PaymentScreens screens;
    private final PlatformTransactionManager transactionManager;


    @Override
    public List<SentPayment> of(AgentExecution caller) {
        return new TransactionTemplate(transactionManager).execute(status -> remembered(caller.userId())
            .sorted(Comparator.comparing((PaymentRoot root) -> root.flow().choice().current().sentAt()).reversed())
            .map(root -> payment(root, scope(caller))).toList());
    }


    /** 결제를 보낸 화면의 기억이 있고 아직 끝을 확인하지 않은 묶음이다. */
    private Stream<PaymentRoot> remembered(Long userId) {
        return actions.findPaymentRootsOfUser(userId).stream()
            .flatMap(first -> codec.open(first).map(flow -> new PaymentRoot(first, flow)).stream())
            .filter(root -> root.flow().choice() != null && !root.flow().phase().confirmed() && root.flow().phase() != PaymentPhase.NOT_SENT)
            .filter(root -> root.flow().choice().sentBrowser().isPresent());
    }


    /** 그 실행의 범위다. 브리핑처럼 대화도 하위 작업도 없는 실행이면 비어 있고, 어느 결제도 그 실행의 것이 아니다. */
    private static Optional<PaymentFlow.Scope> scope(AgentExecution caller) {
        return caller.subtaskId() == null && caller.conversationId() == null ? Optional.empty()
            : Optional.of(new PaymentFlow.Scope(caller.subtaskId(), caller.conversationId()));
    }


    private static SentPayment payment(PaymentRoot root, Optional<PaymentFlow.Scope> scope) {
        PaymentFlow flow = root.flow();
        String browser = flow.choice().sentBrowser().orElseThrow();
        var addresses = flow.choice().unsureAddresses(browser);
        State state = addresses.isEmpty() ? State.UNPAID : flow.phase().ended() || flow.phase() == PaymentPhase.DEFERRED ? State.CLOSED
            : scope.filter(flow.scope()::equals).isPresent() ? State.AWAITING : State.OTHER;
        return new SentPayment(root.first().id(), browser, addresses.orElseGet(Set::of), state);
    }


    @Override
    public void remember(AgentExecution caller, Long rootId, String browser, String address) {
        change(caller, rootId, flow -> flow.seen(browser, address));
    }


    @Override
    public void forget(AgentExecution caller, String address) {
        List<Long> roots = new TransactionTemplate(transactionManager).execute(status -> remembered(caller.userId()).map(root -> root.first().id()).toList());
        roots.forEach(rootId -> change(caller, rootId, flow -> flow.released(address)));
    }


    private void change(AgentExecution caller, Long rootId, UnaryOperator<PaymentFlow> change) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            PaymentRoot locked = flows.lockWithUser(rootId).filter(root -> root.first().userId().equals(caller.userId()))
                .orElseThrow(() -> new IllegalStateException("payment not found"));
            codec.seal(locked.first(), change.apply(locked.flow()), locked.first().paymentWaitSince());
        });
    }


    @Override
    public boolean settledScreen(AgentExecution caller, Long rootId, PageRead read) {
        Optional<Map<String, Object>> order = Optional.ofNullable(new TransactionTemplate(transactionManager).execute(status -> flows.peek(rootId)
            .filter(root -> root.first().userId().equals(caller.userId())).map(root -> approvals.orderOf(root.flow(), rootId)).orElse(null)));
        return order.map(found -> screens.sentScreen(caller.userId(), caller.id(), found, read))
            .filter(screen -> screen == Screen.ORDERS || screen == Screen.COMPLETED).isPresent();
    }
}
