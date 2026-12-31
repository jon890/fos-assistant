package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.connector.offer.application.dto.ApprovedPurchase;
import com.bifos.assistant.connector.offer.application.dto.EarlierChoice;
import com.bifos.assistant.connector.offer.domain.ChoiceConsent;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import com.bifos.assistant.connector.offer.domain.LastChoice.Listing;
import com.bifos.assistant.connector.offer.domain.LastChoice.Selection;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.Showtime;
import com.bifos.assistant.connector.offer.domain.type.ConsentState;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.connector.offer.application.port.HandedSheets;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import com.bifos.assistant.browser.domain.BrowserSeatMap;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.ChoiceProgress;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.ConfigurationMismatch;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.TotalRequired;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.contract.common.ChoiceStage;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.user.application.PurchaseReach;
import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 기본 비서가 브라우저에서 확인한 후보를 하위 작업마다 한 카드에 담는다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class LastChoiceOffers implements PurchaseCandidates {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 동의 기록만 보내는 호출의 칸이다. 다른 칸이 있는데 ready 가 없으면 조건을 저장하지 않았다고 알린다. */
    private static final Set<String> CONSENT_ONLY = Set.of("offerId", "revision", "lookupId", "consent");
    private static final String COMBINATION_RULE = "줄마다 card 는 cards 에 있는 카드이고, orderSubtotalKrw 에 shippingKrw 를 더하고 그 줄의 discountKrw 를 뺀 값이 그 줄의 orderTotalKrw 여야 한다. "
        + "함께 쓸 수 없는 조합은 금액 없이 unavailableReason 만 넣는다. 포인트로 전액을 내는 줄은 card 를 비운다. 같은 조합을 두 번 넣지 않고 pointsKrw 는 쓸 수 있는 포인트를 넘지 않는다. 고른 포인트가 최상위 orderTotalKrw 와 같으면 전액 결제이므로 card 를 비운 줄을 읽어 넣는다. 그보다 작지만 그 카드의 합계 이상이면 그 카드의 줄을 pointsKrw 없이 넣는다. 짐작해 채우지 말고 화면에서 읽어 나머지 칸과 함께 다시 보고한다.";
    private static final String READ_ONLY = "이번에는 조회만 했어요. 구매나 예매를 원하시면 다시 부탁해 주세요.";
    private static final String LOGIN_WAITING = "로그인을 기다리는 중이라 보고를 받지 않았다. 로그인한 뒤 이어서 조건을 읽는다.";
    /** 사람이 고를 것이 남지 않은 카드다. 카드를 표시했다고 답하면 비서가 없는 카드를 승인하라고 전한다. */
    public static final String ALREADY_APPROVED = "이 구매에는 사람이 이미 승인한 카드가 있어 새 카드를 만들지 않았다. 새 카드가 떠 있다고 말하지 않는다. "
        + "그 승인으로 이어 갈 수 있으면 이어 간다. 이어 갈 수 없으면 새 카드가 없고 이 구매를 이어 가려면 새로 부탁해야 한다고 사용자에게 사실대로 알린다.";
    private static final String PREPARE_CHOSEN = "이 일에는 사람이 주문서 준비만 맡긴 카드가 있어 새 카드를 만들지 않았다. 구매를 승인받은 것이 아니라 결제하지 않는다. 새 카드가 떠 있다고 말하지 않는다. "
        + "준비한 주문서까지 알리고, 구매하거나 다시 고르려면 새로 부탁해야 한다고 사용자에게 사실대로 알린다.";
    private static final String ALREADY_SUBMITTED = "이 카드로 이미 결제를 보냈으므로 새 카드를 만들지 않았다. 새 카드가 떠 있다고 말하지 않고 다시 결제하지 않는다. "
        + "결제가 됐는지 확인되지 않았으면 주문 내역부터 확인하고, 확인한 만큼만 사용자에게 알린다.";
    /** 카드를 끝낼 때 남기는, 넘긴 화면을 주문 내역으로 확인한 때와 금액이다. */
    private static final String CHECKED = "orders_checked";
    /** 이번 주문인지 가리지 못해 거둔 카드에, 그 뒤에 시작한 내역 확인에서 주문이 없는 것으로 정해졌다고 남긴다. 값은 그 확인을 시작한 때다. */
    private static final String ABSENT_LATER = "orders_absent_at";
    /** 그 확인에서 주문이 없다고 나왔지만 사용자가 이번 주문이라고 답해 둔 카드에 남긴다. 값은 그렇게 답한 질문의 번호다. */
    private static final String DISPUTED = "orders_disputed_ask";
    /** 금액을 모르는 회차를 고른 카드의 기한이 지났다. 새 카드는 사람이 다시 찾기를 눌러야 받는다. */
    private static final String PICK_EXPIRED = "사람이 회차를 고른 카드의 기한이 지나 새 카드를 만들지 않았다. 카드를 표시했다거나 새 카드가 떠 있다고 말하지 않는다. "
        + "고르는 시간이 지났고 결제하지 않았다고 알린다. 계속하려면 그 카드의 「다시 찾기」를 눌러 달라고 하고 끝낸다.";
    /** 다른 일에서 고른 회차를 새 일의 카드와 견줄 기간이다. 앞선 결제를 새 카드에 알리는 기간과 같다. */
    private static final Duration PICK_KEPT = Duration.ofDays(1);
    private final PurchaseRequests requests;
    private final PurchaseOrigins origins;
    private final AppUserRepository users;
    private final ConversationRepository conversations;
    private final DelegatedSubtaskRepository tasks;
    private final AgentExecutionRepository executions;
    private final BrowserSeatMap browserSeats;
    private final ProductOfferRepository offers;
    private final ChoiceCards cards;
    private final ConnectorActionRepository actions;
    private final PurchaseReach reach;
    private final PurchaseReachNotices reachNotices;
    /** 구현이 이 클래스를 쓰므로 늦게 꺼낸다. */
    private final ObjectProvider<HandedSheets> sheets;
    private final Clock clock;
    private final PlatformTransactionManager transactions;


    public boolean usesChoice(AgentExecution caller) {
        return requests.usesChoice(caller);
    }


    @Override
    public String receive(AgentExecution caller, JsonNode input) {
        List<String> buying = new ArrayList<>();
        String answer = accept(() -> create(caller, ChoiceReports.candidates(input), ChoiceReports.givenNumber(input, "budgetKrw"),
            ChoiceReports.quantity(input), ChoiceReports.quantityUnit(input), ChoiceReports.recommendation(input), ChoiceReports.comparisons(input),
            ChoiceReports.differentOrder(input), buying));
        if (buying.isEmpty()) {
            return answer;
        }
        // 카드를 저장한 뒤에 정한다. 정하지 못해도 카드는 그대로다
        Map<String, Object> told = new LinkedHashMap<>();
        reachNotices.claim(caller, buying).putInto(told);
        return told.isEmpty() ? answer : answer + "\n" + JSON.writeValueAsString(told);
    }


    private String accept(Supplier<String> action) {
        try {
            return new TransactionTemplate(transactions).execute(status -> action.get());
        } catch (ApiException ex) {
            return READ_ONLY;
        } catch (LastChoice.OrderTotalMismatch ex) {
            return "할인 전 상품 합계에 배송비를 더하고 할인을 뺀 금액이 실제 주문 합계와 다르다. 주문서를 다시 읽어 네 값을 확인하고 보고한다.";
        } catch (LastChoice.ComparisonMismatch ex) {
            return "comparisons 의 candidateId 와 optionIds 는 같은 보고의 candidates 에 넣은 후보와 그 옵션의 id 여야 한다. 후보에 넣지 않은 상품은 두 칸을 비우고 다시 보고한다.";
        } catch (LastChoice.CombinationMismatch ex) {
            return "combinations 의 줄이 틀렸다. " + COMBINATION_RULE;
        } catch (LastChoice.UnitPriceMismatch ex) {
            return ex.detail() + " 카드가 후보 값에 수량을 곱하므로 candidates 의 priceKrw 와 extraKrw 는 한 개나 한 명의 금액으로, comparisons 의 expectedTotalKrw 는 요청 수량 전체의 금액으로 고쳐 다시 보고한다. "
                + "묶음 상품이면 priceKrw 는 묶음 하나의 금액이고 expectedTotalKrw 는 그 묶음을 요청 수량만큼 산 금액이다. "
                + "묶음 할인으로 금액이 같아졌으면 그 할인을 discountKrw 에 적는다.";
        } catch (LastChoice.CardNameMismatch ex) {
            return "카드의 issuer 는 글자, 공백, `.`, `&`, `-` 만 40자까지, lastFour 는 끝 네 자리 숫자만 받는다. 숫자, 밑줄, 괄호가 든 상품 이름 대신 발급사 이름만 적는다. cards, rewards, combinations, preferred 의 카드를 같은 값으로 고치고 나머지 칸은 빼지 말고 그대로 다시 보고한다.";
        } catch (LastChoice.FieldMismatch ex) {
            return "후보나 조회 결과의 형식을 확인해 주세요. 틀린 칸: " + (ex.getField().isEmpty() ? "보고 전체" : ex.getField()) + ". 받는 값: " + ex.getAccepted()
                + ". 값은 실제로 읽거나 요청받은 것으로 고치고 나머지 칸은 빼지 말고 그대로 다시 보고한다.";
        } catch (IllegalArgumentException | ArithmeticException ex) {
            return "후보나 조회 결과의 형식을 확인해 주세요.";
        }
    }


    private String create(AgentExecution caller, List<Candidate> candidates, Long budget, int quantity, String quantityUnit, LastChoice.Recommendation recommendation,
        List<LastChoice.Comparison> comparisons, boolean differentOrder, List<String> buying) {
        require(caller != null && caller.subtaskId() != null);
        users.findByIdForUpdate(caller.userId()).orElseThrow(CheckoutDrafts::unavailable);
        var task = lockTask(caller.userId(), caller.conversationId(), caller.subtaskId());
        require(current(caller, task) && origins.allows(caller.userId(), caller.id(), caller.conversationId()));
        var existing = offers.findOfSubtask(task.id());
        ProductOffer answered = null;
        if (!existing.isEmpty()) {
            var previous = existing.getLast();
            require(previous.lastChoice() && previous.bindingId() == null);
            if (expiredPick(previous, task)) {
                return PICK_EXPIRED;
            }
            var picked = pickedUnpriced(caller, previous, task);
            if (picked.isPresent()) {
                if (Showtime.asksAgain(candidates, picked.get(), pickedHere(existing))) {
                    return "사람이 이미 고른 회차를 금액 없이 다시 보고했다. 그 회차의 자리와 금액을 읽어 priceKrw 와 좌석 옵션을 넣고 다시 보고한다. "
                        + "상영관 없이 고른 회차인데 같은 시각에 상영관이 둘 이상이면 매진된 상영관까지 slotLabel 에 상영관을 붙여 모두 넣는다. 읽지 못했으면 purchase_preview_report 에 ready=false 와 까닭을 보고한다.";
                }
                answered = previous;
            } else if (previous.status() != OfferStatus.RETRIED) {
                require(previous.status() == OfferStatus.OPEN || previous.status() == OfferStatus.CHOSEN);
                buying.addAll(buyingSites(validate(previous, task)));
                var choice = cards.read(previous);
                if (ChoiceCards.priceDeclined(previous, choice)) {
                    return SubtaskOfferWaits.PRICE_DECLINED;
                }
                // 승인한 카드에서 사람이 더 누를 것은 오른 금액의 확인뿐이다
                if (previous.status() == OfferStatus.OPEN || ChoiceCards.stage(previous, choice, clock.instant()) == ChoiceStage.PRICE) {
                    return waiting(previous);
                }
                if (!PurchaseScope.BUY.name().equals(choice.intent())) {
                    return PREPARE_CHOSEN;
                }
                if (previous.actionId() != null && !choice.reopening()) {
                    return ALREADY_SUBMITTED;
                }
                // 새 카드를 받지 못할 일이면 앞 승인도 거두지 않는다
                var kept = sheets.getObject().refusal(caller, differentOrder).or(() -> unselectable(candidates))
                    .or(() -> sheets.getObject().withdrawHanded(caller));
                if (kept.isPresent()) {
                    return kept.get();
                }
                buying.clear();
            } else {
                // 결제 전 내역 확인이 승인을 거둔 카드는 같은 실행도 새 카드를 열 수 있다. 이번 주문인지 애매했으면 비서가 사람에게 먼저 묻는다
                var check = cards.read(previous).orderCheck();
                require(previous.actionId() != null || check != null && !check.absent() || !previous.originExecutionId().equals(caller.id()));
            }
        }
        // 넘긴 주문서로 이미 결제됐을 수 있다. 새 카드를 받으면 같은 주문을 두 번 결제할 수 있다
        var refusal = sheets.getObject().refusal(caller, differentOrder).or(() -> sheets.getObject().doubtRefusal(caller));
        if (refusal.isPresent()) {
            return refusal.get();
        }
        var unselectable = unselectable(candidates);
        if (unselectable.isPresent()) {
            return unselectable.get();
        }
        var listing = new Listing(task.purchaseQuestionId(), task.workId(), task.id(), null, null, null,
            task.purchaseScope().name(), budget, quantity, candidates, recommendation, comparisons,
            sheets.getObject().closedNote(caller).orElse(null), quantityUnit,
            existing.isEmpty() ? pickedElsewhere(caller, candidates) : lastShowtime(existing.getLast()));
        listing.requireUnitPrices();
        listing.requireDistinctSlots();
        if (listing.picked() != null) {
            listing.requireShowtimes();
        }
        if (answered != null) {
            // 고른 회차의 금액이 적힌 새 카드가 앞 카드를 대신한다. 앞 카드의 선택은 새 카드로 옮기지 않아 새 카드에서 처음부터 승인받는다
            answered.foldIfOpen(clock.instant());
        }
        String key = Sha256.hex("purchase-choice:" + task.purchaseQuestionId() + ":" + task.id() + ":" + existing.size());
        ProductOffer created = ProductOffer.forChoice(caller.userId(), caller.conversationId(), caller.id(),
            "browser", null, key, clock.instant().plus(Duration.ofMinutes(30)));
        var row = offers.saveAndFlush(created);
        cards.initialize(row, listing, existing.isEmpty() ? List.of() : cards.read(existing.getLast()).consents());
        buying.addAll(buyingSites(listing));
        return waiting(row) + unknownPayment(caller);
    }


    private Showtime lastShowtime(ProductOffer row) {
        return cards.read(row).lastShowtime(cards.listing(row));
    }


    /** 마지막 카드보다 앞서 이 일에서 고른 회차다. 다른 일에서 물려받기만 한 회차로는 상영관을 이미 물었다고 볼 수 없어 null 이다. */
    private Showtime pickedHere(List<ProductOffer> existing) {
        boolean inherited = cards.listing(existing.getFirst()).picked() != null && existing.subList(0, existing.size() - 1).stream().noneMatch(row -> {
            var choice = cards.read(row);
            return choice.intent() != null || choice.unpricedPick(cards.listing(row));
        });
        return inherited ? null : cards.listing(existing.getLast()).picked();
    }


    /**
     * 같은 예매를 새 일로 다시 맡겼을 때 견줄, 앞선 일에서 고른 회차다. 같은 대화에서 하루 안에 같은 영화의 회차를 고른 가장 최근 카드만 본다. 그 카드의 결제를 확인했으면 끝난 예매라
     * 새 예매와 견주지 않는다. 결제를 보냈어도 그만뒀거나 결과를 모르면 견준다. 알리는 데만 쓰고, 고른 회차를 다시 묻는 것은 막지 않는다.
     *
     * @return 없으면 null
     */
    private Showtime pickedElsewhere(AgentExecution caller, List<Candidate> candidates) {
        var shown = candidates.stream().flatMap(row -> Showtime.of(row).stream()).toList();
        if (shown.isEmpty()) {
            return null;
        }
        for (var row : offers.findByConversationIdAndUserIdAndLastChoiceTrueAndCreatedAtGreaterThanEqualOrderByIdDesc(caller.conversationId(), caller.userId(), clock.instant().minus(PICK_KEPT))) {
            Showtime picked;
            try {
                picked = lastShowtime(row);
            } catch (RuntimeException ex) {
                // 다른 일의 카드라 읽지 못해도 이 일의 카드를 막지 않고 건너뛴다
                log.warn("앞서 고른 회차를 읽지 못했다 offerId={} error={}", row.publicId(), ex.getClass().getSimpleName());
                continue;
            }
            if (picked != null && shown.stream().anyMatch(picked::sameNamedMovie)) {
                return row.actionId() != null && sheets.getObject().paid(row.actionId()) ? null : picked;
            }
        }
        return null;
    }


    /** 앞서 넘긴 화면에서 결제했는지 모르면 덧붙일 사실이다. 없으면 빈 글이다. */
    private String unknownPayment(AgentExecution caller) {
        return unknownPayment(caller.userId(), caller.conversationId(), caller.subtaskId()).map(" "::concat).orElse("");
    }


    /** 앞서 넘긴 화면에서 결제했는지 모르면 비서에게 줄 사실이다. */
    public Optional<String> unknownPayment(Long userId, Long conversationId, Long subtaskId) {
        return sheets.getObject().unknownPayment(userId, conversationId, subtaskId);
    }


    /** @return 고를 수 있는 값이 없는 후보를 고칠 방법이다. 모두 고를 수 있으면 비어 있다 */
    private static Optional<String> unselectable(List<Candidate> candidates) {
        return candidates.stream().allMatch(candidate -> !candidate.available() || candidate.selectableOptions()) ? Optional.empty()
            : Optional.of("구매 가능 후보의 옵션 묶음에 고를 수 있는 값이 없다. 옵션의 추가 금액을 실제 상품 화면에서 확인해 extraKrw 에 넣는다. "
                + "추가 금액이 없음을 확인했으면 0 을 넣고, 확인할 수 없거나 모든 값이 품절인 후보는 available=false 로 다시 보고한다.");
    }


    /** 사람이 금액을 모르는 후보를 골라 두었고, 이 실행이 그 선택을 받아 시작했으면 고른 후보다. 카드를 띄운 실행은 새 카드로 바꾸지 못한다. */
    private Optional<Candidate> pickedUnpriced(AgentExecution caller, ProductOffer previous, DelegatedSubtask task) {
        if (!previous.openAt(clock.instant()) || previous.originExecutionId().equals(caller.id())) {
            return Optional.empty();
        }
        var listing = validate(previous, task);
        var choice = cards.read(previous);
        return choice.awaitsPricedCard(listing, caller.startedAt()) ? Optional.of(choice.picked(listing)) : Optional.empty();
    }


    /** 금액을 모르는 회차를 골라 둔 채 기한이 지난 카드인가. */
    private boolean expiredPick(ProductOffer previous, DelegatedSubtask task) {
        return previous.statusAt(clock.instant()) == OfferStatus.EXPIRED && cards.read(previous).unpricedPick(validate(previous, task));
    }


    /** 결제까지 맡긴 일의 카드에서 살 수 있는 후보의 주소다. 결제가 확인되지 않은 사이트를 알리는 데 쓴다. */
    private static List<String> buyingSites(Listing listing) {
        return PurchaseScope.BUY.name().equals(listing.scope())
            ? listing.candidates().stream().filter(Candidate::available).map(Candidate::url).toList() : List.of();
    }


    private static String waiting(ProductOffer row) {
        return "사람이 고를 카드 " + row.publicId() + "를 표시했다. 비교한 후보의 구성과 금액 및 혜택, 추천과 근거, 카드에서 고를 다음 행동을 짧게 알리고 사람의 선택을 기다린다."
            + ProductOfferIntakeService.CARD_TAKES_CHOICE;
    }


    /**
     * 동의 기록은 조회 결과와 따로 저장한다. 결과가 없거나 거절돼도 이미 한 동의는 남는다. 이제 누를 새 시도와 함께 온 조건은 쿠폰을 받기 전의 금액이라
     * 저장하지 않고 조회를 열어 둔다.
     */
    @Override
    public String report(AgentExecution caller, JsonNode input) {
        if (!input.has("consent")) {
            return conditions(caller, input);
        }
        var noted = consent(caller, input);
        if (input.has("ready") && !noted.press()) {
            return noted.text() + " " + conditions(caller, input);
        }
        return CONSENT_ONLY.containsAll(input.propertyNames()) ? noted.text()
            : noted.text() + " 조건은 저장하지 않았다. 주문서를 읽은 뒤 consent 없이 ready 를 넣어 조건을 모두 다시 보고한다.";
    }


    /**
     * 로그인 카드가 열려 있는데 읽지 못한 조건을 저장하면 하위 작업이 상품 카드에서도 사람을 기다려, 로그인해도 조건 읽기를 이어 가지 못한다. 로그인 카드를 띄우는
     * 쪽({@link LoginChoiceLookups})도 사용자 줄을 먼저 잠그므로 두 순서가 섞이지 않는다.
     */
    private String conditions(AgentExecution caller, JsonNode input) {
        return accept(() -> {
            var offerId = ChoiceReports.uuid(input, "offerId");
            var lookupId = ChoiceReports.uuid(input, "lookupId");
            var read = ChoiceReports.terms(input);
            var terms = read.terms();
            var state = lock(caller.userId(), offerId, ChoiceReports.number(input, "revision"), OfferStatus.OPEN);
            require(current(caller, state.task()) && state.choice().lookupId() != null && state.choice().lookupId().equals(lookupId));
            if (!terms.ready() && actions.existsOpenLoginOfSubtask(caller.userId(), state.task().id())) {
                return LOGIN_WAITING;
            }
            if (terms.ready() && !state.choice().picked(state.listing()).priced()) {
                return "금액을 모르는 채 고른 회차라 이 카드에서는 구매를 맡길 수 없다. 읽은 금액을 priceKrw 에, 좌석을 옵션에 넣어 purchase_candidates 로 새 카드를 띄운다.";
            }
            if (terms.ready() && !terms.completeTotal()) {
                return "실제 주문 합계를 읽어 orderSubtotalKrw (할인 전 상품 합계), shippingKrw, discountKrw, orderTotalKrw (포인트 차감 전 실제 주문 합계)를 다시 보고한다.";
            }
            if (terms.ready() && !state.choice().matchesConfiguration(state.listing(), terms.quantity(), terms.options())) {
                return "주문서에서 확인한 수량과 옵션이 선택과 다르거나 확인되지 않았다. 선택한 구성으로 맞추고 quantity 와 options 를 다시 읽어 보고한다.";
            }
            boolean buying = "BUY".equals(state.listing().scope());
            if (!terms.ready() && terms.quantity() == null && (terms.orderTotalKrw() != null || terms.orderSubtotalKrw() != null)) {
                return "읽은 금액이 몇 개의 금액인지 quantity 에 넣어 다시 보고한다.";
            }
            var saved = state.choice().report(state.listing(), lookupId, terms, state.now());
            if (terms.ready() && buying && !saved.quoted()) {
                return "미리 골라 둘 카드와 포인트의 합계가 combinations 에 없다. 빠진 조합: " + selected(saved) + ". 입력에 card 나 pointsKrw 가 있으면 사람이 고른 그 조합을 읽는다. " + COMBINATION_RULE;
            }
            cards.save(state.row(), saved);
            if (read.orderSheet()) {
                boolean payable = state.task().purchaseScope() == PurchaseScope.BUY && saved.selectable(state.listing());
                reached(caller.userId(), state.listing(), saved, payable ? PurchaseStage.PAY_CARD : PurchaseStage.ORDER_SHEET);
            }
            return (terms.ready() ? "조건을 카드에 표시했다. 사람의 마지막 선택을 기다린다."
                : saved.selectable(state.listing()) ? "읽은 금액과 확인하지 못한 값을 카드에 표시했다. 사람이 승인하거나 다시 읽기, 취소를 고를 때까지 기다린다."
                    : "확인하지 못한 조건을 카드에 표시했다. 사람이 다시 읽기 또는 취소를 고를 때까지 기다린다.")
                + ProductOfferIntakeService.CARD_TAKES_CHOICE + read.unsaved(saved, buying) + unknownPayment(caller);
        });
    }


    /** 미리 골라 둘 카드와 포인트의 이름이다. 비서가 어느 줄이 빠졌는지 알고 그 줄만 더해 다시 보고하게 한다. */
    private static String selected(LastChoice saved) {
        var item = saved.selection();
        var read = saved.terms().cards();
        String card = read.stream().filter(row -> row.id().equals(item.cardId())).map(row -> "카드 " + row.label()).findFirst()
            .orElse("cards 의 카드 가운데 하나");
        return (read.isEmpty() || saved.terms().whole(item.pointsKrw()) ? "카드 없이" : card) + ", 포인트 " + item.pointsKrw() + "원";
    }


    /** 비서에게 줄 답과, 이제 단추를 누르라고 답했는지다. */
    private record ConsentAnswer(String text, boolean press) {
    }


    private ConsentAnswer consent(AgentExecution caller, JsonNode input) {
        try {
            var report = ChoiceReports.consent(input);
            var noted = new TransactionTemplate(transactions).execute(status -> report.consentId() == null
                ? tryConsent(caller, input, report.coupon()) : new NotedConsent(settleConsent(caller, input, report), false));
            var saved = noted.row();
            String next = noted.fresh() ? "새로 적었다. 고른 판매처의 단추를 한 번 누르고 이 번호로 결과를 보고한다."
                : saved.state() == ConsentState.TRYING ? "앞에서 시도한 기록이다. 단추가 남아 있어도 누르지 않고, 화면과 주문서의 할인에서 결과만 확인해 이 번호로 보고한다."
                    : "이 쿠폰의 동의 단추를 다시 누르지 않는다.";
            return new ConsentAnswer("동의 기록 consentId=" + saved.id() + ", state=" + saved.state() + ". " + next, noted.fresh());
        } catch (ApiException | IllegalArgumentException | ArithmeticException ex) {
            return new ConsentAnswer("지금 조회나 저장한 기록과 맞지 않아 동의 기록을 적지 않았다. 동의 단추를 누르지 않는다.", false);
        }
    }


    /** 저장한 동의 줄과, 이 호출이 새로 적었는지다. 새로 적은 줄일 때만 비서가 단추를 누른다. */
    private record NotedConsent(ChoiceConsent row, boolean fresh) {
    }


    /** 동의 단추를 누르기 직전이다. 열린 카드의 지금 개정과 조회일 때만 받는다. 이미 있던 줄은 눌렀을 수 있어 새 시도로 답하지 않는다. */
    private NotedConsent tryConsent(AgentExecution caller, JsonNode input, String coupon) {
        var lookupId = ChoiceReports.uuid(input, "lookupId");
        var state = lock(caller.userId(), ChoiceReports.uuid(input, "offerId"), ChoiceReports.number(input, "revision"), OfferStatus.OPEN);
        require(current(caller, state.task()));
        var next = state.choice().tryConsent(state.listing(), lookupId, coupon);
        if (next != state.choice()) {
            cards.save(state.row(), next);
        }
        var row = next.consent(state.listing().candidate(next.selection().candidateId()).store(), coupon).orElseThrow(CheckoutDrafts::unavailable);
        return new NotedConsent(row, next != state.choice());
    }


    /**
     * 누른 결과다. 같은 하위 작업의 기록 번호로만 찾아 개정이 지났거나 카드가 닫혔어도 받는다. 다시 고르기는 기록을 새 카드로 옮기므로 그 번호를 가진 카드를
     * 모두 고친다.
     */
    private ChoiceConsent settleConsent(AgentExecution caller, JsonNode input, ChoiceReports.ConsentReport report) {
        var lookupId = input.hasNonNull("lookupId") ? ChoiceReports.uuid(input, "lookupId") : null;
        users.findByIdForUpdate(caller.userId()).orElseThrow(CheckoutDrafts::unavailable);
        var task = ownedTask(caller.userId(), caller.conversationId(), caller.subtaskId());
        ChoiceConsent saved = null;
        for (var found : offers.findOfSubtask(task.id())) {
            if (!found.lastChoice() || !caller.userId().equals(found.userId())) {
                continue;
            }
            var row = offers.findByPublicIdAndUserIdForUpdate(found.publicId(), caller.userId()).orElseThrow(CheckoutDrafts::unavailable);
            var choice = cards.read(row);
            var before = choice.consent(report.consentId()).orElse(null);
            if (before == null) {
                continue;
            }
            saved = before.moved(report.state(), lookupId);
            if (saved != before) {
                var after = saved;
                cards.saveConsents(row, choice.withConsents(choice.consents().stream().map(line -> line == before ? after : line).toList()));
            }
        }
        require(saved != null);
        return saved;
    }


    UUID preview(CurrentUser user, UUID id, long revision, Selection selection) {
        try {
            return new TransactionTemplate(transactions).execute(status -> {
                var state = lock(user.id(), id, revision, null);
                var row = state.row();
                var choice = state.choice();
                require(row.actionId() == null);
                if (row.awaitingCheckout()) {
                    // 선택을 바꾸면 이전 카드의 권한과 조회를 함께 끝낸다. 새 카드의 조건을 읽지 못하면 전체를 되돌린다.
                    require(row.closeForStop());
                    var next = ProductOffer.forChoice(row.userId(), row.conversationId(), state.task().currentExecutionId(),
                        row.connectorId(), row.bindingId(), Sha256.hex("purchase-reselect:" + id), row.expiresAt());
                    row = offers.saveAndFlush(next);
                    choice = cards.initialize(row, state.listing(), choice.consents());
                }
                var preview = choice.preview(state.listing(), selection, state.now());
                row.choiceDeadline(preview.expiresAt());
                cards.save(row, preview);
                if (preview.lookupId() != null) {
                    // 옵션을 펼치기만 한 때는 조회 번호가 없다. 상품과 옵션을 모두 고른 때만 남긴다
                    reached(user.id(), state.listing(), preview, PurchaseStage.ITEM);
                }
                return row.publicId();
            });
        } catch (IllegalArgumentException | ArithmeticException ex) {
            throw new ApiException(ErrorCode.PRODUCT_OFFER_INVALID_CHOICE, "invalid purchase selection");
        }
    }


    void choose(CurrentUser user, UUID id, long revision, Selection selection, String intent) {
        update(user, id, revision, OfferStatus.OPEN, state -> {
            var result = state.choice().choose(state.listing(), selection, intent, state.now());
            state.row().choose(null);
            return result;
        });
    }


    /** 제출 직전 대조를 맡은 서버만 호출한다. 모델이나 화면이 인상 확인을 직접 만들 수 없다. */
    public void compare(AgentExecution caller, UUID id, long revision, LastChoice.Price observed) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            var state = lock(caller.userId(), id, revision, OfferStatus.CHOSEN);
            require(current(caller, state.task()));
            var compared = state.choice().compare(observed);
            if (compared != state.choice()) {
                cards.save(state.row(), compared);
            }
        });
    }


    void confirm(CurrentUser user, UUID id, long revision, boolean accept) {
        update(user, id, revision, OfferStatus.CHOSEN, state -> state.choice().confirm(accept, state.now()));
    }


    private void update(CurrentUser user, UUID id, long revision, OfferStatus expected, Function<Locked, LastChoice> change) {
        try {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                var state = lock(user.id(), id, revision, expected);
                cards.save(state.row(), change.apply(state));
            });
        } catch (IllegalArgumentException | ArithmeticException ex) {
            throw new ApiException(ErrorCode.PRODUCT_OFFER_INVALID_CHOICE, "invalid purchase selection");
        }
    }


    private Locked lock(Long userId, UUID id, long revision, OfferStatus expected) {
        users.findByIdForUpdate(userId).orElseThrow(CheckoutDrafts::unavailable);
        Long originId = offers.findOwnerAndOriginByPublicId(id).filter(row -> userId.equals(row.getUserId()))
            .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_OFFER_NOT_FOUND, "product offer not found")).getOriginExecutionId();
        var origin = executions.findById(originId).orElseThrow(CheckoutDrafts::unavailable);
        require(origin.subtaskId() != null);
        var task = lockTask(userId, origin.conversationId(), origin.subtaskId());
        var row = offers.findByPublicIdAndUserIdForUpdate(id, userId).orElseThrow(CheckoutDrafts::unavailable);
        Instant now = clock.instant();
        require(row.lastChoice() && (expected == null ? row.status() == OfferStatus.OPEN || row.status() == OfferStatus.CHOSEN : row.status() == expected));
        Listing listing = validate(row, task);
        var choice = cards.read(row);
        // 열린 카드는 선택 단계의 기한(행)을 본다. 고른 카드는 맡긴 때부터 늘어난 봉인한 선택의 기한만 본다(아래 줄).
        // 행 기한은 늘리지 않아 다시 고른 카드가 원래 선택 기한을 물려받는다.
        require(row.actionId() == null ? row.status() != OfferStatus.OPEN || now.isBefore(row.expiresAt())
            : choice.reopening() && row.status() == OfferStatus.CHOSEN);
        require(revision == choice.revision() && now.isBefore(choice.expiresAt()));
        return new Locked(row, task, listing, choice, now);
    }


    private DelegatedSubtask lockTask(Long userId, Long conversationId, Long taskId) {
        var task = ownedTask(userId, conversationId, taskId);
        require(task.purchaseQuestionId() != null && (task.purchaseScope() == PurchaseScope.PREPARE || task.purchaseScope() == PurchaseScope.BUY)
            && task.currentExecutionId() != null);
        return task;
    }


    /** 그만둔 하위 작업도 잠근다. 이미 한 동의의 결과처럼 끝난 뒤에도 남길 기록에만 쓴다. */
    private DelegatedSubtask ownedTask(Long userId, Long conversationId, Long taskId) {
        require(conversationId != null && taskId != null);
        return findOwnedTask(userId, conversationId, taskId).orElseThrow(CheckoutDrafts::unavailable);
    }


    private Optional<DelegatedSubtask> findOwnedTask(Long userId, Long conversationId, Long taskId) {
        return conversations.findByIdForMessageWrite(conversationId).filter(c -> userId.equals(c.userId()) && c.deletedAt() == null)
            .flatMap(c -> tasks.lockForPurchase(taskId, userId)).filter(task -> conversationId.equals(task.conversationId()));
    }


    private boolean current(AgentExecution caller, DelegatedSubtask task) {
        if (!task.id().equals(caller.subtaskId()) || !task.currentExecutionId().equals(caller.id()) || !usesChoice(caller)) {
            return false;
        }
        return executions.findById(caller.treeRootId())
            .filter(root -> root.purchaseRegistered() && task.purchaseQuestionId().equals(root.questionMessageId())).isPresent();
    }


    private Listing validate(ProductOffer row, DelegatedSubtask task) {
        var caller = executions.findById(task.currentExecutionId()).orElseThrow(CheckoutDrafts::unavailable);
        require(current(caller, task) && origins.allowsOffer(row.userId(), row.originExecutionId(), row.conversationId(), caller.id()));
        var listing = cards.listing(row);
        require(task.id().equals(listing.subtaskId()) && task.workId().equals(listing.workId()) &&
            task.purchaseQuestionId().equals(listing.questionId()) && task.purchaseScope().name().equals(listing.scope()));
        require(row.bindingId() == null && listing.connectionId() == null && "browser".equals(row.connectorId()));
        return listing;
    }


    private static void require(boolean allowed) {
        if (!allowed) {
            throw CheckoutDrafts.unavailable();
        }
    }


    /** 안내에 쓸 단계만 읽는다. 결제할 수 있는지는 {@link #bind} 와 {@link #submitting} 이 잠금 안에서 다시 본다. */
    Optional<ChoiceProgress> progress(AgentExecution caller) {
        if (!usesChoice(caller)) {
            return Optional.empty();
        }
        var scope = caller.subtaskId() == null ? null : tasks.findById(caller.subtaskId()).map(DelegatedSubtask::purchaseScope).orElse(null);
        if (scope == null || scope == PurchaseScope.LOOKUP) {
            return Optional.of(scope == null ? ChoiceProgress.NOT_PURCHASE : ChoiceProgress.LOOKUP);
        }
        var rows = offers.findOfSubtask(caller.subtaskId());
        var last = rows.isEmpty() ? null : rows.getLast();
        if (last != null && last.lastChoice() && last.status() == OfferStatus.OPEN) {
            return Optional.of(ChoiceProgress.WAITING);
        }
        boolean prepare = scope == PurchaseScope.PREPARE;
        if (prepare && last != null && last.status() == OfferStatus.CHOSEN) {
            return Optional.of(ChoiceProgress.PREPARE);
        }
        if (last != null && last.lastChoice() && last.status() == OfferStatus.CHOSEN) {
            var choice = cards.read(last);
            if (last.actionId() == null || choice.reopening()) {
                if (ChoiceCards.priceDeclined(last, choice)) {
                    return Optional.of(ChoiceProgress.PRICE_DECLINED);
                }
                boolean approved = "BUY".equals(choice.intent()) && clock.instant().isBefore(choice.expiresAt())
                    && (choice.change() == null || !choice.change().pending()) && !choice.acceptedAfter(caller.startedAt());
                return Optional.of(approved ? ChoiceProgress.APPROVED : ChoiceProgress.WAITING);
            }
        }
        if (rows.stream().anyMatch(row -> row.actionId() != null)) {
            return Optional.of(last.status() == OfferStatus.RETRIED ? ChoiceProgress.RESELECT : ChoiceProgress.SUBMITTED);
        }
        var none = prepare ? ChoiceProgress.PREPARE_NO_CHOICE : ChoiceProgress.NO_CHOICE;
        // 새 카드는 앞 카드가 없거나 사람이 다시 찾기를 눌렀을 때만 받는다({@link #create})
        return Optional.of(last == null ? none : switch (last.status()) {
            case CANCELLED -> ChoiceProgress.CANCELLED;
            case EXPIRED, FOLDED -> ChoiceProgress.CLOSED;
            default -> none;
        });
    }


    /** 사람이 그 하위 작업의 마지막 카드에서 오른 금액을 거절한 때다. 때를 남기지 않은 카드면 지금까지 한 말을 모두 거둔 것으로 보게 지금을 준다. */
    Optional<Instant> priceDeclinedAt(Long subtaskId) {
        var rows = offers.findOfSubtask(subtaskId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getLast()).filter(row -> row.lastChoice() && row.status() == OfferStatus.CHOSEN)
            .map(cards::read).filter(choice -> ChoiceCards.priceDeclined(rows.getLast(), choice))
            .map(choice -> Objects.requireNonNullElseGet(choice.resumeAt(), clock::instant));
    }


    /** 실제로 배정된 화면을 처음 읽을 때만 탭을 정한다. 이전 조작의 이동 결과가 없으면 현재 탭으로 추측하지 않는다. */
    Optional<Bound> bind(AgentExecution caller, String tab, Instant since, String document, boolean initial) {
        if (caller.subtaskId() == null || tab == null || document == null || document.isBlank() || !usesChoice(caller)) {
            return Optional.empty();
        }
        var seat = browserSeats.assignedSeat(BrowserTurnKeys.browser(caller));
        if (seat.isEmpty()) {
            return Optional.empty();
        }
        int seatNo = seat.get().no();
        return new TransactionTemplate(transactions).execute(status -> {
            users.findByIdForUpdate(caller.userId()).orElseThrow(CheckoutDrafts::unavailable);
            var rows = offers.findOfSubtask(caller.subtaskId());
            if (rows.isEmpty()) {
                return Optional.empty();
            }
            var row = rows.getLast();
            if (!row.lastChoice() || row.bindingId() != null || row.status() != OfferStatus.CHOSEN) {
                return Optional.empty();
            }
            var choice = cards.read(row);
            if (row.actionId() != null && !choice.reopening() || !"BUY".equals(choice.intent()) || !clock.instant().isBefore(choice.expiresAt())
                || choice.change() != null && (choice.change().pending() || choice.change().declined())
                || choice.acceptedAfter(caller.startedAt())) {
                return Optional.empty();
            }
            var state = lock(caller.userId(), row.publicId(), choice.revision(), row.status());
            require(current(caller, state.task()));
            if (state.task().purchaseScope() != PurchaseScope.BUY) {
                return Optional.empty();
            }
            var previous = choice.tab();
            if (previous == null && !initial || previous != null && (previous.moving() || !previous.since().equals(since) || !previous.current().equals(tab)
                || boundSeat(previous) != seatNo)) {
                return Optional.empty();
            }
            var next = new LastChoice.Tab(since, previous == null ? tab : previous.first(), tab, document, false, seatNo);
            if (!next.equals(previous)) {
                cards.save(row, choice.withTab(next));
            }
            return Optional.of(new Bound(row.publicId(), choice.revision(), tab, since, document));
        });
    }


    private static int boundSeat(LastChoice.Tab tab) {
        // 자리 번호를 기록하기 전에 묶인 화면은 첫 자리였다
        return tab.seatNo() == null ? 1 : tab.seatNo();
    }


    private boolean inBoundSeat(AgentExecution caller, LastChoice.Tab tab) {
        return browserSeats.assignedSeat(BrowserTurnKeys.browser(caller)).map(BrowserSeat::no).filter(no -> no == boundSeat(tab)).isPresent();
    }


    void move(AgentExecution caller, Bound bound, String next) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            var state = lock(caller.userId(), bound.offerId(), bound.revision(), null);
            require(current(caller, state.task()) && state.row().bindingId() == null);
            var tab = state.choice().tab();
            require(tab != null && inBoundSeat(caller, tab) && tab.moving() == (next != null) && tab.since().equals(bound.since())
                && tab.current().equals(bound.tab()) && Objects.equals(tab.document(), bound.document()));
            cards.save(state.row(), state.choice().withTab(new LastChoice.Tab(tab.since(), tab.first(),
                next == null ? tab.current() : next, next == null ? tab.document() : null, next == null, boundSeat(tab))));
        });
    }


    /**
     * 상위 결제 기능이 여는 한 트랜잭션에서 카드와 금액을 검사하고 시도 기록까지 연결한다.
     *
     * @param handoffs 승인한 카드의 선택과 그 카드를 만든 때를 받아, 승인한 뒤 사람에게 넘긴 화면 때문에 보내면 안 되면 예외를 던진다.
     * 사용자 줄을 잠근 뒤에 부른다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ProductOffer> submitting(AgentExecution caller, Bound bound, Order order, BiConsumer<LastChoice, Instant> handoffs) {
        require(bound.offerId().equals(order.offerId()) && bound.revision() == order.revision());
        var state = lock(caller.userId(), bound.offerId(), bound.revision(), OfferStatus.CHOSEN);
        require(current(caller, state.task()) && state.row().bindingId() == null && state.task().purchaseScope() == PurchaseScope.BUY);
        var choice = state.choice();
        var tab = choice.tab();
        require(tab != null && inBoundSeat(caller, tab) && !tab.moving() && tab.since().equals(bound.since()) && tab.current().equals(bound.tab())
            && bound.document().equals(tab.document()));
        handoffs.accept(choice, state.row().createdAt());
        if (!choice.matchesConfiguration(state.listing(), order.quantity(), order.matchedOptions())) {
            throw new ConfigurationMismatch();
        }
        if (order.totalUnread() && choice.approvedShipping().isEmpty()) {
            throw new TotalRequired();
        }
        var compared = order.totalUnread() ? choice.compareItems(order.orderTotalKrw(), order.chargeKrw()) : choice.compare(new LastChoice.Price(order.orderTotalKrw(), order.chargeKrw()));
        if (compared != choice) {
            cards.save(state.row(), compared);
            if (compared.change().pending()) {
                return Optional.empty();
            }
        }
        if (compared.reopening()) {
            cards.save(state.row(), compared.consumed());
        }
        return Optional.of(state.row());
    }


    /**
     * 이 실행이 맡은 승인을 잠근다. 승인 기한은 보지 않는다. 기한이 지났어도 이미 들어간 주문은 남겨야 한다. 구매를 맡지 않은 하위 작업의 내역 보고도 이리로 오므로, 맡은 승인이
     * 없으면 예외 대신 빈 값이다. 예외가 나가면 부른 쪽 트랜잭션이 되돌려져 그 보고를 다른 결제 묶음에 줄 수 없다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ApprovedPurchase> approved(AgentExecution caller) {
        if (caller.subtaskId() == null || caller.conversationId() == null) {
            return Optional.empty();
        }
        if (users.findByIdForUpdate(caller.userId()).isEmpty()) {
            return Optional.empty();
        }
        var task = findOwnedTask(caller.userId(), caller.conversationId(), caller.subtaskId()).orElse(null);
        if (task == null || task.purchaseQuestionId() == null || task.currentExecutionId() == null || !current(caller, task)) {
            return Optional.empty();
        }
        var rows = offers.findOfSubtask(task.id());
        var row = rows.isEmpty() ? null : offers.findByPublicIdAndUserIdForUpdate(rows.getLast().publicId(), caller.userId()).orElse(null);
        if (row == null || !row.lastChoice() || row.status() != OfferStatus.CHOSEN) {
            return Optional.empty();
        }
        var choice = cards.read(row);
        if (!"BUY".equals(choice.intent()) || row.actionId() != null && !choice.reopening()) {
            return Optional.empty();
        }
        return Optional.of(new ApprovedPurchase(row, choice, order(row, choice)));
    }


    /** 사람이 그 카드에서 승인한 주문이다. */
    private Order order(ProductOffer row, LastChoice choice) {
        var listing = cards.listing(row);
        var item = choice.selection();
        var candidate = listing.candidate(item.candidateId());
        var options = choice.selectedOptions(listing);
        // 내린 금액으로 제출하려 했으면 그 금액으로 내역과 대조한다
        var price = choice.orderPrice(null);
        String card = choice.terms().cards().stream().filter(found -> found.id().equals(item.cardId())).findFirst().map(LastChoice.Card::label).orElse(null);
        return new Order(row.publicId(), choice.revision(), candidate.title(), candidate.store(), options, options,
            item.quantity(), item.pointsFor(price.orderTotalKrw()), card, choice.terms().destination(), price.orderTotalKrw(), price.chargeKrw(), null,
            choice.terms().orderTotalKrw() == null);
    }


    /** 결제 전 내역 확인을 적는다. {@link #approved} 로 잠근 트랜잭션에서 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void saveCheck(ApprovedPurchase approved, LastChoice.OrderCheck check) {
        cards.save(approved.row(), approved.choice().withOrderCheck(check));
    }


    /** 앞선 승인을 거둔다. 비서가 새 카드를 열어 다시 승인받는다. {@link #approved} 로 잠근 트랜잭션에서 부른다. 시작만 하고 끝나지 않은 내역 확인은 확인한 것으로 남기지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void withdraw(ApprovedPurchase approved) {
        withdraw(approved, "{}");
    }


    /**
     * 내역 확인의 결과를 비서에게 준 뒤 승인을 거둔다. 새로 승인하면 그 확인이 본 화면은 다시 확인하지 않는다.
     *
     * @param answered 넘겨받은 화면에서 결제했는지 사용자에게 묻고 답을 받았는가
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void withdrawChecked(ApprovedPurchase approved, boolean answered) {
        withdraw(approved, checked(approved.choice().orderCheck(), answered));
    }


    private void withdraw(ApprovedPurchase approved, String ended) {
        // 닫힌 카드는 봉인할 수 없어 화면에 알리는 저장을 먼저 한다
        cards.save(approved.row(), approved.choice());
        approved.row().retry(ended);
    }


    /** 읽은 주문이 이번 주문인지 가릴 수 없어 승인을 거둔 확인이다. 새 카드를 열었거나, 그 뒤에 시작한 확인에서 주문이 없는 것으로 정해졌으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<LastChoice.OrderCheck> doubtful(Long subtaskId) {
        return openDoubt(subtaskId).flatMap(this::doubt);
    }


    private Optional<ProductOffer> openDoubt(Long subtaskId) {
        var rows = subtaskId == null ? List.<ProductOffer>of() : offers.findOfSubtask(subtaskId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getLast())
            .filter(row -> doubt(row).isPresent() && note(row, ABSENT_LATER).isEmpty());
    }


    /**
     * 이번 주문인지 가리지 못해 거둔 카드의 물음을 푼다. 새 카드를 열 수 있게 된다. 풀어도 되는지는 답을 아는 {@code OrderDoubts} 가 정하고, 사용자 줄을 잠근 쪽에서 부른다.
     *
     * @param startedAt 주문이 없는 것으로 정해진 확인을 시작한 때
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settleDoubt(Long subtaskId, Instant startedAt) {
        openDoubt(subtaskId).ifPresent(row -> row.noteAfterRetry(noted(row, ABSENT_LATER, startedAt.toString())));
    }


    /** 이번 주문이라는 답과 그 뒤의 확인이 다르다고 남긴다. 물음은 풀지 않는다. {@link #settleDoubt} 와 같은 쪽에서 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void disputeDoubt(Long subtaskId, Long askId) {
        openDoubt(subtaskId).ifPresent(row -> row.noteAfterRetry(noted(row, DISPUTED, askId.toString())));
    }


    /** 이 일에서 이번 주문이라는 답과 그 뒤의 확인이 달랐던 확인의 번호와, 그렇게 답한 질문의 번호다. */
    @Transactional(readOnly = true)
    public Map<UUID, Long> disputes(Long subtaskId) {
        return offers.findOfSubtask(subtaskId).stream().filter(row -> doubt(row).isPresent() && note(row, DISPUTED).isPresent())
            .collect(Collectors.toMap(row -> doubt(row).orElseThrow().lookupId(), row -> Long.valueOf(note(row, DISPUTED).orElseThrow())));
    }


    /** 거둔 카드에 남은 값이다. 없으면 비어 있다. */
    private static Optional<String> note(ProductOffer row, String key) {
        return Optional.ofNullable(JsonMapper.shared().readTree(row.choice()).path(key).asString(null));
    }


    /** 거둔 카드의 JSON 에 값을 더한 글이다. */
    private static String noted(ProductOffer row, String key, String value) {
        return ((ObjectNode)JsonMapper.shared().readTree(row.choice())).put(key, value).toString();
    }


    /** 이번 주문인지 물은 구매에서 앞서 보낸 결제 묶음의 번호다. 보낸 결제가 없거나 묻지 않았으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Long> doubtfulPayment(Long subtaskId) {
        return doubtful(subtaskId).flatMap(check -> offers.findOfSubtask(subtaskId).stream().filter(row -> row.lastChoice() && row.actionId() != null)
            .map(ProductOffer::actionId).reduce((first, last) -> last));
    }


    /** 이번 주문인지 묻는 동안 기다릴 수 있는 때다. 승인을 거둔 카드의 기한이고, {@link #doubtful} 이 비어 있으면 이것도 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Instant> doubtfulUntil(Long subtaskId) {
        return openDoubt(subtaskId).map(row -> cards.read(row).expiresAt());
    }


    /** 이 일에서 이번 주문인지 가릴 수 없어 승인을 거둔 선택들이다. 앞선 것부터 준다. 그 뒤에 물음이 풀렸어도 사용자의 답은 남아 함께 준다. */
    @Transactional(readOnly = true)
    public List<LastChoice> doubts(Long subtaskId) {
        return offers.findOfSubtask(subtaskId).stream().filter(row -> doubt(row).isPresent()).map(cards::read).toList();
    }


    /** 물을 주문이 적혀 있지 않으면 사람이 고를 것이 없어 묻지 않는다. */
    private Optional<LastChoice.OrderCheck> doubt(ProductOffer row) {
        return row.lastChoice() && row.status() == OfferStatus.RETRIED
            ? Optional.ofNullable(cards.read(row).orderCheck()).filter(check -> check.maybeOrdered() && !check.asked().isEmpty()) : Optional.empty();
    }


    /** 그 하위 작업의 가장 새 후보 카드가 취소로 끝났는가. */
    @Transactional(readOnly = true)
    public boolean cancelled(Long subtaskId) {
        var rows = subtaskId == null ? List.<ProductOffer>of() : offers.findOfSubtask(subtaskId);
        return !rows.isEmpty() && rows.getLast().lastChoice() && rows.getLast().status() == OfferStatus.CANCELLED;
    }


    /** 결제를 보낸 카드에서 사람이 승인한 상품 이름과 회차다. 결제 넘기기 카드에 보인다. 예매가 아니거나 봉인을 풀지 못하면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<String> approvedShowtime(Long userId, UUID offerId) {
        try {
            return offers.findByPublicIdAndUserId(offerId, userId).filter(ProductOffer::lastChoice)
                .flatMap(row -> cards.read(row).picked(cards.listing(row)).namedShowtime());
        } catch (RuntimeException ex) {
            // 보이기만 하는 값이라 읽지 못해도 넘기기를 막지 않는다
            log.warn("보낸 결제의 회차를 읽지 못했다 offerId={} error={}", offerId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 그 카드가 {@code closedAt} 까지 같은 일에서 사용자가 닫은 결제를 알렸는가. 사용자 줄을 잠근 쪽에서 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean toldClosedPayment(Long userId, UUID id, Instant closedAt) {
        return offers.findByPublicIdAndUserIdForUpdate(id, userId).filter(row -> cards.listing(row).closedNote() != null && !row.createdAt().isBefore(closedAt)).isPresent();
    }


    /** 화면이 바뀌어 누르지 않았으면 같은 탭에서 새 개정으로 주문서를 다시 읽는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void prepareAgain(Long userId, UUID id, Long rootId, Instant now, boolean retry) {
        prepareOpened(userId, id, rootId, now, retry, null);
    }


    /**
     * 누른 뒤 주문서나 옵션 창만 열렸으면 그 화면에서 새 개정으로 이어 가게 한다.
     *
     * @param opened 열린 화면의 탭. 누르기 전의 탭 그대로면 null 이다
     * @return 새 개정
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long prepareOpened(Long userId, UUID id, Long rootId, Instant now, boolean retry, String opened) {
        var row = offers.findByPublicIdAndUserIdForUpdate(id, userId).orElseThrow(CheckoutDrafts::unavailable);
        require(row.lastChoice() && rootId.equals(row.actionId()) && row.status() == OfferStatus.CHOSEN);
        var choice = cards.read(row);
        if (!retry) {
            row.reopenAfterPaymentChanged(rootId);
        }
        var next = choice.prepareAgain(now, retry);
        var tab = next.tab();
        if (opened != null && tab != null && !opened.equals(tab.current())) {
            next = next.withTab(new LastChoice.Tab(tab.since(), tab.first(), opened, null, false, boundSeat(tab)));
        }
        cards.save(row, next);
        return next.revision();
    }


    /** 이 카드를 만든 때다. 앞선 결제는 이때까지의 것만 카드에 적혀 있다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Instant> createdAt(Long userId, UUID id) {
        return offers.findByPublicIdAndUserIdForUpdate(id, userId).map(ProductOffer::createdAt);
    }


    /** 이 카드의 지금 선택이다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<LastChoice> choice(Long userId, UUID id) {
        return offers.findByPublicIdAndUserIdForUpdate(id, userId).map(cards::read);
    }


    /** 사용자와 결제 묶음을 잠근 쪽에서만 다시 연다. 만료된 카드의 선택 자체를 재사용하지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recover(Long userId, UUID id, Long rootId, Instant now, Instant deadline, LastChoice.OrderCheck check) {
        var row = offers.findByPublicIdAndUserIdForUpdate(id, userId).orElseThrow(CheckoutDrafts::unavailable);
        require(row.lastChoice() && rootId.equals(row.actionId())
            && (row.status() == OfferStatus.CHOSEN || deadline == null && row.status() == OfferStatus.RETRIED));
        if (deadline == null) {
            if (row.status() == OfferStatus.CHOSEN) {
                row.retry(checked(check != null ? check : cards.read(row).orderCheck(), false));
            }
        } else {
            cards.save(row, cards.read(row).reopen(now, deadline, check));
        }
    }


    /** 인증이 만료돼 같은 선택으로 다시 준비하는 카드의 선택이다. 이미 제출에 썼거나 다시 고르게 한 카드면 빈 값이다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<LastChoice> reopened(Long userId, UUID id, Long rootId) {
        return offers.findByPublicIdAndUserIdForUpdate(id, userId)
            .filter(row -> row.lastChoice() && rootId.equals(row.actionId()) && row.status() == OfferStatus.CHOSEN)
            .map(cards::read).filter(LastChoice::reopening);
    }


    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeRetry(Long userId, UUID id, Long rootId) {
        var row = offers.findByPublicIdAndUserIdForUpdate(id, userId).orElseThrow(CheckoutDrafts::unavailable);
        require(rootId.equals(row.actionId()));
        var choice = cards.read(row);
        if (choice.reopening()) {
            cards.save(row, choice.consumed());
        }
    }


    /** 이전에 제출한 카드가 아니라 이번에 다시 받은 카드만 찾는다. */
    @Transactional(readOnly = true)
    public Optional<ProductOffer> freshSelection(Long subtaskId, Long rootId) {
        var rows = offers.findOfSubtask(subtaskId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        var latest = rows.getLast();
        return latest.lastChoice() && latest.actionId() == null && rows.stream().anyMatch(row -> rootId.equals(row.actionId()))
            ? Optional.of(latest) : Optional.empty();
    }


    /** 새 선택의 승인 뒤 시작한 주문 확인에 아직 판정이 없는가. */
    public boolean awaitingOrderReport(ProductOffer row) {
        if (row.status() != OfferStatus.CHOSEN) {
            return false;
        }
        var check = cards.read(row).orderCheck();
        return check != null && !check.absent() && !check.maybeOrdered();
    }


    /** 다시 받은 카드가 아직 살아 있는가. 열린 카드는 선택 기한을, 고른 카드는 봉인한 선택의 기한을 본다. */
    @Transactional(readOnly = true)
    public boolean freshSelectionLive(Long subtaskId, Long rootId, Instant now) {
        return freshSelection(subtaskId, rootId)
            .filter(row -> row.openAt(now) || row.awaitingCheckout() && now.isBefore(cards.read(row).expiresAt())).isPresent();
    }


    /** 다시 받은 카드를 사람이 보고 있는가. 조건을 읽거나 고른 대로 주문하는 것은 비서 차례라 세지 않는다. */
    @Transactional(readOnly = true)
    public boolean freshSelectionWithPerson(Long subtaskId, Long rootId, Instant now) {
        return freshSelectionLive(subtaskId, rootId, now) && freshSelection(subtaskId, rootId)
            .map(row -> ChoiceCards.stage(row, cards.read(row), now)).filter(stage -> stage != ChoiceStage.READING && stage != ChoiceStage.CHOSEN).isPresent();
    }


    /** 다시 받았지만 결제에 쓰지 않은 카드를 거둔다. 남겨 두면 주문 내역을 다시 확인한 비서가 새 카드를 열지 못한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseFreshSelection(Long subtaskId, Long rootId) {
        freshSelection(subtaskId, rootId)
            .filter(row -> row.status() == OfferStatus.OPEN || row.status() == OfferStatus.EXPIRED || row.status() == OfferStatus.CHOSEN)
            .ifPresent(cards::release);
    }


    /** 결제 묶음이 내역 확인으로 닫혔다. 카드를 읽지 못해도 결제를 닫는 일은 그대로 둔다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void paid(Long userId, UUID id) {
        var row = offers.findByPublicIdAndUserIdForUpdate(id, userId).orElse(null);
        if (row == null) {
            return;
        }
        try {
            reached(userId, cards.listing(row), cards.read(row), PurchaseStage.PAID);
        } catch (RuntimeException ex) {
            log.warn("paid purchase reach skipped kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 그 선택의 후보가 있는 사이트(등록 도메인)다. 카드가 없거나 열지 못하거나 등록 도메인을 정하지 못하면 빈 값이다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> site(Long userId, UUID id) {
        try {
            return offers.findByPublicIdAndUserIdForUpdate(id, userId)
                .flatMap(row -> LoginSites.urlSite(cards.listing(row).candidate(cards.read(row).selection().candidateId()).url()));
        } catch (RuntimeException ex) {
            log.warn("purchase site skipped kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 고른 후보의 사이트에 이른 단계를 남긴다. 등록 도메인을 정하지 못하면 남기지 않는다. */
    private void reached(Long userId, Listing listing, LastChoice choice, PurchaseStage stage) {
        LoginSites.urlSite(listing.candidate(choice.selection().candidateId()).url()).ifPresent(site -> reach.reach(userId, site, stage));
    }


    /** 이 일에서 지금 카드보다 앞서 사람이 고른 선택들이다. 승인의 기한이 지나 새로 승인받아도, 그 선택에서 넘긴 화면으로 이미 결제했을 수 있다. */
    @Transactional(readOnly = true)
    public List<EarlierChoice> earlierChoices(Long subtaskId) {
        var rows = lastChoices(subtaskId);
        return picked(rows.subList(0, Math.max(0, rows.size() - 1)));
    }


    /** 이 일에서 지금까지 사람이 고른 선택들이다. 새 카드를 아직 고르지 않았으면 모두 앞선 선택이다. */
    @Transactional(readOnly = true)
    public List<EarlierChoice> pickedChoices(Long subtaskId) {
        return picked(lastChoices(subtaskId));
    }


    private List<ProductOffer> lastChoices(Long subtaskId) {
        return subtaskId == null ? List.of() : offers.findOfSubtask(subtaskId).stream().filter(ProductOffer::lastChoice).toList();
    }


    private List<EarlierChoice> picked(List<ProductOffer> rows) {
        return rows.stream().flatMap(row -> {
            var choice = cards.read(row);
            if (choice.chosenAt() == null) {
                return Stream.empty();
            }
            var order = order(row, choice);
            var check = choice.orderCheck();
            // 다시 찾기로 끝난 카드가 아니면 이 칸이 비어 있다
            var ended = row.choice() == null ? null : JsonMapper.shared().readTree(row.choice()).path(CHECKED);
            return Stream.of(ended != null && ended.isObject()
                ? new EarlierChoice(choice, order, Instant.parse(ended.path("at").stringValue()), ended.has("orderTotalKrw") ? new LastChoice.Price(ended.path("orderTotalKrw").longValue(), ended.path("chargeKrw").longValue()) : null,
                    ended.path("answered").asBoolean(false), ended.path("absent").asBoolean(false))
                : check != null && check.absent() ? new EarlierChoice(choice, order, check.startedAt(), check.price(), false, true) : new EarlierChoice(choice, order, null, null, false, false));
        }).toList();
    }


    /** 카드를 끝내며 언제까지의 화면을 얼마로 확인했는지 남긴다. 금액을 모르고 확인했으면 금액만 비운다. 그 확인의 결과는 사용자에게 알렸다. 확인하지 않은 채 기한만 지난 카드에는 남기지 않아 앞에서 넘긴 화면을 잊지 않는다. */
    private static String checked(LastChoice.OrderCheck check, boolean answered) {
        if (check == null) {
            return "{}";
        }
        var ended = JsonMapper.shared().createObjectNode().put("at", check.startedAt().toString()).put("answered", answered).put("absent", check.absent());
        // 합계를 모르고 보낸 시도의 확인에는 금액이 없다
        if (check.price() != null) {
            ended.put("orderTotalKrw", check.price().orderTotalKrw()).put("chargeKrw", check.price().chargeKrw());
        }
        return JsonMapper.shared().createObjectNode().set(CHECKED, ended).toString();
    }


    /** 새로 고른 카드도 같은 하위 작업에서 이미 전송한 결제 묶음에 이어 붙인다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> previousPayment(AgentExecution caller) {
        return offers.findOfSubtask(caller.subtaskId()).stream()
            .filter(row -> row.lastChoice() && caller.userId().equals(row.userId()) && row.actionId() != null)
            .map(ProductOffer::actionId).reduce((first, last) -> last);
    }


    /** 사람이 {@code since} 보다 나중에 승인한 구매가 지금 이 탭을 맡고 있는가. 그 전이나 같은 때에 승인한 구매는 아니다. */
    @Transactional(readOnly = true)
    public boolean approvedSince(AgentExecution caller, String tab, Instant since) {
        if (caller.subtaskId() == null || since == null) {
            return false;
        }
        var rows = offers.findOfSubtask(caller.subtaskId());
        if (rows.isEmpty()) {
            return false;
        }
        var row = rows.getLast();
        if (!row.lastChoice() || !caller.userId().equals(row.userId()) || row.status() != OfferStatus.CHOSEN) {
            return false;
        }
        var choice = cards.read(row);
        return "BUY".equals(choice.intent()) && clock.instant().isBefore(choice.expiresAt()) && choice.approvedAt() != null
            && choice.approvedAt().isAfter(since) && choice.tab() != null && tab.equals(choice.tab().current());
    }


    private record Locked(ProductOffer row, DelegatedSubtask task, Listing listing, LastChoice choice, Instant now) {
    }
}
