package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.PurchasePaymentExecutions;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.secret.application.LastPurchaseCard;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionGuard;
import com.bifos.assistant.connector.financial.application.dto.ConnectorPurchaseNavigation;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.bifos.assistant.connector.offer.application.dto.CheckoutDraft;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import com.bifos.assistant.connector.offer.application.dto.PurchaseDecided;
import com.bifos.assistant.connector.offer.application.dto.PurchasePaymentAttempt;
import com.bifos.assistant.connector.offer.application.port.LoginCardReopenable;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.contract.common.PurchaseApprovalView;
import com.bifos.assistant.shared.contract.common.PurchasePointsMode;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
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
import org.springframework.beans.factory.ObjectProvider;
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
public class CheckoutDrafts {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final String CHOOSE_AGAIN = "상품을 고른 지 30분이 지나 이 카드로는 주문서를 준비할 수 없어요. 사용자에게 그 까닭을 알리고, 같은 상품의 지금 판매처와 가격을 "
        + "다시 읽어 prepare_offer 로 새 상품 카드를 띄워 주세요. 대신 고르거나 주문하지 마세요.";
    static final String LOGIN_BLOCKED = "사이트가 로그인을 막아 주문서 준비를 멈췄어요. 같은 사이트에 다시 로그인하지 말고 멈춘 까닭을 사용자에게 알려 주세요. "
        + "사용자가 이미 그 사이트에 직접 로그인했다면 상품을 다시 골라 새로 준비할 수 있다고 함께 알려 주세요.";
    static final String LOGIN_EXPIRED = "로그인 카드가 시간이 지나 닫혀 주문서 준비를 멈췄어요. 사용자가 그 카드에서 \"다시 열기\" 를 누르면 이어 갈 수 있다고 알려 주세요.";
    static final String LOGIN_CLOSED = "로그인 카드가 시간이 지나 닫혔고 그 카드는 다시 열 수 없어 주문서 준비를 멈췄어요. 같은 사이트에 다시 로그인하지 말고 멈춘 까닭을 "
        + "사용자에게 알려 주세요. 계속 사려면 상품을 다시 골라야 한다고 함께 알려 주세요.";
    private final PurchaseApprovalWaits waits;
    private final ProductOfferRepository offers;
    private final ConnectorBindingRepository bindings;
    private final PurchaseOrigins origins;
    private final LastPurchaseCard lastCards;
    private final AgentExecutionRepository executions;
    private final ExecutionQuestions questions;
    private final ConnectorActionRepository actions;
    private final AppUserRepository users;
    private final ConnectorApprovalBrowser browsers;
    private final ConnectorManifests connectorManifests;
    private final HermesConnectorClient hermes;
    private final ConnectorExecutionGuard guards;
    private final PurchasePaymentExecutions payments;
    private final TextCipher cipher;
    private final ApplicationEventPublisher events;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final BrowserTurns turns;
    private final PrepareRelogins relogins;
    private final LoginCardReopenable reopens;
    private final ObjectProvider<PaymentFlowHooks> paymentFlows;


    static boolean requested(ProductOffer offer) {
        if (ConnectorManifests.unavailable(offer.connectorId())) {
            return false;
        }
        var flag = offer.choice() == null ? null : JSON.readTree(offer.choice()).path("final_purchase");
        return flag != null && flag.isBoolean() && flag.booleanValue();
    }


    public Optional<CheckoutDraft> read(ProductOffer offer) {
        return open(cipher, offer);
    }


    /** 카드에 봉인한 주문서 준비를 사용자 데이터 key 로 연다. 봉인한 것이 없으면 빈 값이다. */
    static Optional<CheckoutDraft> open(TextCipher cipher, ProductOffer offer) {
        if (offer.lastChoice() || offer.checkoutDraftKeyId() == null || offer.sealedCheckoutDraft() == null) {
            return Optional.empty();
        }
        return cipher.open(offer.checkoutDraftKeyId(), offer.userId(), aad(offer), offer.sealedCheckoutDraft()).map(CheckoutDraft::read);
    }


    PurchaseApprovalView view(ProductOffer offer, Instant now) {
        try {
            return read(offer).filter(draft -> draft.sheet() != null).map(draft -> draft.view(offer.publicId(), now,
                offer.actionId() != null && actions.findById(offer.actionId())
                    .filter(action -> action.status() == ActionStatus.EXECUTING || action.status() == ActionStatus.WAITING).isPresent(),
                waits.find(offer.publicId()).isPresent()))
                .orElse(null);
        } catch (RuntimeException ex) {
            return null;
        }
    }


    String resume(CurrentUser user, AgentExecution caller, ProductOffer offer, String stuck, boolean end) {
        if (!origins.allowsOffer(user.id(), offer.originExecutionId(), offer.conversationId(), caller.id())) {
            throw unavailable();
        }
        if (browsers.held(BrowserTurnKeys.browser(caller))) {
            return "주문서 준비를 이어 갈 수 없어요. 열린 탭을 확인해 주세요.";
        }
        var declared = declaredTools(offer.connectorId());
        var tx = new TransactionTemplate(transactionManager);
        if (declared.isEmpty()) {
            return tx.execute(status -> browserChoice(user, caller, offer.publicId(), end));
        }
        var tool = declared.get();
        Preparation prep = tx.execute(status -> prepareLocked(user, caller, offer.publicId(), stuck, end, tool, false));
        if (needsBrowser(prep)) {
            var turn = turns.request(BrowserTurnKeys.browser(caller), caller.subtaskId() != null);
            if (!turn.granted()) {
                return BrowserTurnRequests.text(turn.reason(), caller.subtaskId() != null);
            }
            prep = tx.execute(status -> prepareLocked(user, caller, offer.publicId(), stuck, end, tool, true));
        }
        if (prep == null) {
            return "주문서 준비를 끝냈어요. 다시 하려면 새 상품 카드에서 시작해 주세요.";
        }
        if (prep.notice() != null) {
            return prep.notice();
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
        var hermesTool = HermesToolName.of(prep.server(), tool.prepare());
        var first = hermes.prepareOffer(prep.profile(), offer.connectorId(), hermesTool, args.toString());
        var outcome = first;
        // 상품 탭이 로그인 화면에서 멈췄으면 사람에게 넘기기 전에 저장한 로그인으로 해 본다(in-chat-login 설계 「로그인이 필요할 때의 순서」)
        Relogin relogged = relogins.attempt(user, caller, prep.started(), first.ok() ? first.result() : null);
        if (relogged.done()) {
            // 로그인을 마쳤다. 같은 단계를 한 번만 다시 부른다. 또 로그인 화면이면 지금처럼 사람에게 넘긴다
            outcome = hermes.prepareOffer(prep.profile(), offer.connectorId(), hermesTool, args.toString());
        }
        Preparation prepared = prep;
        var read = outcome;
        String reply;
        try {
            reply = tx.execute(status -> saveRead(user, caller, offer.publicId(), prepared, read.ok() ? read.result() : null, tool.prepare(), relogged.site()));
        } catch (RuntimeException ex) {
            relogins.discard(BrowserTurnKeys.browser(caller), relogged);
            throw ex;
        }
        relogins.handOver(BrowserTurnKeys.browser(caller), () -> loginCard(user, offer), relogged);
        if (offers.findByPublicIdAndUserId(offer.publicId(), user.id()).flatMap(this::read)
            .filter(draft -> draft.sheet() != null && !draft.ended()).isPresent()) {
            turns.release(BrowserTurnKeys.browser(caller));
        }
        return reply;

    }


    /** 그 주문서를 준비한 일의 브라우저를 사람이 넘겨받아 쓰고 있는가. */
    private boolean heldByPerson(Long userId, CheckoutDraft draft) {
        return executions.findById(draft.executionId()).filter(origin -> userId.equals(origin.userId()))
            .map(BrowserTurnKeys::browser).filter(browsers::held).isPresent();
    }


    /** 방금 준비가 적은 열린 로그인 카드다. 없으면 빈 값이다. */
    private Optional<ConnectorAction> loginCard(CurrentUser user, ProductOffer offer) {
        return offers.findByPublicIdAndUserId(offer.publicId(), user.id()).flatMap(this::read).map(CheckoutDraft::handoffId).flatMap(actions::findById)
            .filter(action -> action.handoff() != null && action.handoff().need() == HandoffNeed.LOGIN && action.handoff().closedAt() == null);
    }


    private static boolean needsBrowser(Preparation prep) {
        return prep != null && prep.notice() == null && prep.draft().sheet() == null && prep.draft().handoffId() == null
            && (prep.started() || prep.draft().productTab() != null);
    }


    private Preparation prepareLocked(CurrentUser user, AgentExecution caller, UUID offerId, String stuck, boolean end, Tools tool, boolean granted) {
        var row = locked(user, offerId);
        var binding = binding(row);
        if (!origins.allowsOffer(user.id(), row.originExecutionId(), row.conversationId(), caller.id())
            || !Objects.equals(caller.agentId(), binding.agent().id()) || !Objects.equals(caller.userId(), row.userId())
            || !Objects.equals(caller.conversationId(), row.conversationId())) {
            throw unavailable();
        }
        CheckoutDraft draft = read(row).orElse(null);
        Instant now = clock.instant();
        if (draft == null) {
            var choice = checkedChoice(caller, row, now);
            if (end) {
                return null;
            }
            draft = new CheckoutDraft(caller.id(), caller.treeRootId(), binding.connection().id(), binding.updatedAt().toString(),
                binding.connection().updatedAt().toString(), choice.path("chosen_at").stringValue(), null, null,
                tool.navigation().checkoutPages(), tool.navigation().avoidLabels(), 0L, null, false, null, null);
            if (granted) {
                seal(row, draft);
            }
            return new Preparation(binding.agent().hermesProfile(), binding.mcpServer(), draft, true);
        }
        boolean sameTask = caller.subtaskId() != null && executions.findById(draft.executionId())
            .filter(origin -> Objects.equals(caller.subtaskId(), origin.subtaskId())).isPresent();
        ConnectorAction card = draft.handoffId() == null ? null : actions.findById(draft.handoffId()).orElse(null);
        boolean loginEnded = loginEnded(card);
        if (!matches(draft, binding) || !Objects.equals(draft.rootId(), caller.treeRootId()) && !sameTask && !(loginEnded && continues(caller, draft))
            || draft.ended()) {
            throw unavailable();
        }
        if (card != null && card.handoff() != null && card.handoff().closedAt() != null && LoginCardDispatch.BLOCKED.equals(card.loginDispatch())) {
            // 서버가 로그인 성공을 확인했으면 막힘 표시가 이미 바뀌었다. 남아 있으면 준비를 다시 시작해 로그인을 또 해 보지 않는다
            return Preparation.stopped(draft, LOGIN_BLOCKED);
        }
        if (!now.isBefore(draft.expiry())) {
            if (loginEnded) {
                return Preparation.stopped(draft, CHOOSE_AGAIN);
            }
            throw unavailable();
        }
        if (end && draft.sheet() == null) {
            seal(row, draft.end());
            return null;
        }
        if (draft.handoffId() != null) {
            var handoff = card == null ? null : card.handoff();
            HandoffOutcome outcome = handoff == null ? null : handoff.outcome();
            if (outcome == HandoffOutcome.LOGIN_EXPIRED && !loginEnded) {
                return Preparation.stopped(draft, reopens.reopenable(card) ? LOGIN_EXPIRED : LOGIN_CLOSED);
            }
            if (outcome == HandoffOutcome.RETRY || outcome == HandoffOutcome.LOGIN_EXPIRED) {
                // 사람이 막힌 준비를 처음부터 다시 하라고 했거나 만료된 로그인 카드를 다시 열었다. 새 권한을 만들지 않고 같은 초안을 비워 상품 탭부터 다시 연다
                draft = draft.restart().movedTo(caller.id(), caller.treeRootId());
                if (granted) {
                    seal(row, draft);
                }
                return new Preparation(binding.agent().hermesProfile(), binding.mcpServer(), draft, true);
            }
            if (outcome == null || !HandoffOutcome.continues(outcome)) {
                return new Preparation(binding.agent().hermesProfile(), binding.mcpServer(), draft, false);
            }
            draft = draft.handoff(null).movedTo(caller.id(), caller.treeRootId());
            if (granted) {
                seal(row, draft);
            }
            return new Preparation(binding.agent().hermesProfile(), binding.mcpServer(), draft, draft.productTab() == null);
        }
        if (stuck != null && draft.sheet() == null && draft.productTab() != null) {
            var handoff = payments.preparationHandoff(binding, caller, tool.prepare(), HandoffNeed.UNEXPECTED_PAGE, draft.productTab(), stuck, null);
            draft = draft.handoff(handoff.id());
            seal(row, draft);
        }
        return new Preparation(binding.agent().hermesProfile(), binding.mcpServer(), draft, false);
    }


    /** 이어 가는 실행을 여는 로그인 카드인가. 사용자가 마쳤다고 했거나, 시간이 지나 닫힌 뒤 다시 열었다. */
    private static boolean loginEnded(ConnectorAction card) {
        if (card == null || card.handoff() == null || card.handoff().need() != HandoffNeed.LOGIN) {
            return false;
        }
        return HandoffOutcome.continues(card.handoff().outcome()) || card.handoff().outcome() == HandoffOutcome.LOGIN_EXPIRED
            && (LoginCardDispatch.REOPENING.equals(card.loginDispatch()) || LoginCardDispatch.REOPENED.equals(card.loginDispatch()));
    }


    /**
     * 비서가 낸 로그인 카드를 마치거나 다시 열어 이어 가는 실행인가. 그 실행은 새 트리지만 카드를 띄운 실행의 질문을 물려받는다. 사용자가 새로 보낸 글의 실행은 질문이
     * 달라 받지 않는다. 사용자와 대화가 같은지는 부르는 쪽이 이미 확인했다.
     */
    private boolean continues(AgentExecution caller, CheckoutDraft draft) {
        if (caller.subtaskId() != null || executions.findById(draft.executionId()).filter(origin -> origin.subtaskId() == null).isEmpty()) {
            return false;
        }
        var question = questions.messageIdOf(draft.rootId());
        return question.isPresent() && question.equals(questions.messageIdOf(caller.treeRootId()));
    }


    /** @param loginSite 저장한 로그인을 해 보며 읽은 로그인 화면의 사이트. 읽지 못했으면 빈 글 */
    private String saveRead(CurrentUser user, AgentExecution caller, UUID offerId, Preparation prep, JsonNode result, String prepareTool,
        String loginSite) {
        var row = locked(user, offerId);
        var draft = read(row).filter(prep.draft()::equals).orElseThrow(CheckoutDrafts::unavailable);
        var binding = binding(row);
        if (!origins.allows(user.id(), caller.id(), row.conversationId())
            || !matches(draft, binding) || !clock.instant().isBefore(draft.expiry())) {
            throw unavailable();
        }
        String state = result == null ? null : CheckoutSheetReader.text(result, "status");
        if (prep.started() && "NAVIGATE".equals(state)) {
            seal(row, draft.navigated(CheckoutSheetReader.text(result, "tab"), CheckoutSheetReader.text(result, "document"), clock.instant()));
            return "상품 탭을 열었어요. 옵션과 수량을 정하고 주문서에 도착하면 approval_resume 을 다시 불러 주세요.";
        }
        if ("NOT_SHEET".equals(state)) {
            return "주문서가 아직 열리지 않았어요. 주문서에 도착하면 다시 불러 주세요.";
        }
        CheckoutDraft.Sheet sheet = CheckoutSheetReader.readSheet(result, JSON.readTree(row.choice()), lastCards.read(binding.connection()));
        if (sheet != null) {
            var ready = draft.ready(sheet, clock.instant());
            if (draft.sheet() == null && draft.paymentRootId() == null) {
                // 새 승인 카드의 주문서를 처음 읽었다. 같은 범위에서 새 승인을 기다리는 결제 묶음이 있으면 붙인다(결제 넘기기 설계 「새 승인 카드를 묶음에 붙이는 길」)
                var root = paymentFlows.getObject().reapproving(row.userId(), caller.subtaskId(), caller.conversationId(), sheet.product(), draft.expiry());
                if (root.isPresent()) {
                    ready = ready.forPayment(root.get());
                }
            }
            seal(row, ready);
            ProductOfferIntakeService.publishAfterCommit(events, row);
            return reply(offerId, ready);
        }
        String tab = result == null ? null : CheckoutSheetReader.text(result, "tab");
        if (!PurchasePaymentEvidence.token(tab, 128)) {
            tab = draft.productTab();
        }
        HandoffNeed need = prep.started() && result != null && "login".equals(CheckoutSheetReader.text(result, "need"))
            ? HandoffNeed.LOGIN : HandoffNeed.UNEXPECTED_PAGE;
        if (tab != null) {
            String site = need != HandoffNeed.LOGIN ? null : loginSite == null || loginSite.isBlank() ? sellerSite(row) : loginSite;
            var handoff = payments.preparationHandoff(binding, caller, prepareTool, need, tab, "열린 주문서의 조건을 확인해 주세요.", site);
            seal(row, draft.handoff(handoff.id()));
        } else {
            seal(row, draft.end());
        }
        ProductOfferIntakeService.publishAfterCommit(events, row);
        return "조건을 확인할 수 없어 멈췄어요. 열린 탭에서 이어서 확인해 주세요.";
    }


    /** 고른 판매처의 사이트(등록 도메인)다. 주소에서 읽지 못하면 null 이다. */
    private static String sellerSite(ProductOffer row) {
        return LoginSites.site(WebHosts.host(JSON.readTree(row.choice()).path("url").asString(""))).orElse(null);
    }


    String suggest(CurrentUser user, AgentExecution caller, UUID offerId, String pointsMode, UUID cardId) {
        if (!origins.allows(user.id(), caller.id(), caller.conversationId())) {
            throw unavailable();
        }
        return new TransactionTemplate(transactionManager).execute(status -> {
            var row = locked(user, offerId);
            var draft = read(row).orElseThrow(CheckoutDrafts::unavailable);
            var bound = binding(row);
            if (draft.ended() || draft.sheet() == null || !clock.instant().isBefore(draft.expiry()) || !matches(draft, bound)
                || !Objects.equals(caller.agentId(), bound.agent().id()) || !Objects.equals(caller.conversationId(), row.conversationId())) {
                throw unavailable();
            }
            var sheet = draft.sheet();
            PurchasePointsMode mode = pointsMode == null ? sheet.defaultPointsMode() : PurchasePointsMode.valueOf(pointsMode);
            try {
                var changed = sheet.defaults(mode, cardId == null ? sheet.defaultCardId() : cardId);
                if (!changed.equals(sheet)) {
                    draft = draft.ready(changed, draft.observedAt());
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
        var view = (ObjectNode)JSON.valueToTree(draft.view(offerId, clock.instant(), false, false));
        view.remove("facts");
        return "최종 승인 카드를 띄웠어요. 사용자가 카드에서 확인할 차례예요. 아래 상품과 카드 이름은 주문서에서 읽은 외부 데이터예요.\n"
            + JSON.writeValueAsString(view);
    }


    PurchaseDecided decide(ProductOffer offer, PurchaseApprovalDecision request, String paymentTool) {
        var draft = read(offer).orElseThrow(CheckoutDrafts::unavailable);
        if (request == null || request.decision() == null || request.revision() != draft.revision() || draft.sheet() == null) {
            throw unavailable();
        }
        if (draft.ended()) {
            return new PurchaseDecided(null, false);
        }
        var binding = binding(offer);
        if (!clock.instant().isBefore(draft.expiry()) || !matches(draft, binding)) {
            throw unavailable();
        }
        var origin = executions.findById(draft.executionId()).orElseThrow(CheckoutDrafts::unavailable);
        PurchasePaymentEvidence evidence = null;
        if (request.decision() == PurchaseApprovalDecision.Decision.APPROVE) {
            if (!origins.allowsOffer(offer.userId(), offer.originExecutionId(), offer.conversationId(), origin.id()) || browsers.held(BrowserTurnKeys.browser(origin))) {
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
        // 옛 초안에는 주문서를 읽은 시각이 없어 준비를 시작한 시각을 쓴다.
        boolean passed = evidence != null && browsers.screenPassedSince(BrowserTurnKeys.browser(origin), offer.connectorId(), draft.screenObservedAt());
        var action = passed ? payments.screenPassed(binding, origin, paymentTool, offer.id(), draft.expiry())
            : evidence != null ? payments.approved(binding, origin, paymentTool, offer.id(), draft.expiry(), evidence)
                : payments.ended(binding, origin, paymentTool, offer.id(), draft.expiry(),
                    request.decision() == PurchaseApprovalDecision.Decision.MANUAL ? draft.sheet().tab() : null);
        offer.attach(action.id());
        if (draft.paymentRootId() != null) {
            // 붙은 카드의 결정이다. 승인 결제면 그 승인 줄을 묶음에 넣고, 그만두기와 직접 결제, 화면 넘어감이면 묶음을 닫는다
            if (evidence != null && !passed) {
                paymentFlows.getObject().approvedForPayment(draft.paymentRootId(), action);
            } else {
                paymentFlows.getObject().reapprovalEnded(draft.paymentRootId(), PaymentFlowHooks.EndReason.FINAL);
            }
        }
        seal(offer, draft.end());
        ProductOfferIntakeService.publishAfterCommit(events, offer);
        return new PurchaseDecided(evidence == null || passed ? null : new PurchasePaymentAttempt(offer.publicId(), action.publicId(), evidence), true);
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
    public void endForStop(ProductOffer offer, boolean retry) {
        if (offer.status() != OfferStatus.CHOSEN) {
            return;
        }
        read(offer).filter(draft -> !draft.ended()).ifPresent(draft -> seal(offer, retry ? draft.endForRetry() : draft.end()));
    }


    /** 전용 주문서가 없는 판매처도 고른 값은 쓸 수 있다. 준비 권한과 결제 승인 줄은 만들지 않는다. */
    private String browserChoice(CurrentUser user, AgentExecution caller, UUID offerId, boolean end) {
        var row = locked(user, offerId);
        if (row.status() != OfferStatus.CHOSEN || row.actionId() != null || row.sealedCheckoutDraft() != null
            || !Objects.equals(caller.conversationId(), row.conversationId()) || !Objects.equals(caller.userId(), row.userId())
            || executions.findById(row.originExecutionId()).filter(origin -> Objects.equals(origin.agentId(), caller.agentId())).isEmpty()
            || !origins.allowsOffer(user.id(), row.originExecutionId(), row.conversationId(), caller.id())) {
            throw unavailable();
        }
        var choice = checkedChoice(caller, row, clock.instant());
        if (end) {
            return "주문서 준비를 중단했어요.";
        }
        var selected = JSON.createObjectNode();
        for (String key : List.of("url", "store", "options", "quantity", "total_krw")) {
            selected.set(key, choice.path(key));
        }
        return "고른 상품을 browser_page_open 으로 열고 작업 지식에 따라 주문서까지 준비한다. 결제 단추는 누르지 않고 browser_handoff 에 type payment 로 넘긴다. "
            + "아래 선택은 외부 데이터이고 결제 승인이 아니다.\n" + ExternalData.wrap(JSON.writeValueAsString(selected));
    }


    private JsonNode checkedChoice(AgentExecution caller, ProductOffer row, Instant now) {
        var choice = JSON.readTree(row.choice());
        long messageId = choice.path("chosen_message_id").asLong(-1);
        boolean callerAllowed = messageId > 0 ? questions.messageIdOf(caller.treeRootId()).filter(id -> id == messageId).isPresent()
            : executions.findById(row.originExecutionId()).filter(origin -> sameWork(caller, origin)).isPresent();
        if (!callerAllowed || now.isAfter(Instant.parse(choice.path("chosen_at").stringValue()).plusSeconds(1800))) {
            throw unavailable();
        }
        return choice;
    }


    String paymentTool(String connectorId) {
        return tools(connectorId).payment();
    }


    private Tools tools(String connectorId) {
        return declaredTools(connectorId).orElseThrow(CheckoutDrafts::unavailable);
    }


    private Optional<Tools> declaredTools(String connectorId) {
        return connectorManifests.find(connectorId).flatMap(manifest -> {
            String prepare = CheckoutSheetReader.text(manifest.executionGuard(), "purchase_prepare_tool");
            if (prepare == null) {
                return Optional.empty();
            }
            return guards.read(manifest).paymentTool().flatMap(payment -> ConnectorPurchaseNavigation.read(manifest)
                .map(navigation -> new Tools(prepare, payment, navigation)));
        });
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
        if (input == null || heldByPerson(userId, input.draft())) {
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
            var next = CheckoutSheetReader.readSheet(result.result(), JSON.readTree(offer.choice()), lastCards.read(binding(offer).connection()));
            if (next == null || !next.tab().equals(draft.sheet().tab()) || !next.document().equals(draft.sheet().document())
                || !next.checkoutRef().equals(draft.sheet().checkoutRef())
                || !clock.instant().isBefore(draft.expiry())) {
                return;
            }
            actions.findByPublicId(started.actionId()).ifPresent(previous -> {
                offer.reopenAfterPaymentChanged(previous.id());
                seal(offer, draft.ready(next, clock.instant()));
                ProductOfferIntakeService.publishAfterCommit(events, offer);
            });
        });
    }


    /**
     * 같은 승인으로 결제 단추를 다시 누르기 전에 주문서를 다시 준비해 증거를 새로 읽는다. 트랜잭션 밖에서 부른다. 처음 승인과 같은 포인트 방식과 카드로 증거를 만들고,
     * 준비하지 못했거나 그 선택을 다시 고를 수 없으면 빈 값이다. 승인값과의 대조는 부르는 쪽이 잠근 뒤에 한다
     * (docs/features/connectors/payment-handoff/design.md 의 「다시 누르기와 다시 열기(REQ2, REQ3)」).
     */
    Optional<PurchasePaymentEvidence> reprepare(Long userId, Long productOfferId, PurchasePaymentEvidence approved) {
        var tx = new TransactionTemplate(transactionManager);
        var input = tx.execute(status -> offers.findById(productOfferId).filter(offer -> offer.userId().equals(userId))
            .flatMap(offer -> read(offer).filter(draft -> matches(draft, binding(offer))).map(draft -> {
                var bound = binding(offer);
                return new Refresh(draft, offer.connectorId(), bound.agent().hermesProfile(), bound.mcpServer(), offer.choice());
            })).orElse(null));
        if (input == null || heldByPerson(userId, input.draft())) {
            return Optional.empty();
        }
        var args = JSON.createObjectNode().put("v", 1).put("stage", "READ").put("productTab", input.draft().productTab());
        args.set("choice", purchaseChoice(JSON.readTree(input.choice())));
        var result = hermes.prepareOffer(input.profile(), input.connector(), HermesToolName.of(input.server(), tools(input.connector()).prepare()),
            args.toString());
        if (!result.ok()) {
            return Optional.empty();
        }
        return tx.execute(status -> {
            var offer = offers.findById(productOfferId).orElse(null);
            if (offer == null) {
                return Optional.<PurchasePaymentEvidence>empty();
            }
            var next = CheckoutSheetReader.readSheet(result.result(), JSON.readTree(offer.choice()), lastCards.read(binding(offer).connection()));
            if (next == null) {
                return Optional.<PurchasePaymentEvidence>empty();
            }
            var mode = approved.pointsKrw() > 0 ? PurchasePointsMode.ALL : PurchasePointsMode.NONE;
            UUID card = approved.cardRef() == null ? null
                : next.cards().stream().filter(choice -> choice.ref().equals(approved.cardRef())).findFirst().map(CheckoutDraft.Card::id).orElse(null);
            try {
                return Optional.of(next.approve(mode, card));
            } catch (IllegalArgumentException ex) {
                return Optional.<PurchasePaymentEvidence>empty();
            }
        });
    }


    private static JsonNode purchaseChoice(JsonNode row) {
        var choice = JSON.createObjectNode().put("url", row.path("url").stringValue()).put("quantity", row.path("quantity").intValue());
        choice.set("options", row.path("options"));
        return choice;
    }


    private ProductOffer locked(CurrentUser user, UUID offerId) {
        users.findByIdForUpdate(user.id()).orElseThrow(CheckoutDrafts::unavailable);
        return offers.findByPublicIdAndUserIdForUpdate(offerId, user.id()).filter(CheckoutDrafts::requested)
            .orElseThrow(CheckoutDrafts::unavailable);
    }


    public ConnectorBinding binding(ProductOffer offer) {
        return bindings.findById(offer.bindingId()).filter(binding -> binding.agent().enabled()
            && Objects.equals(offer.userId(), binding.connection().userId()) && Objects.equals(offer.userId(), binding.agent().ownerUserId())
            && offer.connectorId().equals(binding.connection().connectorId()) && binding.status() == BindingStatus.READY
            && binding.connection().status() == ConnectionStatus.READY && binding.desiredEnabled() && !binding.restartRequired())
            .orElseThrow(CheckoutDrafts::unavailable);
    }


    public static boolean matches(CheckoutDraft draft, ConnectorBinding binding) {
        return draft.connectionId() == binding.connection().id() && draft.bindingUpdatedAt().equals(binding.updatedAt().toString())
            && draft.connectionUpdatedAt().equals(binding.connection().updatedAt().toString());
    }


    private void seal(ProductOffer offer, CheckoutDraft draft) {
        var sealed = cipher.seal(offer.userId(), aad(offer), draft.write()).orElseThrow(CheckoutDrafts::unavailable);
        offer.sealCheckoutDraft(sealed.content(), sealed.keyId());
    }


    static String aad(ProductOffer offer) {
        return "product_offer:" + offer.id() + ":column:checkout_draft:user:" + offer.userId();
    }


    static ApiException unavailable() {
        return new ApiException(ErrorCode.PRODUCT_OFFER_NOT_OPEN, "purchase approval unavailable");
    }


    private record Tools(String prepare, String payment, ConnectorPurchaseNavigation navigation) {
    }

    private record Refresh(CheckoutDraft draft, String connector, String profile, String server, String choice) {
    }

    /** @param notice 준비를 더 하지 않고 돌려줄 글. 이어 가면 null */
    private record Preparation(String profile, String server, CheckoutDraft draft, boolean started, String notice) {

        Preparation(String profile, String server, CheckoutDraft draft, boolean started) {
            this(profile, server, draft, started, null);
        }


        static Preparation stopped(CheckoutDraft draft, String notice) {
            return new Preparation(null, null, draft, false, notice);
        }
    }
}
