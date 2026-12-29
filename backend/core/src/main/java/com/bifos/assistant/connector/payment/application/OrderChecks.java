package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.offer.application.dto.ApprovedPurchase;
import com.bifos.assistant.connector.offer.application.dto.EarlierChoice;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.offer.domain.LastChoice.OrderCheck;
import com.bifos.assistant.connector.payment.application.support.OriginStops;
import com.bifos.assistant.connector.payment.application.dto.HandedScreen;
import com.bifos.assistant.connector.payment.application.dto.PaymentOrderVerdict;
import com.bifos.assistant.connector.payment.domain.ChoicePayment.Attempt;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentKind;
import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import com.bifos.assistant.connector.payment.domain.PaymentSettlement;
import com.bifos.assistant.connector.payment.domain.PaymentSites;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.HandedAfterApproval;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.HandoffOpen;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.OrdersUnchecked;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.repository.DelegatedAskRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 구매를 맡긴 뒤 화면을 사람에게 넘겼다가 돌려받은 구매의 결제 전 내역 확인이다
 * (docs/features/connectors/purchase-flow/design.md 의 「화면을 돌려받은 뒤의 내역 확인」). 사람이 그 화면에서 이미 주문했을 수 있다.
 *
 * <p>주문이 있는지는 모델이 내역 화면을 읽고 판정 모델이 정한다. 여기서는 마지막으로 돌려받은 뒤에 시작한 확인 기록이 있는지만 본다. 대조와 판정은 결제 뒤 내역 확인의
 * {@link PaymentOrderMatch} 와 {@link PaymentOrderJudge} 를 그대로 쓴다. 아직 결제를 보내지 않았으므로 결제 묶음은 만들지 않고 확인 기록은 승인한 카드에 둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class OrderChecks {
    static final String NOT_ORDERED = "주문 내역에 이 주문이 없다. 주문서를 다시 읽고 앞선 승인 그대로 이어서 제출한다. 다시 승인받지 않는다.";
    /** 돌려받은 주문서 때문에 앞 승인으로는 제출하지 못하는 구매에서 내역에 주문이 없을 때의 글이다. */
    static final String HANDED_NOT_ORDERED = "주문 내역에 이 주문이 없다. 주문서를 사람에게 넘겼다가 돌려받아 앞선 승인으로는 제출하지 않는다. "
        + "넘겨받은 화면에서 결제했는지 아직 묻지 않았으면 ask_user 로 한 번 묻는다. 결제하지 않았고 이어서 산다고 답했을 때만 purchase_candidates 로 지금 가격과 조건의 새 카드를 열어 다시 승인받는다. "
        + "결제했다고 하면 새 카드를 열지 않고, 답하지 않았거나 모른다고 하면 확인하지 못했다고 알린다. ask_user 의 답은 결제 승인이 아니다.";
    /** 다시 준비하던 승인이라 이 구매에서 새 카드를 열 수 없을 때의 글이다. 열리지 않을 카드를 두고 사용자에게 묻지 않게 한다. */
    static final String HANDED_NOT_REOPENABLE = "주문 내역에 이 주문이 없다. 주문서를 사람에게 넘겼다가 돌려받아 앞선 승인으로는 제출하지 않고, 이 구매에서는 다시 승인받을 수도 없다. "
        + "결제하지 않고 이어서 살지 묻지 않는다. 사용자에게 주문 내역에 이 주문이 없었다고 알리고, 넘겨받은 화면에서 결제하지 않았고 계속 사려면 새로 부탁해 달라고 한다.";
    /** 사람이 앞 결제 화면을 보는 동안 새 카드를 청했을 때의 글이다. 앞 승인을 거두지 않고 내역 확인도 시작하지 않는다. */
    static final String SCREEN_IN_USE = "새 카드를 만들지 않았다. 사용자가 앞 결제 화면을 보고 있어 거기서 결제할 수 있다. 결제하지 않고 화면을 돌려받을 때까지 기다린다. "
        + "돌려받은 뒤 purchase_candidates 를 다시 부른다.";
    /** 그 구매에서 주문이 없다고 확인하지 못했을 때의 글이다. 앞 승인도 거두지 않아 새 카드가 열리지 않는다. */
    static final String HANDED_UNCLEAR = "넘겨받은 화면에서 주문이 들어갔는지 내역으로 확인하지 못했다. 결제하지 않고 새 카드를 열지 않는다. "
        + "사용자에게 주문 내역을 직접 확인해 달라고 하고, 이 구매를 이어 가려면 새로 부탁해야 한다고 알린다.";
    /** 내역을 읽지 못했고, 읽은 줄이 없거나 이번 주문과 분명히 다른 줄뿐이라 아직 정하지 못했을 때의 글이다. 다시 읽어 주문이 없는 것을 확인하면 새 카드를 열 수 있다. */
    static final String HANDED_UNREAD = "넘겨받은 화면에서 주문이 들어갔는지 아직 확인하지 못했다. 결제하지 않고 새 카드를 열지 않는다. "
        + "주문 내역을 한 번 다시 열어 읽고 같은 lookupId 로 payment_orders_report 에 보고한다. 그래도 읽지 못하면 되풀이하지 않고 "
        + "사용자에게 주문 내역을 직접 확인해 달라고 하고, 이 구매를 이어 가려면 새로 부탁해야 한다고 알린다.";
    /** 내역에는 없지만 돌려받은 뒤에 사용자가 답한 질문이 없을 때의 글이다. */
    static final String HANDED_NOT_ANSWERED = "새 카드를 만들지 않았다. 주문 내역에는 이 주문이 없지만, 넘겨받은 화면에서 결제했는지 사용자가 답한 기록이 없다. "
        + "ask_user 로 결제했는지 한 번 묻고, 결제하지 않았고 이어서 산다고 답했을 때만 purchase_candidates 를 다시 부른다. ask_user 의 답은 결제 승인이 아니다.";
    static final String ALREADY_ORDERED = "이 주문이 이미 들어가 있어 결제하지 않고 마무리했다. 사용자에게 이미 주문됐다고 알린다. 다시 결제하거나 구매하지 않는다.";
    /** 결제를 누르기 전의 확인이다. 결제 뒤 확인의 글을 쓰면 비서가 방금 결제를 보냈다고 전할 수 있어 따로 둔다. 다시 준비하는 구매에서는 앞서 보낸 결제가 있을 수 있어 그 사실까지 말하지 않는다. */
    static final String NOT_RULED_OUT = "화면을 처음 넘기기 하루 전부터의 내역에 금액이 같거나 금액을 읽지 못한 줄이 있어, 넘긴 동안 주문이 들어가지 않았다고 볼 수 없다. "
        + "이번 확인에서는 결제를 보내지 않았다. 주문이 들어갔다거나 들어가지 않았다고 단정하지 않고, 결제되지 않았다고 전하지 않는다.";
    static final String UNCLEAR = "화면을 넘긴 동안 주문이 들어갔는지 확인하지 못해 앞선 승인을 거뒀다. 결제하지 않는다. 사용자에게 주문 내역을 직접 확인해 달라고 알리고, "
        + "purchase_candidates 로 지금 가격과 조건의 새 카드를 열어 다시 승인받는다.";
    /** 주문 줄을 읽었는데 이번 주문인지 가릴 수 없을 때의 글이다. 곧바로 새 카드를 열면 이미 들어간 주문을 두 번 살 수 있어 사람에게 먼저 묻게 한다. */
    static final String MAYBE_ORDERED = "주문 내역에 이번 주문인지 가릴 수 없는 줄이 있어 앞선 승인을 거뒀다. 결제하지 않는다. 비슷한 주문의 상품과 금액, 시각을 보이고 이번 주문이 맞는지 ask_user 로 한 번 묻는다. "
        + "답을 받기 전에는 purchase_candidates 로 새 카드를 열지 않는다. 맞다고 하면 이미 주문됐다고 알리고 결제 없이 이 구매를 끝낸다. "
        + "다른 주문이라고 하면 다시 묻지 않고 purchase_candidates 로 지금 가격과 조건의 새 카드를 열어 승인받는다. 답하지 않았거나 모른다고 하면 새 카드를 열지 않고 확인하지 못했다고 알린다. "
        + "ask_user 의 답은 결제 승인이 아니다.";
    /** 그 뒤 화면을 다시 읽거나 일을 이어 갈 때의 글이다. 이미 답을 받았을 수 있어 두 번 묻지 않게 한다. */
    static final String MAYBE_ORDERED_NEXT = "주문 내역에 이번 주문인지 가릴 수 없는 줄이 있어 앞선 승인을 거뒀다. 결제 단추를 누르거나 화면을 넘기지 않는다. "
        + "아직 묻지 않았으면 비슷한 주문의 상품과 금액, 시각을 보이고 이번 주문이 맞는지 ask_user 로 한 번 묻고, 답을 받기 전에는 purchase_candidates 로 새 카드를 열지 않는다. "
        + "이미 물었으면 다시 묻지 않는다. 다른 주문이라고 답했을 때만 purchase_candidates 로 지금 가격과 조건의 새 카드를 열어 승인받는다. "
        + "맞다고 했으면 이미 주문됐다고 알리고, 답하지 않았거나 모른다고 했으면 확인하지 못했다고 알리고 결제 없이 끝낸다. ask_user 의 답은 결제 승인이 아니다.";
    /** 새로 승인하기 전에는 내역을 확인하게 하지 않으므로, 비서가 짐작해 말하지 않게 사실을 먼저 준다. */
    static final String UNKNOWN_PAYMENT = "앞서 사용자에게 넘긴 화면에서 이미 결제했을 수 있고 결과를 아직 모른다. 결제됐다거나 안 됐다고 말하지 않는다. "
        + "주문 내역에 없으면 아직 보이지 않는다고만 말한다.";
    /** 앞서 고른 가게나 상품이 지금과 다를 때만 확인을 시키는 글에 덧붙인다. 뒤에 그 주문들이 온다. */
    static final String EARLIER_TOO = "사용자가 앞서 다른 가게나 상품을 골랐고, 그때 넘긴 화면에서 주문했는지 아직 모른다. 아래 주문도 함께 찾는다. "
        + "지금 고른 가게와 아래 가게의 주문 내역을 각각 browser_page_open 으로 직접 열고, 읽은 줄을 모두 모아 한 번에 보고한다. 한 곳이라도 열지 못했으면 ordersReadable 을 false 로 둔다. "
        + "orders 의 줄마다 그 줄을 읽은 화면의 사이트 주소를 site 에 꼭 적는다. 줄이 없는 가게는 가게마다 emptyHistories 를 따로 적고 거기에도 site 를 적는다.";
    /** 찾은 주문이 지금 승인한 주문이 아니라 앞서 고른 주문일 때 덧붙인다. */
    static final String EARLIER_ORDERED = "찾은 주문은 지금 고른 것이 아니라 앞서 고른 것이다. 내역에서 읽은 가게와 상품을 알리고, 지금 고른 것이 주문됐다고 말하지 않는다.";
    /** 앞서 고른 주문까지 찾다가 주문은 찾았지만 어느 선택의 것인지 가리지 못했을 때 덧붙인다. */
    static final String EARLIER_OR_NOW = "찾은 주문이 지금 고른 것인지 앞서 고른 것인지는 확인하지 못했다. 내역에서 읽은 가게와 금액만 알리고, 어느 쪽을 고른 주문이라거나 승인한 금액보다 더 냈다고 말하지 않는다.";
    /** 앞서 고른 주문까지 찾다가 정하지 못했을 때 덧붙인다. 사용자에게 부탁할 확인도 같은 범위로 맞춘다. */
    static final String EARLIER_UNCLEAR = "앞서 고른 주문도 함께 찾던 확인이라, 찾을 주문의 가게를 모두 열어 본 기록이 있어야 주문이 없다고 본다. "
        + "가게마다 site 를 적은 주문 줄이나, 그 가게의 내역이 비었다고 본 근거(emptyHistories 의 seenText, viewedRange, site)도 있어야 한다. "
        + "사용자에게 확인을 부탁할 때도 지금 고른 가게와 앞서 고른 가게의 주문 내역을 모두 봐 달라고 한다.";
    static final String NOTHING_APPROVED = "이어 갈 승인이 없다. 결제하지 않고 지금 카드의 상태를 사용자에게 알린다.";
    /** 앞선 시도를 보낸 뒤 다시 준비하거나 다시 고르기를 기다리는 상태다. */
    static final Set<PaymentPhase> SENT_BEFORE = EnumSet.of(PaymentPhase.REOPENING, PaymentPhase.REAPPROVING);
    private final LastChoiceOffers offers;
    private final ConnectorActionRepository actions;
    private final PaymentFlows flows;
    private final PaymentOrderJudge judge;
    private final OriginStops stops;
    private final DelegatedAskRepository asks;
    private final ServiceTimeProperties serviceTime;
    private final PlatformTransactionManager transactions;
    private final Clock clock;


    /**
     * 내역에서 찾을 주문들이다.
     *
     * @param widened 지금 승인한 것과 가게, 상품, 옵션이나 수량이 다른 앞 선택을 더 찾는가. 그러면 찾을 주문의 사이트를 모두 열고 사이트마다 근거가 있을 때만 없다고 본다
     * @param different 찾을 주문 가운데 지금 승인한 것과 가게, 상품, 옵션이나 수량이 다른 것. 앞서 보내고 만료된 결제의 시도도 든다
     * @param others 지금과 가게나 상품이 다른 주문을 비서에게 알리는 줄들. 없으면 빈 글이고 비서가 받는 글이 그대로다
     */
    private record Sought(PaymentFlow flow, boolean widened, List<Attempt> different, String others) {
    }

    /**
     * 찾을 주문들과, 시도마다의 사이트와 이번 확인에서 연 사이트다.
     *
     * @param estimates 시도마다 사용자가 카드에서 보고 승인한 금액. 앞 선택을 더 찾지 않으면 비어 있고 판정에 주는 값이 그대로다
     */
    private record Target(Sought sought, PaymentSites sites, List<Optional<Long>> estimates) {

        /** 열지 않았거나, 주문 내역의 줄도 비었다고 본 근거도 없는 사이트가 있어 없다는 보고를 받을 수 없는가. */
        boolean unread(PaymentOrderReport report) {
            return sought.widened() && (!sites.allRead() || sites.several() && !report.ordersGrounded(sites.attempts()));
        }


        /**
         * 찾은 주문이 지금 고른 것인지 앞서 고른 것인지 말할 수 있는가. 찾을 주문이 모두 지금 고른 것과 같으면 가릴 것이 없다. 같은 사이트에 옵션이나 수량만 다른 시도가 있고 그 줄에
         * 그 값이 보이지 않으면 말할 수 없다. 내역 줄에는 판매처가 없으므로, 같은 사이트에 판매처만 다른 시도가 있어도 말할 수 없다.
         */
        boolean identified(PaymentOrderVerdict verdict, PaymentOrderReport.Line line) {
            if (sought.different().isEmpty()) {
                return true;
            }
            if (line == null || !sites.identified(verdict.matchedOrder(), verdict.matchedSite(), line.site(), !sought.others().isEmpty())) {
                return false;
            }
            var attempts = sought.flow().choice().attempts();
            int chosen = verdict.matchedOrder() - 1;
            return IntStream.range(0, attempts.size()).filter(index -> sites.attempts().get(index).equals(sites.attempts().get(chosen)))
                .noneMatch(index -> PaymentOrderMatch.hidesDifference(attempts.get(chosen), attempts.get(index), line));
        }


        /** 판정이 고른 주문이 지금 고른 것과 다르면 그 주문이다. */
        Optional<Attempt> earlier(Integer matchedOrder) {
            return Optional.ofNullable(matchedOrder).map(number -> sought.flow().choice().attempts().get(number - 1)).filter(sought.different()::contains);
        }
    }


    /**
     * 승인한 구매를 이어 가거나 제출하기 직전에 사용자 줄을 잠근 채 부른다. 승인과 넘기기의 기록만 본다.
     *
     * <p>누가 넘겼든 주문서를 마지막 승인보다 나중에 돌려받았으면 그 승인으로는 보내지 않는다. 사용자가 그만둔 결제가 아니면 카드를 만든 뒤에 돌려받은 것도 보내지 않는다. 구매를 맡긴 뒤 돌려받은 화면이 있으면 그 뒤에 시작한 확인 기록이 있어야 한다. 오른 금액의
     * 수락은 금액에 대한 승인일 뿐이라 그 앞에 돌려받은 화면도 센다.
     *
     * @param order 제출하려는 주문. 내역을 확인한 금액과 다르면 그 금액으로 다시 확인해야 한다. 제출 표시 없는 조작이면 null 이다
     */
    void require(AgentExecution caller, LastChoice choice, Instant cardCreatedAt, Order order) {
        var sheets = flows.sheets(caller.userId(), ChoiceSubmissions.scope(caller), choice);
        if (sheets.stream().anyMatch(sheet -> sheet.returnedAt() == null)) {
            throw new HandoffOpen();
        }
        if (sheets.stream().anyMatch(sheet -> sheet.mayHavePaid(choice, cardCreatedAt))) {
            throw new HandedAfterApproval();
        }
        var handed = handedSince(caller, choice, choice.orderPrice(price(order)));
        if (handed.stream().anyMatch(screen -> screen.returnedAt() == null)) {
            throw new HandoffOpen();
        }
        if (!handed.isEmpty() && (choice.orderCheck() == null || !choice.orderCheck().absentSince(lastReturn(handed)) || !choice.checkedAt(price(order)))) {
            throw new OrdersUnchecked(order);
        }
    }


    /**
     * 돌려받은 주문서 때문에 제출하지 못하는 승인을 거둔다. 제출을 막는 기준({@link #require})은 바꾸지 않고, 사람이 새로 승인할 길만 연다.
     *
     * <p>답이 결제하지 않았다는 뜻인지는 비서가 읽는다. 여기서는 마지막으로 돌려받은 뒤에 묻고 답한 질문이 있는지만 본다.
     *
     * @return 거두지 않은 까닭이다. 거뒀으면 비어 있다
     */
    Optional<String> withdrawHanded(AgentExecution caller) {
        // 화면을 보는지 묻기 전의 시각이어야, 그 사이에 연 화면이 이 확인보다 나중으로 남는다
        Instant now = clock.instant();
        var approved = offers.approved(caller).filter(found -> found.row().actionId() == null).orElse(null);
        if (approved == null || !sheetReturned(caller, approved)) {
            return Optional.of(LastChoiceOffers.ALREADY_APPROVED);
        }
        var screens = flows.handedScreens(caller.userId(), ChoiceSubmissions.scope(caller), approved.choice()).toList();
        Instant returned = lastReturn(screens);
        // 돌려받은 때를 모르면 그 뒤에 확인했는지도 알 수 없다
        if (screens.stream().anyMatch(screen -> screen.returnedAt() == null) || Instant.MAX.equals(returned)) {
            return Optional.of(LastChoiceOffers.ALREADY_APPROVED);
        }
        var check = approved.choice().orderCheck();
        if (check != null && check.maybeOrdered()) {
            return Optional.of(handedUnclear(check.earlierUnread()));
        }
        if (viewingEarlier(caller)) {
            return Optional.of(SCREEN_IN_USE);
        }
        if (check == null || !check.absentSince(returned)) {
            return Optional.of("새 카드를 만들지 않았다. 먼저 주문 내역을 확인한다.\n" + ask(caller, approved, null, now));
        }
        if (asks.findBySubtask(caller.subtaskId()).stream().noneMatch(ask -> ask.getAnsweredAt() != null && ask.getAskedAt().isAfter(returned))) {
            return Optional.of(HANDED_NOT_ANSWERED);
        }
        log.info("돌려받은 주문서의 승인을 거두고 새 카드를 연다 userId={} offerId={}", caller.userId(), approved.row().id());
        withdraw(caller, approved, true);
        return Optional.empty();
    }


    /** 돌려받은 주문서에서 사람이 이미 결제했을 수 있어 이 승인으로는 제출하지 못하는가. */
    private boolean sheetReturned(AgentExecution caller, ApprovedPurchase approved) {
        return flows.sheets(caller.userId(), ChoiceSubmissions.scope(caller), approved.choice()).stream()
            .anyMatch(sheet -> sheet.mayHavePaid(approved.choice(), approved.row().createdAt()));
    }


    private static LastChoice.Price price(Order order) {
        // 합계를 읽지 못한 주문은 승인한 금액으로 확인한다
        return order == null || order.totalUnread() ? null : new LastChoice.Price(order.orderTotalKrw(), order.chargeKrw());
    }


    /**
     * 비서에게 내역을 읽으라고 한다. 돌려받은 뒤 같은 금액으로 이미 시작한 확인이 있으면 같은 번호를 다시 준다.
     *
     * @throws HandoffOpen 사람이 앞 결제 화면을 보는 중이면. 확인을 시작하지 않는다
     */
    String request(AgentExecution caller, Order order) {
        return new TransactionTemplate(transactions).execute(status -> offers.approved(caller).map(approved -> {
            // 화면을 보는지 묻기 전의 시각이어야, 그 사이에 연 화면이 이 확인보다 나중으로 남는다
            Instant now = clock.instant();
            if (viewingEarlier(caller)) {
                throw new HandoffOpen();
            }
            return ask(caller, approved, order, now);
        }).orElse(NOTHING_APPROVED));
    }


    /** 새로 고르는 동안 사람이 앞 결제 화면을 지금 보고 있는가. */
    private boolean viewingEarlier(AgentExecution caller) {
        return offers.previousPayment(caller).flatMap(flows::viewedWhileChoosing).filter(screen -> screen.returnedAt() == null).isPresent();
    }


    /**
     * 확인을 시작하거나 이미 시작한 확인을 잇는다. 사람이 앞 결제 화면을 보지 않는 것을 부르는 쪽이 먼저 본다.
     *
     * @param now 화면을 보는지 묻기 전의 시각
     */
    private String ask(AgentExecution caller, ApprovedPurchase approved, Order order, Instant now) {
        var price = approved.choice().orderPrice(price(order));
        var handed = handedSince(caller, approved.choice(), price);
        var check = approved.choice().orderCheck();
        // 가리지 못한 구매는 다시 읽어도 정해지지 않는다. 사용자가 직접 확인하고 새로 부탁한다
        if (check != null && check.maybeOrdered()) {
            return handedUnclear(check.earlierUnread());
        }
        Instant returned = lastReturn(handed);
        if (check == null || check.absent() || !price.equals(check.price()) || returned != null && !check.startedAt().isAfter(returned)) {
            check = OrderCheck.of(UUID.randomUUID(), now, false, price);
            offers.saveCheck(approved, check);
        }
        var sought = sought(caller, approved, check);
        return "[결제 전 주문 확인] 승인한 뒤 화면을 사람에게 넘겼다가 돌려받았다. 사람이 거기서 이미 주문했을 수 있어 결제 단추를 누르지 않았다. "
            + "browser_page_open 으로 그 사이트의 주문이나 예매 내역을 직접 열어 읽는다. 이 구매를 처음 넘긴 시각은 " + sought.flow().orderSince().atZone(serviceTime.zone()).toOffsetDateTime()
            + " 이고, 그보다 하루 앞선 줄부터 지금까지의 줄은 이번 주문이 아니라고 생각해도 빼지 않고 적는다. " + PaymentContinuations.PERIOD_FIRST + "payment_orders_report 에 lookupId=" + check.lookupId() + " 와 ordersReadable, paymentsReadable, 둘 다 읽었는지 readable 을 적는다. "
            + "결제 내역은 읽지 않아도 되고 읽지 않았으면 paymentsReadable 은 false 다. 각 줄에 source, orderKey, product, options, quantity, orderedAt 이나 orderedOn, "
            + "status(주문이 성립했으면 CONFIRMED, 아니면 보이는 상태), amountKrw 와 amountKind(주문 합계 ORDER_TOTAL, 청구액 CHARGE)를 보이는 대로 적는다. "
            + "내역 화면을 열어 그보다 하루 앞선 때부터 지금까지 줄이 없는 것을 본 때만 orders 를 비우고, 열지 못했으면 ordersReadable 을 false 로 둔다. " + PaymentContinuations.EMPTY_GROUND + "결제와 주문 단추는 누르지 않는다." + (sought.others().isEmpty() ? "" : "\n" + EARLIER_TOO + "\n" + ExternalData.wrap(sought.others()));
    }


    /** @return 이 번호로 기다리는 결제 전 확인이 없으면 빈 값이다. 결제 뒤 내역 확인의 보고일 수 있다 */
    Optional<String> report(AgentExecution caller, UUID lookupId, PaymentOrderReport raw) {
        Instant receivedAt = clock.instant();
        // 이 확인은 주문 내역만 본다. 결제 내역을 읽지 못했다고 "없다" 를 버리지 않는다
        boolean readable = raw.ordersReadable() == null ? raw.readable() : raw.ordersReadable();
        var report = new PaymentOrderReport(readable, raw.orders(), readable, readable, raw.emptyHistories(), EnumSet.of(PaymentOrderReport.Source.ORDERS));
        var target = new TransactionTemplate(transactions).execute(status -> waiting(caller, lookupId).map(approved -> {
            var check = approved.choice().orderCheck();
            var sought = sought(caller, approved, check);
            return new Target(sought, flows.sites(caller.userId(), sought.flow().choice(), caller.subtaskId(), check.startedAt()),
                sought.widened() ? flows.estimates(caller.userId(), sought.flow().choice()) : List.of());
        })).orElse(null);
        if (target == null) {
            return Optional.empty();
        }
        var flow = target.sought().flow();
        var verdict = PaymentOrderMatch.settled(flow, List.of(), report).map(PaymentOrderVerdict::settled)
            .orElseGet(() -> judge.judge(caller.userId(), caller.id(), PaymentOrderMatch.expected(flow, List.of(), target.sites(), target.estimates(), serviceTime.zone()), report, serviceTime.zone()));
        var accepted = PaymentOrderMatch.accepted(flow, List.of(), report, verdict.result(), verdict.matchedLine(), verdict.matchedOrder(), receivedAt, serviceTime.zone());
        var result = accepted == PaymentOrderMatch.Result.NONE && target.unread(report) ? PaymentOrderMatch.Result.UNREADABLE : accepted;
        String unclearToo = target.sought().others().isEmpty() ? "" : "\n" + EARLIER_UNCLEAR;
        boolean earlierUnread = target.unread(report) && !target.sought().others().isEmpty();
        // 판정은 트랜잭션 밖에서 돈다. 다시 잠가 같은 확인을 아직 기다릴 때만 적는다(rule-68)
        return Optional.of(new TransactionTemplate(transactions).execute(status -> {
            if (verdict.unanswered() && stops.stopped(caller.id())) {
                return PaymentFlows.REPORT_STOPPED;
            }
            var approved = waiting(caller, lookupId).orElse(null);
            if (approved == null) {
                return PaymentFlows.REPORT_IGNORED;
            }
            log.info("결제 전 내역 확인 userId={} offerId={} result={}", caller.userId(), approved.row().id(), result);
            return switch (result) {
                case NONE -> {
                    // 확인을 시작한 때를 남긴다. 확인하는 사이나 그 뒤에 다시 넘겼으면 다음 제출이 새 확인을 요구한다
                    offers.saveCheck(approved, OrderCheck.of(lookupId, approved.choice().orderCheck().startedAt(), true, approved.choice().orderCheck().price()));
                    yield !sheetReturned(caller, approved) ? NOT_ORDERED : approved.row().actionId() == null ? HANDED_NOT_ORDERED : HANDED_NOT_REOPENABLE;
                }
                case FOUND -> {
                    var line = verdict.line(report);
                    boolean identified = target.identified(verdict, line);
                    var earlier = identified ? target.earlier(verdict.matchedOrder()) : Optional.<Attempt>empty();
                    var settlement = ordered(caller, approved, earlier.orElseGet(() -> ChoiceSubmissions.attempt(approved.order(), receivedAt)), line,
                        identified ? flows.approvedKrw(caller.userId(), flow, line, verdict.matchedOrder()) : null);
                    paid(caller, target, target.sites().paidAttempt(result, verdict.matchedOrder(), verdict.matchedSite()));
                    yield ALREADY_ORDERED + settlement.over() + (!identified ? "\n" + EARLIER_OR_NOW : earlier.isPresent() ? "\n" + EARLIER_ORDERED : "");
                }
                case PAYMENT_FOUND, AMBIGUOUS, UNREADABLE -> {
                    if (approved.row().actionId() == null && sheetReturned(caller, approved)) {
                        if (undecided(result, report, flow, serviceTime.zone())) {
                            doubtful(approved, earlierUnread);
                            yield handedUnclear(earlierUnread);
                        }
                        yield HANDED_UNREAD + unclearToo;
                    }
                    boolean maybeOrdered = result == PaymentOrderMatch.Result.AMBIGUOUS && seesOrders(report);
                    withdraw(caller, maybeOrdered ? doubtful(approved, earlierUnread) : approved, false);
                    String next = maybeOrdered ? earlierUnread ? MAYBE_ORDERED + unclearToo : MAYBE_ORDERED : UNCLEAR + unclearToo;
                    // 서버가 뒤집은 "없다" 의 까닭을 주면 비서가 주문되지 않았다고 전할 수 있다
                    yield result == PaymentOrderMatch.Result.UNREADABLE ? next : verdict.result() == PaymentOrderMatch.Result.NONE ? next + "\n" + NOT_RULED_OUT
                        : PaymentOrderMatch.twin(flow, List.of(), report, verdict.result(), verdict.matchedLine(), verdict.matchedOrder()) ? next + "\n" + PaymentFlows.REPORT_TWIN
                            : verdict.reason() == null || verdict.reason().isBlank() ? next
                                : next + "\n애매한 까닭(내역 판정의 글):\n" + ExternalData.wrap(verdict.reason());
                }
            };
        }));
    }


    /** 가리지 못해 묻게 한 뒤, 화면을 다시 읽거나 일을 이어 갈 때 주는 글이다. */
    static String askNext(OrderCheck check) {
        return check.earlierUnread() ? MAYBE_ORDERED_NEXT + "\n" + EARLIER_UNCLEAR : MAYBE_ORDERED_NEXT;
    }


    private static String handedUnclear(boolean earlierUnread) {
        return earlierUnread ? HANDED_UNCLEAR + "\n" + EARLIER_UNCLEAR : HANDED_UNCLEAR;
    }


    /** 이번 주문인지 가리지 못했다는 사실을 카드에 남긴다. 그 뒤에 화면을 다시 읽거나 다시 보고해도 바뀌지 않는다. */
    private ApprovedPurchase doubtful(ApprovedPurchase approved, boolean earlierUnread) {
        var marked = new ApprovedPurchase(approved.row(), approved.choice().withOrderCheck(approved.choice().orderCheck().doubtful(earlierUnread)), approved.order());
        offers.saveCheck(marked, marked.choice().orderCheck());
        return marked;
    }


    /**
     * 이번 주문일 수 있는 줄을 보고도 정하지 못했는가. 줄이 주문 내역이든 결제 내역이든 같다. 줄이 없으면 근거가 모자랄 뿐이라 다시 읽어 정할 수 있다.
     * 내역을 제대로 읽지 못했으면 이번 주문과 분명히 다른 줄만 있을 때도 다시 읽게 한다.
     *
     * @param result 주문이 있다거나 없다고 정하지 못한 결과
     * @param flow 대조할 주문들
     */
    static boolean undecided(PaymentOrderMatch.Result result, PaymentOrderReport report, PaymentFlow flow, ZoneId zone) {
        return switch (result) {
            case PAYMENT_FOUND -> true;
            case UNREADABLE -> PaymentOrderMatch.maybeThis(flow, report, zone);
            default -> !report.orders().isEmpty();
        };
    }


    /** 주문 내역을 읽었고 그 줄이 있는가. 결제 내역의 줄만 있으면 사람에게 보일 주문이 없다. */
    private static boolean seesOrders(PaymentOrderReport report) {
        return report.readable() && report.orders().stream().anyMatch(line -> line.source() == PaymentOrderReport.Source.ORDERS);
    }


    private Optional<ApprovedPurchase> waiting(AgentExecution caller, UUID lookupId) {
        return offers.approved(caller).filter(approved -> approved.choice().orderCheck() != null && !approved.choice().orderCheck().absent()
            && !approved.choice().orderCheck().maybeOrdered() && approved.choice().orderCheck().lookupId().equals(lookupId));
    }


    /**
     * 대조에만 쓰고 저장하지 않는다. 처음 넘긴 때부터의 주문을 이번 주문일 수 있다고 본다. 앞서 보낸 결제가 만료돼 다시 준비하거나 다시 고른 구매면 그 결제의 주문이 뒤늦게
     * 나타났을 수 있어, 앞선 시도와 그 묶음의 하한을 함께 본다. 사람은 승인한 금액으로도, 내린 금액으로도 직접 냈을 수 있어 그 금액들을 모두 이번 주문으로 본다.
     * 앞서 고른 카드에서 넘긴 화면을 아직 확인하지 않았으면 그 카드의 주문도 함께 찾는다. 다시 고른 구매에서는 앞서 보낸 결제의 주문도 빠짐없이 찾는다({@link #viewedOther}).
     */
    private Sought sought(AgentExecution caller, ApprovedPurchase approved, OrderCheck check) {
        var price = approved.choice().orderPrice(check.price());
        Instant since = firstHanded(handedSince(caller, approved.choice(), price), check);
        var attempts = new ArrayList<>(attempts(approved.order(), approved.choice(), since));
        var current = attempts.getFirst();
        boolean widened = viewedOther(caller, current);
        for (var each : uncheckedChoices(caller, approved.choice(), price)) {
            for (var next : attempts(each.order(), each.choice(), since)) {
                // 합계를 모르고 승인한 주문은 금액이 같아도 내역의 금액과 견주는 법이 달라 따로 찾는다
                if (attempts.stream().noneMatch(seen -> sameItem(caller, seen, next) && seen.totalUnread().equals(next.totalUnread())
                    && seen.orderTotalKrw() == next.orderTotalKrw() && seen.chargeKrw() == next.chargeKrw())) {
                    attempts.add(next);
                    widened |= !sameItem(caller, current, next);
                }
            }
        }
        var first = offers.previousPayment(caller).flatMap(flows::peek).map(PaymentRoot::flow)
            .filter(flow -> flow.kind() == PaymentKind.LAST_CHOICE && SENT_BEFORE.contains(flow.phase()))
            .map(flow -> flow.expecting(current)).orElseGet(() -> PaymentFlow.submitting(ChoiceSubmissions.scope(caller), current));
        var flow = attempts.stream().skip(1).reduce(first, PaymentFlow::expecting, (left, right) -> right);
        // 앞서 보낸 결제의 사이트도 열어야 없다고 보므로 찾을 주문 전체에서 고른다
        String others = !widened ? "" : flow.choice().attempts().stream().filter(attempt -> !sameProduct(caller, current, attempt))
            .map(attempt -> "- 가게: " + attempt.store() + ", 사이트: " + site(caller, attempt) + ", 상품: " + attempt.product()).distinct().collect(Collectors.joining("\n"));
        return new Sought(flow, widened, flow.choice().attempts().stream().filter(attempt -> !sameItem(caller, current, attempt)).toList(), others);
    }


    /**
     * 새로 고르는 동안 사람이 연 앞 결제 화면이, 지금 승인한 것과 다른 선택의 것인가. 보낸 시도의 상품 이름과 옵션은 비서가 주문서에서 읽은 글이라 카드와 표기가 다를 수 있다. 같은
     * 것을 다시 승인한 구매를 다르다고 보지 않게 그때 승인한 카드끼리 비교한다. 그 카드를 찾지 못하면 다르다고 본다.
     */
    private boolean viewedOther(AgentExecution caller, Attempt current) {
        return offers.previousPayment(caller).filter(rootId -> flows.viewedWhileChoosing(rootId).isPresent()).flatMap(flows::peek)
            .map(root -> root.flow().choice().current()).filter(sent -> !sent.offerId().equals(current.offerId()))
            .filter(sent -> offers.earlierChoices(caller.subtaskId()).stream().filter(each -> each.order().offerId().equals(sent.offerId()))
                .noneMatch(each -> sameItem(caller, current, ChoiceSubmissions.attempt(each.order(), sent.sentAt()))))
            .isPresent();
    }


    private static List<Attempt> attempts(Order order, LastChoice choice, Instant since) {
        return Stream.of(choice.price(), choice.current(), price(order)).filter(Objects::nonNull).distinct()
            .map(price -> ChoiceSubmissions.attempt(order, since).at(price.orderTotalKrw(), price.chargeKrw())).toList();
    }


    /** 가게와 상품이 같은가. 가게 이름이 같아도 사이트가 다르면 주문 내역이 달라 다른 가게로 본다. */
    private boolean sameProduct(AgentExecution caller, Attempt left, Attempt right) {
        return PaymentOrderMatch.sameProductStrict(left.store(), right.store()) && PaymentOrderMatch.sameProductStrict(left.product(), right.product())
            && site(caller, left).equals(site(caller, right));
    }


    private boolean sameItem(AgentExecution caller, Attempt left, Attempt right) {
        return sameProduct(caller, left, right) && left.quantity() == right.quantity()
            && left.options().stream().sorted().toList().equals(right.options().stream().sorted().toList());
    }


    private String site(AgentExecution caller, Attempt attempt) {
        return offers.site(caller.userId(), attempt.offerId()).orElse("모름");
    }


    /**
     * 찾은 주문을 구매 단계 기록의 실제 결제로 남긴다. 사람이 넘겨받은 화면에서 직접 냈어도 그 사이트에서 결제가 된다는 사실은 같다. 앞선 시도와 다른 사이트에서 다시 골라
     * 어느 사이트의 주문인지 가릴 수 없으면 남기지 않는다. 사지 않은 사이트에 남기면 처음 사는 사이트라는 안내가 영영 빠지기 때문이다({@link PaymentSites#paidAttempt}).
     */
    private void paid(AgentExecution caller, Target target, Optional<Integer> attempt) {
        attempt.ifPresentOrElse(index -> offers.paid(caller.userId(), target.sought().flow().choice().attempts().get(index).offerId()),
            () -> log.info("이미 들어간 주문의 사이트를 가릴 수 없어 구매 단계를 남기지 않는다 userId={}", caller.userId()));
    }


    /**
     * 이미 들어간 주문을 결제 묶음의 완료로 남긴다. 카드가 묶음에 붙어 그 승인으로 다시 제출할 수 없다.
     *
     * @param found 내역에서 찾은 주문. 앞서 고른 카드의 주문일 수 있다
     * @param approvedKrw 그 줄의 금액과 견줄, 찾은 주문을 승인한 금액. 모르면 null
     */
    private PaymentSettlement ordered(AgentExecution caller, ApprovedPurchase approved, Attempt found, PaymentOrderReport.Line line, Long approvedKrw) {
        Instant now = clock.instant();
        // 앞서 비서가 보낸 결제가 있으면 그 주문이 늦게 나타난 것일 수 있어 사람이 냈다고 정하지 않는다
        boolean submitted = approved.row().actionId() != null || reapproving(caller).isPresent();
        boolean byPerson = !submitted && line != null && line.orderedAt() != null
            && handedSince(caller, approved.choice(), approved.choice().orderPrice(null)).stream().anyMatch(screen -> screen.covers(line.orderedAt()));
        var settlement = new PaymentSettlement(byPerson ? PaymentSettlement.Payer.PERSON : PaymentSettlement.Payer.UNKNOWN, submitted,
            line == null ? null : line.amountKrw(), approvedKrw);
        var row = approved.row();
        Long rootId = row.actionId();
        if (rootId == null) {
            rootId = reapproving(caller).orElse(null);
            if (rootId == null) {
                var first = actions.saveAndFlush(ChoiceSubmissions.action(caller, "last-choice-ordered:" + row.publicId() + ":" + approved.choice().revision(),
                    approved.choice().tab() == null ? row.publicId().toString() : approved.choice().tab().current(), now));
                first.joinPayment(null);
                flows.seal(first, PaymentFlow.submitting(ChoiceSubmissions.scope(caller), found.sentAt(now)), now);
                rootId = first.id();
            }
            row.attach(rootId);
        }
        flows.closeFound(flows.lock(rootId).orElseThrow(), settlement, now);
        return settlement;
    }


    /** 앞서 보낸 결제가 만료돼 새 승인을 기다리는 묶음이다. 다시 고른 구매는 제출할 때 이 묶음에 붙는다. */
    private Optional<Long> reapproving(AgentExecution caller) {
        return offers.previousPayment(caller).filter(id -> flows.peek(id).filter(root -> root.flow().phase() == PaymentPhase.REAPPROVING).isPresent());
    }


    private void withdraw(AgentExecution caller, ApprovedPurchase approved, boolean answered) {
        var row = approved.row();
        Instant now = clock.instant();
        if (row.actionId() == null) {
            offers.withdrawChecked(approved, answered);
            // 다시 고르고 화면을 돌려받는 사이 기다림 시각이 오래됐다. 그대로 두면 새 카드를 열기 전에 시간 제한이 묶음을 닫아, 새로 승인해도 제출하지 못한다
            reapproving(caller).flatMap(flows::lock).ifPresent(root -> flows.seal(root.first(), root.flow().unpaid(false), now));
            return;
        }
        var locked = flows.lock(row.actionId()).orElseThrow();
        offers.recover(row.userId(), row.publicId(), row.actionId(), now, null, null);
        flows.seal(locked.first(), locked.flow().reapproving().unpaid(false), now);
    }


    /**
     * 구매를 맡긴 뒤에 넘겼거나, 그 전에 넘겼어도 맡긴 뒤에 돌려받은 화면이다. 주문서와 일반 카드를 함께 센다. 새로 고르는 동안 연 앞 결제의 화면은 새 카드를 언제 승인했든 센다. 승인을 다시 받았어도 앞 카드에서
     * 넘긴 화면을 기억한다.
     *
     * @param price 제출하거나 내역에서 찾을 금액
     */
    private List<HandedScreen> handedSince(AgentExecution caller, LastChoice choice, LastChoice.Price price) {
        var earlier = earlierChoices(caller, choice);
        var unchecked = earlier.stream().flatMap(each -> returnedSinceChosen(caller, each.choice())).filter(screen -> unchecked(earlier, screen, price));
        return Stream.of(returnedSinceChosen(caller, choice), unchecked, offers.previousPayment(caller).flatMap(flows::viewedWhileChoosing).stream())
            .flatMap(screens -> screens).distinct().toList();
    }


    /** 앞 카드에서 넘긴 화면은 그 뒤에 같은 금액으로 내역을 확인했거나, 결제했는지 사용자의 답을 받았을 때만 잊는다. */
    private static boolean unchecked(List<EarlierChoice> earlier, HandedScreen screen, LastChoice.Price price) {
        return earlier.stream().noneMatch(each -> each.checked(screen.returnedAt(), price));
    }


    /**
     * 앞서 고른 선택들이다. 내역에서 이번 주문인지 가리지 못해 묻게 했으면, 그 확인 뒤에 묻고 이번 선택 전에 답한 질문이 있는지 함께 본다. 다른 주문이라는 뜻인지는 비서가 읽고, 그렇게
     * 답했을 때만 새 카드를 연다({@link #withdrawHanded} 와 같다).
     */
    private List<EarlierChoice> earlierChoices(AgentExecution caller, LastChoice choice) {
        return offers.earlierChoices(caller.subtaskId()).stream().map(each -> each.maybeOrdered() && asks.findBySubtask(caller.subtaskId()).stream()
            .anyMatch(ask -> ask.getAnsweredAt() != null && ask.getAskedAt().isAfter(each.checkedAt()) && choice.chosenAt() != null && !ask.getAnsweredAt().isAfter(choice.chosenAt()))
                ? each.withAnswer() : each)
            .toList();
    }


    /** 앞서 고른 선택 가운데 그때 넘긴 화면을 아직 확인하지 않은 것이다. 뒤 카드를 고른 다음에 넘긴 화면은 뒤 카드의 것이라 앞 선택의 주문까지 찾게 하지 않는다. */
    private List<EarlierChoice> uncheckedChoices(AgentExecution caller, LastChoice choice, LastChoice.Price price) {
        var earlier = earlierChoices(caller, choice);
        return IntStream.range(0, earlier.size()).filter(index -> {
            var next = index + 1 < earlier.size() ? earlier.get(index + 1).choice() : choice;
            var ofNext = returnedSinceChosen(caller, next).filter(screen -> next.chosenAt() != null && screen.at().isAfter(next.chosenAt())).toList();
            return returnedSinceChosen(caller, earlier.get(index).choice()).anyMatch(screen -> !ofNext.contains(screen) && unchecked(earlier, screen, price));
        }).mapToObj(earlier::get).toList();
    }


    /** 새 카드를 고르기 전에, 앞서 고른 뒤 넘긴 화면에서 결제했는지 아직 모르면 비서에게 줄 사실이다. 그 뒤의 확인에서 주문이 없는 것으로 정해졌으면 비어 있다. 비서가 내역을 읽었거나 서버가 가리지 못한 것은 정해진 것이 아니다. */
    Optional<String> unknownPayment(Long userId, PaymentFlow.Scope scope) {
        var picked = offers.pickedChoices(scope.subtaskId());
        return picked.stream().flatMap(each -> returnedSinceChosen(userId, scope, each.choice()))
            .anyMatch(screen -> picked.stream().noneMatch(each -> each.ruledOut(screen.returnedAt()))) ? Optional.of(UNKNOWN_PAYMENT) : Optional.empty();
    }


    private Stream<HandedScreen> returnedSinceChosen(AgentExecution caller, LastChoice choice) {
        return returnedSinceChosen(caller.userId(), ChoiceSubmissions.scope(caller), choice);
    }


    private Stream<HandedScreen> returnedSinceChosen(Long userId, PaymentFlow.Scope scope, LastChoice choice) {
        return flows.handedScreens(userId, scope, choice)
            .filter(screen -> screen.returnedAt() == null || screen.returnedSince(choice.chosenAt()));
    }


    private static Instant lastReturn(List<HandedScreen> handed) {
        return handed.stream().map(HandedScreen::returnedAt).filter(Objects::nonNull).max(Instant::compareTo).orElse(null);
    }


    private static Instant firstHanded(List<HandedScreen> handed, OrderCheck check) {
        return handed.stream().map(HandedScreen::at).min(Instant::compareTo).orElse(check.startedAt());
    }
}
