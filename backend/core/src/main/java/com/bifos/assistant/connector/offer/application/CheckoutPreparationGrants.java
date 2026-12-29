package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.browser.domain.BrowserKey;

import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.offer.application.dto.CheckoutDraft;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants.Grant;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Instant;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
class CheckoutPreparationGrants implements PurchasePreparationGrants {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ProductOfferRepository offers;
    private final CheckoutDrafts drafts;
    private final Clock clock;
    private final PurchaseOrigins origins;
    private final ConnectorApprovalBrowser browsers;
    private final LastChoiceOffers choices;
    /** 구매가 쓰던 탭의 기억은 프로세스 안에만 있다. 이 시각보다 앞선 구매의 탭은 알 수 없다. */
    private Instant startedAt;


    @PostConstruct
    void started() {
        startedAt = clock.instant();
    }


    @Override
    public boolean usesChoice(AgentExecution caller) {
        return choices.usesChoice(caller);
    }


    @Override
    public Optional<ChoiceProgress> progress(AgentExecution caller) {
        return choices.progress(caller);
    }


    @Override
    public Optional<Instant> priceDeclinedAt(Long subtaskId) {
        return choices.priceDeclinedAt(subtaskId);
    }


    @Override
    public Optional<Bound> bind(AgentExecution caller, String tab, Instant since, String document, boolean initial) {
        return choices.bind(caller, tab, since, document, initial);
    }


    @Override
    public void moving(AgentExecution caller, Bound bound) {
        choices.move(caller, bound, null);
    }


    @Override
    public void moved(AgentExecution caller, Bound bound, String next) {
        choices.move(caller, bound, next);
    }


    @Override
    public boolean allows(Long userId, Long executionId, Long conversationId) {
        return origins.allows(userId, executionId, conversationId);
    }


    @Override
    public boolean startedPlan(Long executionId) {
        return origins.startedPlan(executionId);
    }


    @Override
    public boolean registered(AgentExecution caller) {
        return origins.registered(caller);
    }


    @Override
    public boolean afterPurchase(AgentExecution caller, Instant browserSince) {
        return origins.received(caller) || origins.workedBetween(caller, browserSince == null ? Instant.EPOCH : browserSince, startedAt);
    }


    @Override
    public boolean active(Long userId) {
        return offers.existsByUserIdAndSealedCheckoutDraftIsNotNull(userId);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<Grant> find(BrowserKey browserKey, Long conversationId, Long rootId, String tabId, String url) {
        Long userId = browserKey.userId();
        for (ProductOffer offer : offers.findByUserIdAndSealedCheckoutDraftIsNotNullOrderByIdDesc(userId)) {
            var found = drafts.read(offer);
            if (found.isEmpty()) {
                continue;
            }
            var draft = found.get();
            boolean product = tabId.equals(draft.productTab());
            boolean sheet = (draft.sheet() != null && tabId.equals(draft.sheet().tab()))
                || (clock.instant().isBefore(draft.expiry()) && draft.checkoutPages().stream().anyMatch(url::startsWith));
            if ((!product && !sheet) || !browsers.sameSeat(browserKey, draft.executionId())) {
                continue;
            }
            boolean writable = !ConnectorManifests.unavailable(offer.connectorId()) && product && !sheet && !draft.ended() && draft.handoffId() == null
                && clock.instant().isBefore(draft.expiry()) && Objects.equals(rootId, draft.rootId())
                && !browsers.screenPassedSince(userId, draft.executionId(), draft.screenObservedAt())
                && Objects.equals(conversationId, offer.conversationId()) && sameBinding(offer, draft)
                && origins.allowsOffer(userId, offer.originExecutionId(), conversationId, draft.executionId());
            var choice = JSON.readTree(offer.choice());
            List<String> options = new ArrayList<>();
            choice.path("options").forEach(option -> options.add(option.stringValue()));
            return Optional.of(new Grant(choice.path("url").stringValue(), options, choice.path("quantity").intValue(),
                draft.checkoutPages(), draft.avoidLabels(), true, writable, draft.productDocument()));
        }
        return Optional.empty();
    }


    private boolean sameBinding(ProductOffer offer, CheckoutDraft draft) {
        try {
            return CheckoutDrafts.matches(draft, drafts.binding(offer));
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
