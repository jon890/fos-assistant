package com.bifos.assistant.connector.payment.application.support;

import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.offer.domain.LastChoice.AskedOrder;
import com.bifos.assistant.connector.offer.domain.LastChoice.OrderCheck;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.ToldOther;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.dto.PickedDoubt;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.OrderDoubt;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 주문 내역의 주문이 이번 주문인지 사람에게 묻고 받은 답이다(docs/features/connectors/purchase-flow/design.md 의 「화면을 돌려받은 뒤의 내역 확인」). 사용자가 카드에서 고른
 * 답만 근거로 쓴다.
 */
@Component
@RequiredArgsConstructor
public class OrderDoubts {
    /** 앞서 고른 주문까지 찾다가 정하지 못했을 때 덧붙인다. 사용자에게 부탁할 확인도 같은 범위로 맞춘다. */
    public static final String EARLIER_UNCLEAR = "앞서 고른 주문도 함께 찾던 확인이라, 찾을 주문의 가게를 모두 열어 본 기록이 있어야 주문이 없다고 본다. "
        + "가게마다 site 를 적은 주문 줄이나, 그 가게의 내역이 비었다고 본 근거(emptyHistories 의 seenText, viewedRange, site)도 있어야 한다. "
        + "사용자에게 확인을 부탁할 때도 지금 고른 가게와 앞서 고른 가게의 주문 내역을 모두 봐 달라고 한다.";
    /** 이번 주문인지 묻는 방법이다. 번호를 넣은 질문에 사용자가 카드에서 고른 답만 서버가 근거로 쓴다. */
    private static final String ASK_DOUBT = "이번 주문이 맞는지 ask_user 로 한 번 묻는다. 그 질문의 orderCheckId 에 %s 를 넣고 options 와 reason 은 뺀다. 내역에서 읽은 주문과 선택지는 서버가 질문에 적는다. "
        + "답을 받기 전에는 purchase_candidates 로 새 카드를 열지 않는다. ";
    /** 답을 받은 뒤의 길이다. 곧바로 새 카드를 열면 이미 들어간 주문을 두 번 살 수 있어 사람에게 먼저 묻게 한다. */
    private static final String AFTER_DOUBT = "이번 주문이 있다고 골랐으면 이미 주문됐다고 알리고 결제 없이 이 구매를 끝낸다. "
        + "모두 다른 주문이라고 골랐으면 다시 묻지 않고 purchase_candidates 로 지금 가격과 조건의 새 카드를 열어 승인받는다. 모르겠다고 골랐으면 새 카드를 열지 않고, 확인하지 못했으니 주문 내역을 직접 봐 달라고 알린다. "
        + "선택지를 고르지 않고 글로 답했으면 새 카드를 열지 않고 같은 orderCheckId 로 한 번 더 물어 고르게 한다. ask_user 의 답은 결제 승인이 아니다.";
    /** 주문 줄을 읽었는데 이번 주문인지 가릴 수 없을 때의 글이다. */
    public static final String MAYBE_ORDERED = "주문 내역에 이번 주문인지 가릴 수 없는 줄이 있어 앞선 승인을 거뒀다. 결제하지 않는다. " + ASK_DOUBT + AFTER_DOUBT;
    /** 그 뒤 화면을 다시 읽거나 일을 이어 가는데 사용자가 아직 고르지 않았을 때의 글이다. */
    static final String MAYBE_ORDERED_NEXT = "주문 내역에 이번 주문인지 가릴 수 없는 줄이 있어 앞선 승인을 거뒀고, 사용자가 카드에서 고른 답이 아직 없다. 결제 단추를 누르거나 화면을 넘기지 않는다. " + ASK_DOUBT + AFTER_DOUBT;
    static final String DOUBT_OTHER = "사용자가 내역의 주문은 다른 주문이라고 골랐다. 다시 묻지 않고 purchase_candidates 로 지금 가격과 조건의 새 카드를 열어 승인받는다. 앞선 승인으로 결제하지 않는다.";
    static final String DOUBT_SAME = "사용자가 내역의 주문이 이번 주문이라고 골랐다. 새 카드를 열거나 결제하지 않고, 이미 주문됐다고 알리고 이 구매를 끝낸다.";
    static final String DOUBT_UNSURE = "사용자가 내역의 주문이 이번 주문인지 모르겠다고 골랐다. 새 카드를 열거나 결제하지 않고, 확인하지 못했으니 주문 내역을 직접 봐 달라고 알리고 끝낸다.";
    /** 이번 주문이라는 답과 그 뒤의 내역 확인이 다를 때의 글이다. 어느 쪽이 맞는지 서버가 정하지 않고 사용자에게 다시 묻게 한다. */
    private static final String DOUBT_DISPUTED = "사용자는 내역의 주문이 이번 주문이라고 골랐는데, 그 뒤에 새로 읽은 내역에서는 이번 주문을 찾지 못했다. 결제됐다거나 안 됐다고 말하지 않고, 새 카드를 열거나 결제하지 않는다. "
        + "답과 확인 결과가 다르다고 알리고 ask_user 로 한 번 더 묻는다. 그 질문의 why 에 둘이 다르다는 것을 적고, orderCheckId 에 %s 를 넣고 options 와 reason 은 뺀다. "
        + "다시 이번 주문이 있다고 고르면 이미 주문됐다고 알리고 끝낸다. 다른 답을 골라도 새 카드를 바로 열지 않는다.";
    /** 이번 주문이라고 했다가 다른 주문이라고 바꾼 뒤의 글이다. 바뀐 답만으로는 열지 않고 내역을 새로 확인하게 한다. */
    private static final String DOUBT_CHANGED = "사용자가 이번 주문이 있다고 했다가 모두 다른 주문이라고 바꿔 골랐다. 새 카드를 열거나 결제하지 않는다. 주문 내역을 새로 확인해 이번 주문이 없을 때만 이어 갈 수 있다. "
        + "할 일에 \"지금 하기\" 가 다시 보이면 눌러 달라고 알리고 끝낸다.";
    /** 모르겠다고 고른 구매의 결과를 사용자에게 전하는 비서가 읽는 사실이다. 맡은 에이전트의 짧은 보고에는 직접 확인해 달라는 말이 빠질 수 있다. */
    private static final String TOLD_UNSURE = "사용자가 내역의 주문이 이번 주문인지 모르겠다고 답했고, 그 뒤 새로 결제하지 않았다. 이번 주문이 이미 들어갔는지는 확인하지 못했다. "
        + "사용자가 그 사이트의 주문 내역을 직접 열어 이번 주문인지 확인해야 한다고 알린다.";
    /** 이번 주문이라고 고른 뒤 전하는 사실이다. 앞 결제가 결과 모름으로 닫혔을 때 그 결제의 글에 넣는다. 이미 주문했다는 사용자에게 다시 사라고 하면 두 번 산다. */
    private static final String TOLD_SAME = "사용자가 내역의 주문이 이번 주문이라고 답했고, 그 뒤 새로 결제하지 않았다. 결제 내역으로 확인한 것은 아니다. "
        + "이미 주문됐다고 알린다. 다시 사라고 권하거나 새 구매를 맡기지 않는다.";
    /** 질문에 적을 상품 이름의 길이다. 긴 이름 하나가 다른 주문을 밀어내지 않게 한다. */
    private static final int SHOWN_PRODUCT = 40;
    /** {@link #key} 의 꼴에서 주문 번호를 꺼낸다. 번호에 나누는 글자가 있어도 앞뒤 칸의 수로 가린다. */
    private static final Pattern KEY = Pattern.compile("[^|]*\\|(.*)\\|[^|]*\\|[^|]*\\|[^|]*");
    private static final DateTimeFormatter SHOWN_TIME = DateTimeFormatter.ofPattern("M월 d일 HH:mm", Locale.KOREA);
    private static final DateTimeFormatter SHOWN_DAY = DateTimeFormatter.ofPattern("M월 d일", Locale.KOREA);
    private final LastChoiceOffers offers;
    private final DelegatedAsks asks;
    private final ServiceTimeProperties serviceTime;


    /** 질문에 적을 주문을 붙인 확인이다. 질문 하나에 다 적지 못하면 그 사실을 남겨 새 승인 뒤에 내역을 다시 확인하게 한다. */
    public OrderCheck asked(OrderCheck check, List<PaymentOrderReport.Line> lines, boolean earlierUnread) {
        List<AskedOrder> asked = new ArrayList<>();
        for (var line : lines) {
            var next = new AskedOrder(key(line).orElse(null), shown(line));
            var orders = Stream.concat(asked.stream(), Stream.of(next)).map(AskedOrder::shown).toList();
            if (OrderDoubt.text(orders).length() > AskContent.MAX_TEXT) {
                break;
            }
            asked.add(next);
        }
        return check.doubtful(asked, asked.size() < lines.size(), earlierUnread);
    }


    /** 줄을 다시 알아볼 표식이다. 주문 번호가 보이지 않으면 비어 있어, 다시 보여도 새 줄로 본다. */
    public static Optional<String> key(PaymentOrderReport.Line line) {
        return line.orderKey() == null || line.orderKey().isBlank() ? Optional.empty() : Optional.of(String.join("|", String.valueOf(line.source()), line.orderKey().strip(), String.valueOf(line.amountKrw()), String.valueOf(line.orderedAt()), String.valueOf(line.orderedOn())));
    }


    /** 질문에 적는 한 줄이다. 사용자가 어느 주문인지 알아보게 상품과 금액, 때를 적는다. */
    private String shown(PaymentOrderReport.Line line) {
        String product = line.product() == null ? "" : line.product().strip().replaceAll("\\s+", " ");
        String when = line.orderedAt() != null ? SHOWN_TIME.format(line.orderedAt().atZone(serviceTime.zone())) : line.orderedOn() != null ? SHOWN_DAY.format(line.orderedOn()) : null;
        return Stream.of(product.isEmpty() ? "이름이 보이지 않는 주문" : product.length() > SHOWN_PRODUCT ? product.substring(0, SHOWN_PRODUCT) + "…" : product,
            line.amountKrw() == null ? null : String.format(Locale.KOREA, "%,d원", line.amountKrw()), when).filter(Objects::nonNull).collect(Collectors.joining(", "));
    }


    /** 이 일에서 사용자가 카드에서 다른 주문이라고 고른 줄인지 가린다. 표식이 같은 줄이 여럿이면 질문에 적은 줄 수만큼만 그렇다고 한다. 이번 주문이라고 했다가 바꾼 답은 세지 않아, 그 줄이 다시 보이면 다시 묻는다. 센 수를 기억하므로 보고 하나에 한 번만 쓴다. */
    public Predicate<PaymentOrderReport.Line> otherOrders(Long subtaskId) {
        Map<String, Integer> left = new HashMap<>();
        unchangedOthers(subtaskId).flatMap(check -> check.asked().stream()).map(AskedOrder::key).filter(Objects::nonNull).forEach(key -> left.merge(key, 1, Integer::sum));
        return line -> key(line).filter(key -> left.merge(key, -1, Integer::sum) >= 0).isPresent();
    }


    /** 사용자가 다른 주문이라고 고른 주문들이다. 결제를 보낸 뒤의 확인에 쓴다. 그렇게 고른 것이 없으면 비어 있다. */
    public Optional<ToldOther> toldOther(Long subtaskId) {
        return subtaskId == null ? Optional.empty() : told(otherChoices(subtaskId).map(LastChoice::orderCheck));
    }


    private static Optional<ToldOther> told(Stream<OrderCheck> checks) {
        List<AskedOrder> told = checks.flatMap(check -> check.asked().stream()).toList();
        Set<String> numbers = told.stream().map(AskedOrder::key).filter(Objects::nonNull).map(KEY::matcher).filter(Matcher::matches).map(found -> found.group(1))
            .collect(Collectors.toSet());
        return told.isEmpty() ? Optional.empty() : Optional.of(new ToldOther(numbers, told.stream().anyMatch(order -> order.key() == null)));
    }


    /** 사용자가 카드에서 다른 주문이라고 고른 선택들이다. 앞선 것부터 준다. */
    public Stream<LastChoice> otherChoices(Long subtaskId) {
        return offers.doubts(subtaskId).stream().filter(choice -> picked(subtaskId, choice.orderCheck(), OrderDoubt.Answer.OTHER));
    }


    /** 읽은 주문을 질문에 모두 적고 다른 주문이라는 답을 받아, 그 앞에 돌려받은 화면을 다시 확인하지 않아도 되는 확인을 시작한 때다. 이번 주문이라고 했다가 바꾼 답은 세지 않는다. */
    public List<Instant> answeredChecks(Long subtaskId) {
        return unchangedOthers(subtaskId).filter(check -> !check.partial() && !check.earlierUnread()).map(OrderCheck::startedAt).toList();
    }


    /**
     * 새 승인 뒤의 확인에서 이번 주문으로 찾은 줄이, 이번 주문이라고 했다가 다른 주문이라고 바꾼 그 주문일 수 있는가. 그러면 이미 주문됐다고 닫지 않고 다시 묻는다. 결제를 보낸 뒤의 확인과 같은
     * 기준({@link ToldOther#apartFrom})으로 가리고, 물은 주문은 답하기 전에 읽은 것이라 답한 때를 경계로 쓴다. 바꾼 답이 없으면 거짓이다.
     */
    public boolean maybeChangedOrder(Long subtaskId, PaymentOrderReport.Line line) {
        var changed = otherChoices(subtaskId).map(LastChoice::orderCheck).filter(check -> changed(subtaskId, check)).toList();
        return told(changed.stream()).filter(told -> !told.apartFrom(line, changed.stream()
            .flatMap(check -> asks.pickedDoubt(subtaskId, check.lookupId()).stream()).map(PickedDoubt::at).max(Instant::compareTo).orElseThrow())).isPresent();
    }


    /** 처음부터 다른 주문이라고 고른 확인들이다. 새 승인 뒤의 확인에는 이 답만 쓴다. */
    private Stream<OrderCheck> unchangedOthers(Long subtaskId) {
        var disputes = offers.disputes(subtaskId);
        return otherChoices(subtaskId).map(LastChoice::orderCheck).filter(check -> !disputes.containsKey(check.lookupId()));
    }


    private boolean picked(Long subtaskId, OrderCheck check, OrderDoubt.Answer answer) {
        return asks.pickedDoubt(subtaskId, check.lookupId()).filter(pick -> pick.answer() == answer).isPresent();
    }


    /**
     * 보낸 결제의 내역 확인에서 주문이 없는 것으로 정해졌다. 이번 주문인지 묻던 것이 있으면 풀어 새 카드를 열 수 있게 한다. 이번 주문이라고 답해 뒀으면 풀지 않고 다시 묻게 한다.
     * 내역이 늦게 뜨거나 다른 화면을 읽었을 수 있기 때문이다. 사용자 줄을 잠근 쪽에서 부른다.
     *
     * @param startedAt 그 확인을 시작한 때. 가리지 못한 확인보다 먼저 시작했으면 늦게 끝났어도 풀지 않는다
     */
    public void ordersAbsent(Long subtaskId, Instant startedAt) {
        var check = offers.doubtful(subtaskId).filter(found -> startedAt.isAfter(found.startedAt())).orElse(null);
        if (check == null) {
            return;
        }
        var pick = asks.pickedDoubt(subtaskId, check.lookupId()).orElse(null);
        if (pick != null && pick.answer() == OrderDoubt.Answer.SAME) {
            offers.disputeDoubt(subtaskId, pick.askId());
        } else if (pick == null || !offers.disputes(subtaskId).containsKey(check.lookupId()) || startedAt.isAfter(pick.at())) {
            offers.settleDoubt(subtaskId, startedAt);
        }
    }


    /** 이번 주문이라고 했다가 다른 주문이라고 바꾼 뒤에 시작한 확인인가. 바뀐 답으로 줄을 빼지 않고, 읽은 내역 전체에서 이번 주문이 없는지 본다. */
    public boolean recheckingChangedAnswer(Long subtaskId, Instant startedAt) {
        return offers.doubtful(subtaskId).filter(check -> changed(subtaskId, check)).flatMap(check -> asks.pickedDoubt(subtaskId, check.lookupId()))
            .filter(pick -> startedAt.isAfter(pick.at())).isPresent();
    }


    /** 첫 답이 없거나 답이 바뀌어 내역을 다시 확인해야 하면 재개한 할 일을 끝내지 않는다. */
    public boolean awaitsAnswerOrRecheck(Long subtaskId) {
        return offers.doubtful(subtaskId)
            .filter(check -> asks.pickedDoubt(subtaskId, check.lookupId()).isEmpty() || changed(subtaskId, check)).isPresent();
    }


    private boolean changed(Long subtaskId, OrderCheck check) {
        return offers.disputes(subtaskId).containsKey(check.lookupId()) && picked(subtaskId, check, OrderDoubt.Answer.OTHER);
    }


    /** 이번 주문이라는 답과 그 뒤의 확인이 달라 다시 물어야 하는데 아직 새 답이 없는가. */
    private boolean disputed(Long subtaskId, OrderCheck check, PickedDoubt pick) {
        return pick.askId().equals(offers.disputes(subtaskId).get(check.lookupId()));
    }


    /** 이번 주문인지 애매해 승인을 거둔 뒤 비서가 다음에 할 일이다. 새 카드를 열었거나 애매하지 않았으면 비어 있다. */
    public Optional<String> next(Long subtaskId) {
        return offers.doubtful(subtaskId).map(check -> next(subtaskId, check));
    }


    private String next(Long subtaskId, OrderCheck check) {
        return asks.pickedDoubt(subtaskId, check.lookupId()).map(pick -> switch (pick.answer()) {
            case OTHER -> changed(subtaskId, check) ? DOUBT_CHANGED : DOUBT_OTHER;
            case SAME -> disputed(subtaskId, check, pick) ? DOUBT_DISPUTED.formatted(check.lookupId()) : DOUBT_SAME;
            case UNSURE -> DOUBT_UNSURE;
        }).orElseGet(() -> MAYBE_ORDERED_NEXT.formatted(check.lookupId()) + (check.earlierUnread() ? "\n" + EARLIER_UNCLEAR : ""));
    }


    /** 사용자가 이번 주문이 있다거나 모르겠다고 골라 더 진행하지 않는 구매의 글이다. 다시 시켜도 할 일이 없다. */
    public Optional<String> ended(Long subtaskId) {
        return offers.doubtful(subtaskId).filter(check -> asks.pickedDoubt(subtaskId, check.lookupId()).isPresent() && !opens(subtaskId, check))
            .map(check -> next(subtaskId, check));
    }


    /** 결과를 전하는 답이 받을 사실이다. 모르겠다고 골라 끝난 구매가 아니면 비어 있다. */
    public Optional<String> told(Long subtaskId) {
        return offers.doubtful(subtaskId).filter(check -> picked(subtaskId, check, OrderDoubt.Answer.UNSURE)).map(check -> TOLD_UNSURE);
    }


    /** 이번 주문이라고 고른 사실이다. 그렇게 고르지 않았거나, 그 뒤의 확인과 달라 다시 물어야 하면 비어 있다. */
    public Optional<String> toldSame(Long subtaskId) {
        return offers.doubtful(subtaskId).filter(check -> asks.pickedDoubt(subtaskId, check.lookupId())
            .filter(pick -> pick.answer() == OrderDoubt.Answer.SAME && !disputed(subtaskId, check, pick)).isPresent()).map(check -> TOLD_SAME);
    }


    private boolean opens(Long subtaskId, OrderCheck check) {
        return picked(subtaskId, check, OrderDoubt.Answer.OTHER) && !changed(subtaskId, check);
    }


    /** 사용자가 카드에서 다른 주문이라고 골랐을 때만 새 카드를 연다. 이번 주문이라고 했다가 바꾼 답이나, 비서가 답을 읽어 다른 주문이라고 밝힌 것은 세지 않는다. */
    public Optional<String> refusal(Long subtaskId) {
        return offers.doubtful(subtaskId).filter(check -> !opens(subtaskId, check)).map(check -> "새 카드를 만들지 않았다. " + next(subtaskId, check));
    }
}
