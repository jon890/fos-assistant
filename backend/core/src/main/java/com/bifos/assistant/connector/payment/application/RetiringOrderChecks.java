package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorFinancialSummaries;
import com.bifos.assistant.connector.approval.application.dto.PaymentHandoffResult;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionCurrent;
import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.connector.offer.application.CheckoutDrafts;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.connector.payment.application.port.RetiringOrderChecker;
import com.bifos.assistant.connector.payment.application.port.RetiringOrderChecker.Result;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.auth.UserAccessPolicy;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 이전 승인과 사람이 받은 주문서만 읽는다. 조회가 안 되면 결제나 재개를 시도하지 않는다. */
@Slf4j
@Component
@RequiredArgsConstructor
class RetiringOrderChecks implements RetiringOrderChecker {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorActionExecutionRepository contents;
    private final ConnectorExecutionCurrent current;
    private final ConnectorFinancialSummaries summaries;
    private final PaymentApprovals approvals;
    private final ProductOfferRepository offers;
    private final CheckoutDrafts drafts;
    private final HermesConnectorClient hermes;
    private final PurchaseOrigins origins;
    private final UserAccessPolicy access;
    private final BrowserTurns turns;
    private final BrowserTurnSeats seats;
    private final TransactionTemplate transactions;


    private record Lookup(String profile, String server, String url, long amount, Instant since) {
    }


    public Result check(ConnectorAction action) {
        Long owner = action.userId();
        String key = BrowserTurnKeys.action(action.publicId());
        boolean requested = false;
        boolean acquisitionAttempted = false;
        boolean acquired = false;
        boolean wasKnown = false;
        try {
            if (!ConnectorManifests.RETIRING.equals(action.connectorId()) || !access.allowed(owner)
                || !origins.allows(owner, action.originExecutionId(), action.conversationId())) {
                return Result.UNCONFIRMED;
            }
            Lookup check = lookup(action);
            if (check == null) {
                return Result.UNCONFIRMED;
            }
            requested = true;
            wasKnown = turns.known(owner, key);
            acquisitionAttempted = true;
            if (!turns.request(owner, key, action.conversationId(), false).granted()) {
                if (!wasKnown) {
                    turns.withdraw(owner, key);
                }
                return Result.DEFERRED;
            }
            acquired = true;
            // 카탈로그의 일반 진입점에서는 이미 빠졌다. 이 경로만 읽기 전용 주문 확인 도구를 찾는다.
            var manifest = hermes.readCatalog().stream()
                .filter(row -> ConnectorManifests.RETIRING.equals(row.id()) && check.server().equals(row.mcpServer()))
                .filter(ConnectorToolPolicies::valid).findFirst().orElseThrow();
            var tools = manifest.tools().stream().filter(tool -> ConnectorToolPolicies.find(manifest, tool.name())
                .filter(policy -> policy.paymentContext() && policy.risk() == ToolRisk.READ && policy.approval() == ToolApproval.NONE)
                .isPresent()).toList();
            if (tools.size() != 1) {
                return Result.UNCONFIRMED;
            }
            var args = JSON.createObjectNode();
            args.putObject("_fos_payment").put("v", 1).put("handed_off_at_ms", check.since().toEpochMilli())
                .put("final_amount_krw", check.amount()).put("expected_total_krw", check.amount()).put("url", check.url());
            var answer = hermes.execute(check.profile(), manifest.id(), HermesToolName.of(check.server(), tools.getFirst().name()), args.toString());
            if (!answer.ok() || answer.result() == null || !check.equals(lookup(action))) {
                return Result.UNCONFIRMED;
            }
            var result = answer.result();
            var order = result.path("order");
            return "CONFIRMED".equals(result.path("status").asString("")) && result.path("paid").isBoolean() && result.path("paid").booleanValue()
                && order.path("paid_amount_krw").isIntegralNumber() && order.path("paid_amount_krw").canConvertToLong()
                && order.path("paid_amount_krw").longValue() == check.amount()
                && !Instant.parse(order.path("ordered_at").asString("")).isBefore(check.since()) ? Result.CONFIRMED : Result.UNCONFIRMED;
        } catch (RuntimeException ex) {
            log.warn("이전 주문 내역을 확인하지 못했다 actionId={} kind={}", action.publicId(), ex.getClass().getSimpleName());
            if (acquisitionAttempted && !acquired) {
                if (!wasKnown) {
                    turns.withdraw(owner, key);
                }
                return Result.DEFERRED;
            }
            return Result.UNCONFIRMED;
        } finally {
            if (requested) {
                seats.release(owner, key);
            }
        }
    }


    private Lookup lookup(ConnectorAction action) {
        var content = contents.findById(action.id()).orElse(null);
        if (content == null) {
            return transactions.execute(status -> manual(action));
        }
        var context = current.readContext(action.publicId());
        if (action.handoff() != null && action.handoff().need() == HandoffNeed.PAYMENT) {
            var sheet = PaymentHandoffResult.fromStored(action.resultText());
            if (sheet.isPresent()) {
                return new Lookup(context.profile(), context.mcpServer(), summaries.checkoutUrlOf(action).orElseThrow(),
                    sheet.get().finalAmountKrw(), action.handoff().at());
            }
            // 결제 단추를 누르기 전에 조건이 달라져 사람이 직접 결제하도록 넘긴 주문서다.
            return transactions.execute(status -> manual(action));
        }
        var approved = approvals.ofAction(action.id()).orElseThrow();
        var offer = offers.findById(action.productOfferId()).orElseThrow();
        if (content.consumedAt() == null || !Objects.equals(offer.actionId(), action.id()) || !offer.userId().equals(action.userId())
            || !Objects.equals(offer.bindingId(), context.bindingId()) || !offer.connectorId().equals(action.connectorId())) {
            return null;
        }
        return new Lookup(context.profile(), context.mcpServer(), JSON.readTree(offer.choice()).get("url").stringValue(),
            approved.chargeKrw(), content.consumedAt());
    }


    private Lookup manual(ConnectorAction action) {
        if (action.productOfferId() == null || action.handoff() == null || action.handoff().need() != HandoffNeed.PAYMENT) {
            return null;
        }
        var offer = offers.findById(action.productOfferId()).orElseThrow();
        var binding = drafts.binding(offer);
        var draft = drafts.read(offer).orElseThrow();
        if (!offer.userId().equals(action.userId()) || !Objects.equals(offer.actionId(), action.id())
            || !offer.connectorId().equals(action.connectorId()) || !binding.agent().id().equals(action.agentId())
            || !CheckoutDrafts.matches(draft, binding) || draft.sheet() == null || !draft.sheet().tab().equals(action.handoff().tab())) {
            return null;
        }
        return new Lookup(binding.agent().hermesProfile(), binding.mcpServer(), JSON.readTree(offer.choice()).get("url").stringValue(),
            draft.sheet().orderTotalKrw(), action.handoff().at());
    }
}
