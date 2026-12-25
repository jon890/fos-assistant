package com.bifos.assistant.proactive.check.suggest.application;

import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.application.dto.SuggestReceipt;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.proactive.check.application.port.SuggestBases;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.SuggestionBasis;
import com.bifos.assistant.proactive.check.domain.SuggestionBlock;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 비서 제안 실행의 마지막 답에서 남길 카드를 고른다(docs/features/agent/task-catalog/design.md 의 「제안 결과 받기(PR3)」). 저장은
 * {@link TaskSuggestResults} 가 한다.
 *
 * <p>받은 순서대로 검사와 그때의 숨김, 시작 제어를 통과한 카드 가운데 앞 {@link #KEPT_MAX} 장만 남긴다. 읽은 곳 기록은 대조하지 않는다. 로그 줄에는 카드
 * 순번과 번호 꼴({@code execution:<숫자>}, {@code memory:<숫자>})의 기록만 찍고 그 밖의 원소는 개수만 찍는다. 카드 글과 {@code readFrom} 은 로그에 넣지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class TaskSuggestReceiver {

    /** 하루에 보이는 제안의 최대 수다(스펙 DECISION9). */
    static final int KEPT_MAX = 5;
    /** 예약 카드의 근거 앞머리다. 뒤에 가장 오래된 부탁의 메시지 번호를 붙인다. 비서가 쓸 수 있는 근거 종류에는 없다. */
    private static final String REPEAT_BASIS = "repeat:";
    /** 로그에 찍을 수 있는 읽은 기록의 꼴이다. 번호라 사용자 글이 아니다. */
    private static final Pattern LOGGED_ID = Pattern.compile("(?:execution|memory):\\d{1,19}");

    private final SuggestBases bases;
    private final TaskSuggestResults results;


    /**
     * 마지막 답의 결과 블록을 읽어 남길 카드를 정하고 봉인해 적는다. 블록을 읽지 못하면 {@code INVALID_RESULT}, 남길 카드가 없으면 {@code NOTHING_NEW} 다.
     *
     * @throws IllegalStateException 근거 열쇠를 만들거나 봉인할 데이터 key 를 풀지 못할 때. 그 실행은 실패로 끝나 그날 다시 열 수 있다
     */
    SuggestReceipt receive(ProactiveCheck check, String output, SuggestContext context) {
        Set<String> categories = context.categories().stream().map(SuggestContext.Category::id).collect(Collectors.toSet());
        SuggestionBlock.Read read = SuggestionBlock.read(output, categories);
        if (read.invalid() != null) {
            log.warn("비서 제안 결과 블록을 읽지 못했다 checkId={} reason={} answerLength={}", check.id(), read.invalid(),
                output == null ? 0 : output.length());
            return new SuggestReceipt(CheckOutcome.INVALID_RESULT, read.invalid());
        }
        Set<String> closed = bases.closed(check.userId());
        Set<Long> closedAsks = read.cards().stream().allMatch(card -> card.asks().isEmpty()) ? Set.of() : closedAsks(check, closed);
        Map<String, Integer> dropped = new TreeMap<>(read.dropped());
        List<SuggestedCard> kept = new ArrayList<>();
        int skipped = 0;
        for (SuggestionBlock.Card card : read.cards()) {
            List<Long> asks = context.repeats().present() ? context.messageIds(card.asks()) : List.of();
            String rejected = card.asks().isEmpty() ? null : rejectedRepeat(asks, closedAsks, kept);
            if (rejected != null) {
                dropped.merge(rejected, 1, Integer::sum);
                continue;
            }
            String basis = asks.isEmpty() ? storedBasis(card.basis(), context) : REPEAT_BASIS + asks.getFirst();
            if (basis == null) {
                dropped.merge("ASK_UNKNOWN", 1, Integer::sum);
                continue;
            }
            String id = bases.key(check.userId(), basis);
            if (closed.contains(id)) {
                skipped++;
            } else if (kept.size() < KEPT_MAX) {
                kept.add(new SuggestedCard(id, card.title(), card.description(), card.evidence(), card.why(), card.offer(), card.goal(),
                    card.steps(), card.category(), basis, card.readIds(), card.readFrom(), asks));
            }
        }
        log.info("비서 제안을 받았다 checkId={} received={} kept={} closed={} dropped={} reads={} skipped={}", check.id(), read.cards().size(),
            kept.size(), skipped, SuggestionBlock.describe(dropped), reads(kept), ids(read.skipped()));
        if (kept.isEmpty()) {
            return new SuggestReceipt(CheckOutcome.NOTHING_NEW, null);
        }
        results.record(check, kept, read.skipped());
        return new SuggestReceipt(CheckOutcome.FINDINGS, null);
    }


    /** 저장하고 해시를 낼 근거다. 지난 부탁의 근거는 입력의 번호를 메시지 번호로 바꾸고, 입력에 없는 번호면 null 이다. */
    private static String storedBasis(String basis, SuggestContext context) {
        Optional<String> number = SuggestionBasis.askNumber(basis);
        return number.isEmpty() ? basis
            : context.messageIds(List.of(number.get())).stream().findFirst().map(SuggestionBasis::ofAsk).orElse(null);
    }


    /** 예약 카드를 버릴 까닭 분류다. 받으면 null 이다. 같은 부탁인지와 예약할 일인지는 다시 판정하지 않는다. */
    private static String rejectedRepeat(List<Long> asks, Set<Long> closedAsks, List<SuggestedCard> kept) {
        if (asks.size() < TaskSuggestResults.REPEAT_MIN) {
            return "ASKS";
        }
        if (!Collections.disjoint(asks, closedAsks)) {
            return "ASKS_CLOSED";
        }
        return kept.stream().anyMatch(SuggestedCard::repeat) ? "REPEAT_EXTRA" : null;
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
