package com.bifos.assistant.proactive.check.suggest.application;

import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.application.dto.SuggestReceipt;
import com.bifos.assistant.proactive.check.application.dto.SuggestReview;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.proactive.check.application.port.SuggestBases;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.SuggestionBasis;
import com.bifos.assistant.proactive.check.domain.SuggestionBlock;
import com.bifos.assistant.proactive.check.domain.SuggestionProblem;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.SuggestionDropReason;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 비서 제안 실행의 마지막 답에서 남길 카드를 고른다(docs/features/agent/task-catalog/design.md 의 「제안 결과 받기(PR3)」). 저장은
 * {@link TaskSuggestResults} 가 한다. 비서가 답하기 전에 보낸 초안도 같은 검사로 보고 받지 못할 까닭을 돌려준다.
 *
 * <p>받은 순서대로 검사와 그때의 숨김, 시작 제어를 통과한 카드 가운데 앞 {@link #KEPT_MAX} 장만 남긴다. 읽은 곳 기록은 대조하지 않는다. 로그 줄에는 카드
 * 순번과 번호 꼴({@code execution:<숫자>}, {@code memory:<숫자>})의 기록만 찍고 그 밖의 원소는 개수만 찍는다. 카드 글과 {@code readFrom} 은 로그에 넣지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskSuggestReceiver {

    /** 하루에 보이는 제안의 최대 수다(스펙 DECISION9). */
    static final int KEPT_MAX = 5;
    /** 예약 카드의 근거 앞머리다. 뒤에 가장 오래된 부탁의 메시지 번호를 붙인다. 비서가 쓸 수 있는 근거 종류에는 없다. */
    private static final String REPEAT_BASIS = "repeat:";
    /** 로그에 찍을 수 있는 읽은 기록의 꼴이다. 번호라 사용자 글이 아니다. */
    private static final Pattern LOGGED_ID = Pattern.compile("(?:execution|memory):\\d{1,19}");

    private final SuggestBases bases;
    private final TaskSuggestResults results;

    /** 도는 제안 실행의 입력 재료다. 비서가 답하기 전에 초안을 보내면 마지막 답과 같은 재료로 본다. */
    private final Map<Long, SuggestContext> running = new ConcurrentHashMap<>();


    /** 카드 하나의 판정이다. 받을 수 있으면 {@code problems} 가 비어 있고, 아니면 {@code card} 가 null 이다. */
    private record Verdict(SuggestedCard card, List<SuggestionProblem> problems) {

        static Verdict rejected(SuggestionDropReason reason, String field, String message) {
            return new Verdict(null, List.of(new SuggestionProblem(reason, field, message)));
        }


        /** 로그에 세는 까닭이다. 카드 하나를 한 번만 세려고 첫 까닭을 쓴다. */
        SuggestionDropReason reason() {
            return problems.getFirst().reason();
        }
    }


    /** 제안 실행의 입력을 만들 때 부른다. {@link #ended} 까지 초안을 받는다. */
    void started(ProactiveCheck check, SuggestContext context) {
        running.put(check.id(), context);
    }


    void ended(ProactiveCheck check) {
        running.remove(check.id());
    }


    /**
     * 비서가 마지막 답을 쓰기 전에 보낸 카드 초안을 마지막 답과 같은 검사로 본다. 아무것도 저장하지 않는다.
     *
     * @param cards 카드 배열의 JSON 글
     * @return 도는 제안 실행이 아니거나 배열을 읽지 못하면 비어 있다
     */
    public Optional<SuggestReview> review(ProactiveCheck check, String cards) {
        SuggestContext context = running.get(check.id());
        if (context == null) {
            return Optional.empty();
        }
        SuggestionBlock.Read read = read(SuggestionBlock.OPEN_TAG + cards + SuggestionBlock.CLOSE_TAG, context);
        if (read.invalid() != null) {
            return Optional.empty();
        }
        List<Verdict> verdicts = judge(check, read, context);
        log.info("비서 제안 초안을 검사했다 checkId={} received={} dropped={}", check.id(), verdicts.size(), describe(verdicts));
        return Optional.of(new SuggestReview(verdicts.stream().map(Verdict::problems).toList()));
    }


    /**
     * 마지막 답의 결과 블록을 읽어 남길 카드를 정하고 봉인해 적는다. 블록을 읽지 못했거나 검사가 카드를 버려 남은 것이 없으면 {@code INVALID_RESULT} 이고, 비서가 고른 것이
     * 없거나 이미 숨기거나 시작한 것뿐이면 {@code NOTHING_NEW} 다.
     *
     * @throws IllegalStateException 근거 열쇠를 만들거나 봉인할 데이터 key 를 풀지 못할 때. 그 실행은 실패로 끝나 그날 다시 열 수 있다
     */
    SuggestReceipt receive(ProactiveCheck check, String output, SuggestContext context) {
        SuggestionBlock.Read read = read(output, context);
        if (read.invalid() != null) {
            log.warn("비서 제안 결과 블록을 읽지 못했다 checkId={} reason={} answerLength={}", check.id(), read.invalid(),
                output == null ? 0 : output.length());
            return new SuggestReceipt(CheckOutcome.INVALID_RESULT, read.invalid());
        }
        List<Verdict> verdicts = judge(check, read, context);
        List<SuggestedCard> kept = verdicts.stream().map(Verdict::card).filter(Objects::nonNull).limit(KEPT_MAX).toList();
        log.info("비서 제안을 받았다 checkId={} received={} kept={} dropped={} reads={} skipped={}", check.id(), verdicts.size(), kept.size(),
            describe(verdicts), reads(kept), ids(read.skipped()));
        if (kept.isEmpty()) {
            return verdicts.stream().allMatch(verdict -> verdict.reason().closed())
                ? new SuggestReceipt(CheckOutcome.NOTHING_NEW, null)
                : new SuggestReceipt(CheckOutcome.INVALID_RESULT, CheckInvalidReason.ALL_DROPPED);
        }
        results.record(check, kept, read.skipped());
        return new SuggestReceipt(CheckOutcome.FINDINGS, null);
    }


    private static SuggestionBlock.Read read(String output, SuggestContext context) {
        return SuggestionBlock.read(output, context.categories().stream().map(SuggestContext.Category::id).collect(Collectors.toSet()));
    }


    /** 카드마다 받을지 정한다. 초안과 마지막 답이 함께 쓴다. */
    private List<Verdict> judge(ProactiveCheck check, SuggestionBlock.Read read, SuggestContext context) {
        Set<String> closed = bases.closed(check.userId());
        Set<Long> closedAsks = read.cards().stream().allMatch(card -> card.asks().isEmpty()) ? Set.of() : closedAsks(check, closed);
        List<Verdict> verdicts = new ArrayList<>();
        boolean repeated = false;
        for (SuggestionBlock.Checked checked : read.checked()) {
            Verdict verdict = checked.card() == null ? new Verdict(null, checked.problems())
                : judge(check, checked.card(), context, closed, closedAsks, repeated);
            repeated |= verdict.card() != null && verdict.card().repeat();
            verdicts.add(verdict);
        }
        return verdicts;
    }


    private Verdict judge(ProactiveCheck check, SuggestionBlock.Card card, SuggestContext context, Set<String> closed, Set<Long> closedAsks,
        boolean repeated) {
        List<Long> asks = context.repeats().present() ? context.messageIds(card.asks()) : List.of();
        if (!card.asks().isEmpty()) {
            Verdict rejected = rejectedRepeat(asks, context.repeats().present(), closedAsks, repeated);
            if (rejected != null) {
                return rejected;
            }
        }
        String basis = asks.isEmpty() ? storedBasis(card.basis(), context) : REPEAT_BASIS + asks.getFirst();
        if (basis == null) {
            return Verdict.rejected(SuggestionDropReason.ASK_UNKNOWN, "basis", "입력의 「지난 부탁」에 없는 번호다.");
        }
        String id = bases.key(check.userId(), basis);
        if (closed.contains(id)) {
            return Verdict.rejected(SuggestionDropReason.CLOSED, "basis", "사용자가 이미 숨기거나 시작한 제안의 근거다. 이 카드는 뺀다.");
        }
        return new Verdict(new SuggestedCard(id, card.title(), card.description(), card.evidence(), card.why(), card.offer(), card.goal(),
            card.steps(), card.category(), basis, card.readIds(), card.readFrom(), asks), List.of());
    }


    /** 받지 못한 까닭과 수를 이름 차례로 이은 로그 한 줄이다. 카드 글은 없다. */
    private static String describe(List<Verdict> verdicts) {
        return verdicts.stream().filter(verdict -> verdict.card() == null)
            .collect(Collectors.groupingBy(verdict -> verdict.reason().name(), TreeMap::new, Collectors.counting()))
            .entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue()).collect(Collectors.joining(","));
    }


    /** 저장하고 해시를 낼 근거다. 지난 부탁의 근거는 입력의 번호를 메시지 번호로 바꾸고, 입력에 없는 번호면 null 이다. */
    private static String storedBasis(String basis, SuggestContext context) {
        Optional<String> number = SuggestionBasis.askNumber(basis);
        return number.isEmpty() ? basis
            : context.messageIds(List.of(number.get())).stream().findFirst().map(SuggestionBasis::ofAsk).orElse(null);
    }


    /** 예약 카드를 받지 않을 까닭이다. 받으면 null 이다. 같은 부탁인지와 예약할 일인지는 다시 판정하지 않는다. */
    private static Verdict rejectedRepeat(List<Long> asks, boolean present, Set<Long> closedAsks, boolean repeated) {
        if (asks.size() < TaskSuggestResults.REPEAT_MIN) {
            return Verdict.rejected(SuggestionDropReason.ASKS, "asks", present
                ? "입력의 「지난 부탁」에 있는 서로 다른 번호가 " + asks.size() + "개다. " + TaskSuggestResults.REPEAT_MIN + "개 이상이어야 한다."
                : "이번 실행은 예약 카드를 받지 않는다. 이 카드는 뺀다.");
        }
        if (!Collections.disjoint(asks, closedAsks)) {
            return Verdict.rejected(SuggestionDropReason.ASKS_CLOSED, "asks", "사용자가 이미 숨기거나 시작한 예약 제안의 부탁이다. 이 카드는 뺀다.");
        }
        return repeated ? Verdict.rejected(SuggestionDropReason.REPEAT_EXTRA, "asks", "예약 카드는 하나만 받는다. 이 카드는 뺀다.") : null;
    }


    /** 지금 숨김이나 시작으로 닫힌 예약 카드가 댄 부탁의 메시지 번호다. 그 부탁을 다시 댄 카드는 같은 제안이다. */
    private Set<Long> closedAsks(ProactiveCheck check, Set<String> closed) {
        return results.since(check.userId(), check.startedAt().minus(TaskSuggestResults.REPEAT_LOOKBACK)).stream()
            .flatMap(row -> results.cardsOf(row).stream())
            .filter(card -> closed.contains(card.id()))
            .flatMap(card -> card.asks().stream())
            .collect(Collectors.toSet());
    }


    /** 카드마다 저장한 순번과 읽은 기록이다. 예: {@code 0:[execution:41,memory:7];1:[memory:9]}. 번호 꼴이 아닌 원소는 {@code +N} 으로 센다. */
    static String reads(List<SuggestedCard> kept) {
        return IntStream.range(0, kept.size()).mapToObj(index -> index + ":" + ids(kept.get(index).readIds())).collect(Collectors.joining(";"));
    }


    /** 번호 꼴의 원소만 찍고 나머지는 개수만 찍는다. 예: {@code [execution:41,+1]}. 모델 판단을 대조하는 것이 아니라 로그 출력의 필터다. */
    static String ids(List<String> values) {
        List<String> shown = new ArrayList<>();
        int hidden = 0;
        for (String value : values) {
            if (LOGGED_ID.matcher(value).matches()) {
                shown.add(value);
            } else {
                hidden++;
            }
        }
        if (hidden > 0) {
            shown.add("+" + hidden);
        }
        return "[" + String.join(",", shown) + "]";
    }
}
