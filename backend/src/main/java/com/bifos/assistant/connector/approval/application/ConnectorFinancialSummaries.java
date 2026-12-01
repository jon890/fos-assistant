package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.approval.application.dto.PreparedActionDisplay;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionSnapshot;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.connector.financial.application.FinancialDigest;
import com.bifos.assistant.connector.financial.application.FinancialOrderLimits;
import com.bifos.assistant.connector.approval.application.dto.CheckoutActionSummary;
import com.bifos.assistant.connector.approval.application.dto.FinancialActionSummary;
import com.bifos.assistant.connector.approval.application.dto.FinancialActionSummary.Normalization;
import com.bifos.assistant.connector.financial.application.dto.FinancialLimitStatus;
import com.bifos.assistant.connector.financial.application.dto.FinancialLimitValues;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.FinancialLimitKind;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 금융 승인 카드에 붙일 요약이다(ADR-20261013 / financial-order-opening). 주인의 위험도 {@code FINANCIAL} 줄과, 주문서 준비의
 * {@code PURCHASE} 줄({@link #checkouts}, ADR-20261113 / purchase-checkout)을 다룬다.
 *
 * <p>저장한 snapshot 을 승인과 같은 검증으로 연다. 열지 못하면 승인 단추를 그리지 않도록 {@code available=false} 를 낸다. 외부를 부르지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorFinancialSummaries {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final TextCipher cipher;
    private final FinancialDigest digest;
    private final FinancialOrderLimits limits;
    private final Clock clock;
    private final ConnectorCatalogCache catalog;


    /** 줄 번호마다의 요약이다. 없거나 남의 줄이거나 금융 줄이 아니면 빠진다. */
    @Transactional(readOnly = true)
    public Map<UUID, FinancialActionSummary> summaries(CurrentUser user, List<UUID> actionIds) {
        var found = new LinkedHashMap<UUID, FinancialActionSummary>();
        // 상한과 오늘 쓴 금액은 사용자마다 한 번만 읽는다.
        var usage = new Usage(user.id());
        for (UUID actionId : actionIds) {
            owned(user, actionId).map(action -> summary(action, usage)).ifPresent(summary -> found.put(actionId, summary));
        }
        return found;
    }


    /** 그 줄의 요약이다. 없거나 남의 줄이거나 금융 줄이 아니면 빈 값이다. */
    @Transactional(readOnly = true)
    public Optional<FinancialActionSummary> summaryOf(CurrentUser user, UUID actionId) {
        return owned(user, actionId).map(action -> summary(action, new Usage(user.id())));
    }


    /** 주문서 준비 줄마다의 카드 요약이다(ADR-20261113 / purchase-checkout). 없거나 남의 줄이거나 구매 줄이 아니면 빠진다. */
    @Transactional(readOnly = true)
    public Map<UUID, CheckoutActionSummary> checkouts(CurrentUser user, List<UUID> actionIds) {
        var found = new LinkedHashMap<UUID, CheckoutActionSummary>();
        for (UUID actionId : actionIds) {
            var action = actions.findByPublicId(actionId)
                .filter(row -> user.id().equals(row.userId()) && row.risk() == ToolRisk.PURCHASE).orElse(null);
            if (action == null) {
                continue;
            }
            found.put(actionId, checkout(action));
        }
        return found;
    }


    /** 그 줄의 주문서 카드 요약이다. 없거나 남의 줄이거나 구매 줄이 아니면 빈 값이다. */
    @Transactional(readOnly = true)
    public Optional<CheckoutActionSummary> checkoutOf(CurrentUser user, UUID actionId) {
        return Optional.ofNullable(checkouts(user, List.of(actionId)).get(actionId));
    }


    /**
     * 주문서 준비 줄이 승인한 상품 주소다. 저장한 snapshot 을 카드와 같은 검증으로 연다. 열지 못하면 빈 값이다. 주문 확인 도구에 줄
     * 결제 넘기기 맥락이 쓴다(ConnectorPaymentContexts). 부르는 쪽이 이미 그 사용자의 구매 줄을 골랐다.
     */
    Optional<String> checkoutUrlOf(ConnectorAction action) {
        if (action.risk() != ToolRisk.PURCHASE) {
            return Optional.empty();
        }
        var summary = checkout(action);
        return summary.available() ? Optional.ofNullable(summary.url()) : Optional.empty();
    }


    /** 저장한 금융 snapshot 에서 표시 블록을 열고 manifest 에서 범위의 이름을 읽는다. */
    public Map<UUID, PreparedActionDisplay> displays(CurrentUser user, List<UUID> actionIds) {
        var manifests = new LinkedHashMap<String, Optional<ConnectorManifest>>();
        var found = new LinkedHashMap<UUID, PreparedActionDisplay>();
        for (UUID actionId : actionIds) {
            owned(user, actionId).ifPresent(action -> found.put(actionId, display(action, manifests)));
        }
        return found;
    }


    private PreparedActionDisplay display(ConnectorAction action, Map<String, Optional<ConnectorManifest>> manifests) {
        try {
            var row = action.bodyErasedAt() == null ? contents.findById(action.id()).orElse(null) : null;
            if (row == null) {
                return PreparedActionDisplay.unavailable();
            }
            var snapshot = ConnectorExecutionSnapshot.open(action, row, cipher, digest);
            JsonNode display = JSON.readTree(snapshot.summaryJson()).get("display");
            if (display == null) {
                return PreparedActionDisplay.unavailable();
            }
            var manifest = manifests.computeIfAbsent(action.connectorId(),
                connectorId -> ConnectorActionDetails.readManifest(catalog, connectorId)).orElseThrow();
            JsonNode stored = JSON.readTree(snapshot.scopeJson());
            var scope = new LinkedHashMap<String, PreparedActionDisplay.Row>();
            for (JsonNode field : manifest.executionGuard().path("scope_fields")) {
                String arg = text(field, "arg");
                String key = text(field, "field");
                String label = manifest.fields().stream().filter(candidate -> candidate.key().equals(key))
                    .findFirst().orElseThrow().label();
                if (label == null || label.isBlank() || !stored.has(arg)
                    || scope.putIfAbsent(arg, new PreparedActionDisplay.Row(label, text(stored, arg))) != null) {
                    return PreparedActionDisplay.unavailable();
                }
            }
            if (!scope.keySet().equals(stored.propertyNames())) {
                return PreparedActionDisplay.unavailable();
            }
            var rows = new ArrayList<PreparedActionDisplay.Row>();
            display.get("rows").forEach(item -> rows.add(new PreparedActionDisplay.Row(text(item, "label"), text(item, "value"))));
            var notices = new ArrayList<PreparedActionDisplay.Notice>();
            display.get("notices").forEach(item -> notices.add(new PreparedActionDisplay.Notice(text(item, "tone"), text(item, "text"))));
            return new PreparedActionDisplay(true, List.copyOf(scope.values()), text(display, "title"), rows, notices);
        } catch (RuntimeException ex) {
            log.warn("금융 승인 표시 블록을 열지 못했다 actionId={} kind={}", action.publicId(), ex.getClass().getSimpleName());
            return PreparedActionDisplay.unavailable();
        }
    }


    private CheckoutActionSummary checkout(ConnectorAction action) {
        try {
            var row = action.bodyErasedAt() == null ? contents.findById(action.id()).orElse(null) : null;
            if (row == null) {
                return CheckoutActionSummary.unavailable();
            }
            var snapshot = ConnectorExecutionSnapshot.open(action, row, cipher, digest);
            if (!ConnectorExecutionSnapshot.CHECKOUT.equals(snapshot.kind())) {
                return CheckoutActionSummary.unavailable();
            }
            JsonNode shown = JSON.readTree(snapshot.summaryJson());
            var options = new ArrayList<CheckoutActionSummary.Option>();
            shown.get("options").forEach(option -> options.add(new CheckoutActionSummary.Option(text(option, "name"), text(option, "value"))));
            return new CheckoutActionSummary(true, text(shown, "title"), text(shown, "store"), options, shown.get("quantity").intValue(),
                shown.get("itemAmountKrw").longValue(), shown.get("shippingFeeKrw").longValue(), shown.get("expectedTotalKrw").longValue(),
                shown.get("regionalExtraFee").booleanValue(), text(shown, "url"));
        } catch (RuntimeException ex) {
            log.warn("주문서 카드 요약을 열지 못했다 actionId={} kind={}", action.publicId(), ex.getClass().getSimpleName());
            return CheckoutActionSummary.unavailable();
        }
    }


    private Optional<ConnectorAction> owned(CurrentUser user, UUID actionId) {
        return actions.findByPublicId(actionId)
            .filter(action -> user.id().equals(action.userId()) && action.risk() == ToolRisk.FINANCIAL);
    }


    private FinancialActionSummary summary(ConnectorAction action, Usage usage) {
        if (action.bodyErasedAt() != null) {
            return FinancialActionSummary.unavailable();
        }
        try {
            var row = contents.findById(action.id()).orElse(null);
            if (row == null) {
                return FinancialActionSummary.unavailable();
            }
            var snapshot = ConnectorExecutionSnapshot.open(action, row, cipher, digest);
            JsonNode scope = JSON.readTree(snapshot.scopeJson());
            if (!ConnectorExecutionSnapshot.ORDER.equals(snapshot.kind()) || !scope.isObject() || scope.size() != 1) {
                return FinancialActionSummary.unavailable();
            }
            JsonNode shown = JSON.readTree(snapshot.summaryJson());
            var changes = new ArrayList<Normalization>();
            for (JsonNode change : shown.path("normalization")) {
                changes.add(new Normalization(text(change, "field"), text(change, "before"), text(change, "after")));
            }
            String currency = text(shown, "currency");
            var status = "CREATE".equals(text(shown, "operation")) ? usage.status(currency) : null;
            return new FinancialActionSummary(true, scope.properties().iterator().next().getValue().stringValue(),
                text(shown, "operation"), text(shown, "symbol"), text(shown, "market"), currency,
                text(shown, "side"), text(shown, "quantity"), text(shown, "orderAmount"), text(shown, "price"),
                text(shown, "orderType"), text(shown, "timeInForce"), text(shown, "orderId"), changes, status);
        } catch (RuntimeException ex) {
            // 예외 메시지에는 원문이 섞일 수 있어 종류만 남긴다.
            log.warn("금융 승인 요약을 열지 못했다 actionId={} kind={}", action.publicId(), ex.getClass().getSimpleName());
            return FinancialActionSummary.unavailable();
        }
    }


    /**
     * 한 사용자의 적용 상한과 오늘 쓴 금액을 처음 쓸 때 한 번 읽는다. 읽지 못하면 카드의 상한 표시만 비우고 요약은 그대로 낸다.
     * 판정은 승인할 때 서버가 다시 하므로 표시를 비워도 승인이 느슨해지지 않는다.
     */
    private final class Usage {
        private final Long userId;
        private FinancialLimitValues values;
        private Map<String, BigDecimal> spent;
        private boolean failed;


        Usage(Long userId) {
            this.userId = userId;
        }


        FinancialLimitStatus status(String currency) {
            if (!"KRW".equals(currency) && !"USD".equals(currency)) {
                return null;
            }
            if (values == null && !failed) {
                try {
                    values = limits.effective(userId);
                    spent = limits.spentToday(userId, null, clock.instant());
                } catch (RuntimeException ex) {
                    failed = true;
                    log.warn("금융 승인 카드의 상한을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
                }
            }
            if (failed) {
                return null;
            }
            BigDecimal daily = values.value(FinancialLimitKind.dailyAmount(currency));
            BigDecimal used = spent.getOrDefault(currency, BigDecimal.ZERO);
            return new FinancialLimitStatus(currency, FinancialOrderLimits.plain(values.value(FinancialLimitKind.orderAmount(currency))),
                FinancialOrderLimits.plain(values.value(FinancialLimitKind.ORDER_QUANTITY)), FinancialOrderLimits.plain(daily),
                FinancialOrderLimits.plain(used), FinancialOrderLimits.plain(daily.subtract(used).max(BigDecimal.ZERO)));
        }
    }


    /** summary 의 칸을 글 그대로 옮긴다. 없거나 null 이면 null 이다. 검증을 지난 summary 라 그 밖의 칸은 문자열이다. */
    private static String text(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() ? null : value.stringValue();
    }
}
