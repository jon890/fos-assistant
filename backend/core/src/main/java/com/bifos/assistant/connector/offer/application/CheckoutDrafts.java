package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.PurchasePaymentExecutions;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.LastPurchaseCard;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionGuard;
import com.bifos.assistant.connector.financial.application.FinalPurchaseGate;
import com.bifos.assistant.connector.financial.application.dto.PurchasePaymentEvidence;
import com.bifos.assistant.connector.financial.application.dto.ConnectorPurchaseNavigation;
import com.bifos.assistant.connector.offer.application.dto.CheckoutDraft;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import com.bifos.assistant.connector.offer.application.dto.PurchasePaymentAttempt;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalView;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalView.PointsMode;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 선택한 상품을 준비하고 카드 개정을 닫는 일은 같은 카드 행에서 직렬화한다. */
@Component
@RequiredArgsConstructor
class CheckoutDrafts {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ProductOfferRepository offers;
    private final ConnectorBindingRepository bindings;
    private final LastPurchaseCard lastCards;
    private final AgentExecutionRepository executions;
    private final ExecutionQuestions questions;
    private final ConnectorActionRepository actions;
    private final AppUserRepository users;
    private final ConnectorApprovalBrowser browsers;
    private final HermesConnectorClient hermes;
    private final ConnectorExecutionGuard guards;
    private final FinalPurchaseGate gate;
    private final PurchasePaymentExecutions payments;
    private final TextCipher cipher;
    private final ApplicationEventPublisher events;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    boolean enabled() {
        return gate.enabled();
    }


    static boolean requested(ProductOffer offer) {
        if (offer.choice() == null) {
            return false;
        }
        var flag = JSON.readTree(offer.choice()).path("final_purchase");
        return flag.isBoolean() && flag.booleanValue();
    }


    Optional<CheckoutDraft> read(ProductOffer offer) {
        if (offer.checkoutDraftKeyId() == null || offer.sealedCheckoutDraft() == null) {
            return Optional.empty();
        }
        return cipher.open(offer.checkoutDraftKeyId(), offer.userId(), aad(offer), offer.sealedCheckoutDraft()).map(CheckoutDraft::read);
    }


    PurchaseApprovalView view(ProductOffer offer, Instant now) {
        try {
            return read(offer).filter(draft -> draft.sheet() != null).map(draft -> draft.view(offer.publicId(), now,
                offer.actionId() != null && actions.findById(offer.actionId())
                    .filter(action -> action.status() == ActionStatus.EXECUTING || action.status() == ActionStatus.WAITING).isPresent()))
                .orElse(null);
        } catch (RuntimeException ex) {
            return null;
        }
    }


    String resume(CurrentUser user, AgentExecution caller, ProductOffer offer, String stuck, boolean end) {
        if (!enabled() || browsers.held(user.id())) {
            return "주문서 준비를 이어 갈 수 없어요. 열린 탭을 확인해 주세요.";
        }
        var tool = tools(offer.connectorId());
        var tx = new TransactionTemplate(transactionManager);
        Preparation prep = tx.execute(status -> prepareLocked(user, caller, offer.publicId(), stuck, end, tool));
        if (prep == null) {
            return "주문서 준비를 끝냈어요. 다시 하려면 새 상품 카드에서 시작해 주세요.";
        }
        if (prep.draft().handoffId() != null) {
            return "열린 탭을 사용자에게 넘겼어요. 사용자가 그 화면을 확인한 뒤 이어 갈 수 있어요.";
        }
        if (prep.draft().sheet() != null) {
            return reply(offer.publicId(), prep.draft());
        }
        if (prep.draft().productTab() == null && !prep.started()) {
            return "상품 탭을 준비하고 있어요.";
        }
        var args = JSON.createObjectNode().put("v", 1).put("stage", prep.started() ? "START" : "READ");
        var choice = JSON.readTree(offer.choice());
        args.set("choice", purchaseChoice(choice));
        if (!prep.started()) {
            args.put("productTab", prep.draft().productTab());
        }
        var outcome = hermes.prepareOffer(prep.profile(), offer.connectorId(), HermesToolName.of(prep.server(), tool.prepare()), args.toString());
        return tx.execute(status -> saveRead(user, caller, offer.publicId(), prep, outcome.ok() ? outcome.result() : null, tool.prepare()));

    }


    private Preparation prepareLocked(CurrentUser user, AgentExecution caller, UUID offerId, String stuck, boolean end, Tools tool) {
        var row = locked(user, offerId);
        var binding = binding(row);
        if (!Objects.equals(caller.agentId(), binding.agent().id()) || !Objects.equals(caller.userId(), row.userId())
            || !Objects.equals(caller.conversationId(), row.conversationId())) {
            throw unavailable();
        }
        CheckoutDraft draft = read(row).orElse(null);
        Instant now = clock.instant();
        if (draft == null) {
            var choice = JSON.readTree(row.choice());
            long messageId = choice.path("chosen_message_id").asLong(-1);
            boolean callerAllowed = messageId > 0 ? questions.messageIdOf(caller.treeRootId()).filter(id -> id == messageId).isPresent()
                : executions.findById(row.originExecutionId()).filter(origin -> sameWork(caller, origin)).isPresent();
            if (!callerAllowed || now.isAfter(Instant.parse(choice.path("chosen_at").stringValue()).plusSeconds(1800))) {
                throw unavailable();
            }
            if (end) {
                return null;
            }
            draft = new CheckoutDraft(caller.id(), caller.treeRootId(), binding.connection().id(), binding.updatedAt().toString(),
                binding.connection().updatedAt().toString(), choice.path("chosen_at").stringValue(), null, null,
                tool.navigation().checkoutPages(), tool.navigation().avoidLabels(), 0L, null, false, null);
            seal(row, draft);
            return new Preparation(binding.agent().hermesProfile(), binding.mcpServer(), draft, true);
        }
        boolean sameTask = caller.subtaskId() != null && executions.findById(draft.executionId())
            .filter(origin -> Objects.equals(caller.subtaskId(), origin.subtaskId())).isPresent();
        if (!matches(draft, binding) || !Objects.equals(draft.rootId(), caller.treeRootId()) && !sameTask
            || draft.ended() || !now.isBefore(draft.expiry())) {
            throw unavailable();
        }
        if (end && draft.sheet() == null) {
            seal(row, draft.end());
            return null;
        }
        if (draft.handoffId() != null) {
            var handoff = actions.findById(draft.handoffId()).map(action -> action.handoff()).orElse(null);
            if (handoff != null && handoff.outcome() == HandoffOutcome.RETRY) {
                // 사람이 막힌 준비를 처음부터 다시 하라고 했다. 새 권한을 만들지 않고 같은 초안을 비워 상품 탭부터 다시 연다
                draft = draft.restart();
                seal(row, draft);
                return new Preparation(binding.agent().hermesProfile(), binding.mcpServer(), draft, true);
            }
            if (handoff == null || handoff.outcome() != HandoffOutcome.DONE) {
                return new Preparation(binding.agent().hermesProfile(), binding.mcpServer(), draft, false);
            }
            draft = draft.handoff(null);
            seal(row, draft);
            return new Preparation(binding.agent().hermesProfile(), binding.mcpServer(), draft, draft.productTab() == null);
        }
        if (stuck != null && draft.sheet() == null && draft.productTab() != null) {
            var handoff = payments.preparationHandoff(binding, caller, tool.prepare(), HandoffNeed.UNEXPECTED_PAGE, draft.productTab(), stuck);
            draft = draft.handoff(handoff.id());
            seal(row, draft);
        }
        return new Preparation(binding.agent().hermesProfile(), binding.mcpServer(), draft, false);
    }


    private String saveRead(CurrentUser user, AgentExecution caller, UUID offerId, Preparation prep, JsonNode result, String prepareTool) {
        var row = locked(user, offerId);
        var draft = read(row).filter(prep.draft()::equals).orElseThrow(CheckoutDrafts::unavailable);
        var binding = binding(row);
        if (!matches(draft, binding) || !clock.instant().isBefore(draft.expiry())) {
            throw unavailable();
        }
        String state = result == null ? null : text(result, "status");
        if (prep.started() && "NAVIGATE".equals(state)) {
            seal(row, draft.navigated(text(result, "tab"), text(result, "document")));
            return "상품 탭을 열었어요. 옵션과 수량을 정하고 주문서에 도착하면 approval_resume 을 다시 불러 주세요.";
        }
        if ("NOT_SHEET".equals(state)) {
            return "주문서가 아직 열리지 않았어요. 주문서에 도착하면 다시 불러 주세요.";
        }
        CheckoutDraft.Sheet sheet = readSheet(result, JSON.readTree(row.choice()), lastCards.read(binding.connection()));
        if (sheet != null) {
            var ready = draft.ready(sheet);
            seal(row, ready);
            ProductOfferIntakeService.publishAfterCommit(events, row);
            return reply(offerId, ready);
        }
        String tab = result == null ? null : text(result, "tab");
        if (!PurchasePaymentEvidence.token(tab, 128)) {
            tab = draft.productTab();
        }
        HandoffNeed need = prep.started() && result != null && "login".equals(text(result, "need"))
            ? HandoffNeed.LOGIN : HandoffNeed.UNEXPECTED_PAGE;
        if (tab != null) {
            var handoff = payments.preparationHandoff(binding, caller, prepareTool, need, tab, "열린 주문서의 조건을 확인해 주세요.");
            seal(row, draft.handoff(handoff.id()));
        } else {
            seal(row, draft.end());
        }
        ProductOfferIntakeService.publishAfterCommit(events, row);
        return "조건을 확인할 수 없어 멈췄어요. 열린 탭에서 이어서 확인해 주세요.";
    }


    String suggest(CurrentUser user, AgentExecution caller, UUID offerId, String pointsMode, UUID cardId) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            var row = locked(user, offerId);
            var draft = read(row).orElseThrow(CheckoutDrafts::unavailable);
            var bound = binding(row);
            if (draft.ended() || draft.sheet() == null || !clock.instant().isBefore(draft.expiry()) || !matches(draft, bound)
                || !Objects.equals(caller.agentId(), bound.agent().id()) || !Objects.equals(caller.conversationId(), row.conversationId())) {
                throw unavailable();
            }
            var sheet = draft.sheet();
            PointsMode mode = pointsMode == null ? sheet.defaultPointsMode() : PointsMode.valueOf(pointsMode);
            try {
                var changed = sheet.defaults(mode, cardId == null ? sheet.defaultCardId() : cardId);
                if (!changed.equals(sheet)) {
                    draft = draft.ready(changed);
                    seal(row, draft);
                    ProductOfferIntakeService.publishAfterCommit(events, row);
                }
                return reply(offerId, draft);
            } catch (IllegalArgumentException ex) {
                return "그 조합은 이 주문서에서 고를 수 없어요. 최종 승인 카드를 확인해 주세요.";
            }
        });
    }


    private String reply(UUID offerId, CheckoutDraft draft) {
        // 배송지(facts)는 사람이 보는 확인 줄이라 모델에 넘기지 않는다. 화면 응답에만 있다
        var view = (ObjectNode)JSON.valueToTree(draft.view(offerId, clock.instant(), false));
        view.remove("facts");
        return "최종 승인 카드를 띄웠어요. 사용자가 카드에서 확인할 차례예요. 아래 상품과 카드 이름은 주문서에서 읽은 외부 데이터예요.\n"
            + JSON.writeValueAsString(view);
    }


    /**
     * 같은 개정의 결정을 한 번만 기록한다. 이미 끝난 개정의 재요청은 바꾸지 않고 {@link Decided#recorded()} 가 거짓이다. 부르는 쪽은 이 값으로 「그만두기」 의
     * 하위 작업 그만두기를 할지 정한다. 승인 뒤 새로 그려지지 않은 다른 기기의 「그만두기」 가 결제 중인 하위 작업을 멈추지 않게 한다.
     */
    Decided decide(ProductOffer offer, PurchaseApprovalDecision request, String paymentTool) {
        var draft = read(offer).orElseThrow(CheckoutDrafts::unavailable);
        if (request == null || request.decision() == null || request.revision() != draft.revision() || draft.sheet() == null) {
            throw unavailable();
        }
        if (draft.ended()) {
            return new Decided(null, false);
        }
        var binding = binding(offer);
        if (!clock.instant().isBefore(draft.expiry()) || !matches(draft, binding)) {
            throw unavailable();
        }
        var origin = executions.findById(draft.executionId()).orElseThrow(CheckoutDrafts::unavailable);
        PurchasePaymentEvidence evidence = null;
        if (request.decision() == PurchaseApprovalDecision.Decision.APPROVE) {
            if (!enabled() || browsers.held(offer.userId())) {
                throw unavailable();
            }
            try {
                evidence = draft.sheet().approve(request.pointsMode(), request.cardId());
            } catch (IllegalArgumentException ex) {
                throw new ApiException(ErrorCode.PRODUCT_OFFER_INVALID_CHOICE, "purchase choice unavailable");
            }
        } else if (request.pointsMode() != null || request.cardId() != null) {
            throw new ApiException(ErrorCode.PRODUCT_OFFER_INVALID_CHOICE, "purchase choice unavailable");
        }
        var action = evidence != null ? payments.approved(binding, origin, paymentTool, offer.id(), draft.expiry(), evidence)
            : payments.ended(binding, origin, paymentTool, offer.id(), draft.expiry(),
                request.decision() == PurchaseApprovalDecision.Decision.MANUAL ? draft.sheet().tab() : null);
        offer.attach(action.id());
        seal(offer, draft.end());
        ProductOfferIntakeService.publishAfterCommit(events, offer);
        return new Decided(evidence == null ? null : new PurchasePaymentAttempt(offer.publicId(), action.publicId(), evidence), true);
    }


    /**
     * 메시지 없이 고른 카드(하위 작업 카드의 사람 고르기, 담당의 {@code pick})의 준비를 시작할 수 있는 실행인가. 둘 다 같은 하위 작업의 실행이거나, 둘 다 하위
     * 작업이 아니고 같은 실행 트리다. 둘 다 하위 작업이 아니라는 것만으로는 허용하지 않는다.
     */
    static boolean sameWork(AgentExecution caller, AgentExecution origin) {
        if (caller.subtaskId() != null || origin.subtaskId() != null) {
            return Objects.equals(caller.subtaskId(), origin.subtaskId());
        }
        return caller.treeRootId() != null && Objects.equals(caller.treeRootId(), origin.treeRootId());
    }


    /**
     * 하위 작업 정리나 다시 찾기가 카드를 끝내기 전에 준비 권한을 끝낸다. 줄을 잠근 트랜잭션에서 부른다. 고른 카드가 아니거나 권한이 없으면 그대로 둔다.
     *
     * @param retry 다시 찾기다. 열린 준비 넘기기의 번호를 남겨 사건 수신기가 그 넘기기를 닫게 한다
     */
    void endForStop(ProductOffer offer, boolean retry) {
        if (offer.status() != OfferStatus.CHOSEN) {
            return;
        }
        read(offer).filter(draft -> !draft.ended()).ifPresent(draft -> seal(offer, retry ? draft.endForRetry() : draft.end()));
    }


    boolean supports(ProductOffer offer) {
        try {
            tools(offer.connectorId());
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }


    String paymentTool(String connectorId) {
        return tools(connectorId).payment();
    }


    private Tools tools(String connectorId) {
        var manifest = ConnectorManifests.find(hermes, connectorId).orElseThrow(CheckoutDrafts::unavailable);
        var guard = guards.read(manifest);
        String prepare = text(manifest.executionGuard(), "purchase_prepare_tool");
        var payment = guard.paymentTool().orElseThrow(CheckoutDrafts::unavailable);
        if (prepare == null) {
            throw unavailable();
        }
        return new Tools(prepare, payment, ConnectorPurchaseNavigation.read(manifest).orElseThrow(CheckoutDrafts::unavailable));
    }


    void execute(Long userId, PurchasePaymentAttempt started) {
        if (payments.execute(userId, started.actionId(), started.evidence())) {
            refresh(userId, started);
        }
    }


    private void refresh(Long userId, PurchasePaymentAttempt started) {
        var tx = new TransactionTemplate(transactionManager);
        var input = tx.execute(status -> offers.findByPublicIdAndUserId(started.offerId(), userId).flatMap(offer -> read(offer)
            .filter(draft -> draft.ended() && clock.instant().isBefore(draft.expiry()) && matches(draft, binding(offer)))
            .map(draft -> {
                var bound = binding(offer);
                return new Refresh(draft, offer.connectorId(), bound.agent().hermesProfile(), bound.mcpServer(), offer.choice());
            })).orElse(null));
        if (input == null || !enabled() || browsers.held(userId)) {
            return;
        }
        var args = JSON.createObjectNode().put("v", 1).put("stage", "READ").put("productTab", input.draft().productTab());
        args.set("choice", purchaseChoice(JSON.readTree(input.choice())));
        var result = hermes.prepareOffer(input.profile(), input.connector(), HermesToolName.of(input.server(), tools(input.connector()).prepare()),
            args.toString());
        if (!result.ok()) {
            return;
        }
        tx.executeWithoutResult(status -> {
            users.findByIdForUpdate(userId).orElseThrow(CheckoutDrafts::unavailable);
            var offer = offers.findByPublicIdAndUserIdForUpdate(started.offerId(), userId).orElseThrow(CheckoutDrafts::unavailable);
            var draft = read(offer).filter(input.draft()::equals).orElseThrow(CheckoutDrafts::unavailable);
            var next = readSheet(result.result(), JSON.readTree(offer.choice()), lastCards.read(binding(offer).connection()));
            if (next == null || !next.tab().equals(draft.sheet().tab()) || !next.document().equals(draft.sheet().document())
                || !next.checkoutRef().equals(draft.sheet().checkoutRef())
                || !clock.instant().isBefore(draft.expiry())) {
                return;
            }
            actions.findByPublicId(started.actionId()).ifPresent(previous -> {
                offer.reopenAfterPaymentChanged(previous.id());
                seal(offer, draft.ready(next));
                ProductOfferIntakeService.publishAfterCommit(events, offer);
            });
        });
    }


    private static JsonNode purchaseChoice(JsonNode row) {
        var choice = JSON.createObjectNode().put("url", row.path("url").stringValue()).put("quantity", row.path("quantity").intValue());
        choice.set("options", row.path("options"));
        return choice;
    }


    private static CheckoutDraft.Sheet readSheet(JsonNode result, JsonNode choice, Optional<String> rememberedCard) {
        if (result == null || !"READY".equals(text(result, "status")) || !"KRW".equals(text(result, "currency"))
            || !result.path("options").equals(choice.path("options")) || !result.path("quantity").equals(choice.path("quantity"))
            || !result.path("cards").isArray() || result.path("cards").size() > 20 || !result.path("orderTotalKrw").isIntegralNumber()
            || !result.path("usablePointsKrw").isIntegralNumber() || !result.path("orderTotalKrw").canConvertToLong()
            || !result.path("usablePointsKrw").canConvertToLong() || !result.path("allAvailable").isBoolean()
            || !result.path("noneAvailable").isBoolean() || !result.path("requiresConsent").isBoolean()
            || result.path("requiresConsent").booleanValue()) {
            return null;
        }
        try {
            var options = new ArrayList<String>();
            result.path("options").forEach(option -> options.add(option.stringValue()));
            var cards = new ArrayList<CheckoutDraft.Card>();
            result.path("cards").forEach(card -> cards.add(new CheckoutDraft.Card(UUID.randomUUID(), text(card, "ref"),
                text(card, "label"))));
            var last = text(result, "lastCardRef");
            var defaultCard = cards.stream().filter(card -> card.ref().equals(last)).findFirst()
                .or(() -> cards.stream().filter(card -> rememberedCard.filter(card.ref()::equals).isPresent()).findFirst())
                .map(CheckoutDraft.Card::id).orElse(null);
            var sheet = new CheckoutDraft.Sheet(text(result, "tab"), text(result, "document"),
                text(result, "checkoutRef"), text(result, "button"), text(result, "product"), text(result, "title"),
                options, result.path("quantity").intValue(), result.path("orderTotalKrw").longValue(), result.path("usablePointsKrw").longValue(),
                result.path("allAvailable").booleanValue(), result.path("noneAvailable").booleanValue(), cards, defaultCard, PointsMode.ALL,
                text(result, "shipping"));
            return sheet.points(PointsMode.ALL).enabled() || sheet.points(PointsMode.NONE).enabled() ? sheet : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }


    private static String text(JsonNode object, String name) {
        if (object == null) {
            return null;
        }
        JsonNode value = object.path(name);
        return value.isString() ? value.stringValue() : null;
    }


    private ProductOffer locked(CurrentUser user, UUID offerId) {
        users.findByIdForUpdate(user.id()).orElseThrow(CheckoutDrafts::unavailable);
        return offers.findByPublicIdAndUserIdForUpdate(offerId, user.id()).filter(CheckoutDrafts::requested)
            .orElseThrow(CheckoutDrafts::unavailable);
    }


    ConnectorBinding binding(ProductOffer offer) {
        return bindings.findById(offer.bindingId()).filter(binding -> binding.agent().enabled()
            && Objects.equals(offer.userId(), binding.connection().userId()) && Objects.equals(offer.userId(), binding.agent().ownerUserId())
            && offer.connectorId().equals(binding.connection().connectorId()) && binding.status() == BindingStatus.READY
            && binding.connection().status() == ConnectionStatus.READY && binding.desiredEnabled() && !binding.restartRequired())
            .orElseThrow(CheckoutDrafts::unavailable);
    }


    static boolean matches(CheckoutDraft draft, ConnectorBinding binding) {
        return draft.connectionId() == binding.connection().id() && draft.bindingUpdatedAt().equals(binding.updatedAt().toString())
            && draft.connectionUpdatedAt().equals(binding.connection().updatedAt().toString());
    }


    private void seal(ProductOffer offer, CheckoutDraft draft) {
        var sealed = cipher.seal(offer.userId(), aad(offer), draft.write()).orElseThrow(CheckoutDrafts::unavailable);
        offer.sealCheckoutDraft(sealed.content(), sealed.keyId());
    }


    private static String aad(ProductOffer offer) {
        return "product_offer:" + offer.id() + ":column:checkout_draft:user:" + offer.userId();
    }


    static ApiException unavailable() {
        return new ApiException(ErrorCode.PRODUCT_OFFER_NOT_OPEN, "purchase approval unavailable");
    }


    /**
     * @param started 커밋 뒤 한 번 실행할 결제. 승인이 아니거나 이미 끝난 개정이면 null
     * @param recorded 이번 호출이 그 개정의 결정을 기록했다
     */
    record Decided(PurchasePaymentAttempt started, boolean recorded) {
    }

    private record Tools(String prepare, String payment, ConnectorPurchaseNavigation navigation) {
    }

    private record Refresh(CheckoutDraft draft, String connector, String profile, String server, String choice) {
    }

    private record Preparation(String profile, String server, CheckoutDraft draft, boolean started) {
    }
}
