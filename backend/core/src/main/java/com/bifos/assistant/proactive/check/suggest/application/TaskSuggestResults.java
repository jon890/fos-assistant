package com.bifos.assistant.proactive.check.suggest.application;

import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.application.dto.SuggestReceipt;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.proactive.check.application.port.SuggestBases;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.SuggestionBlock;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비서 제안 실행(계기 {@code TASK_SUGGEST})의 결과를 받아 그 살펴보기 줄의 봉인 칸에 두고, 그 칸을 다시 읽는다(docs/features/agent/task-catalog/design.md 의
 * 「제안 결과 받기(PR3)」, 「근거를 보이는 제안(PR5, PR6)」 의 저장). 입력 글도 여기서 만든다.
 *
 * <p>칸은 버전 2({@code {"version":2,"cards":[...],"skipped":[...]}})로 적고 버전 1 과 2 를 모두 읽는다. 읽은 곳 기록은 대조하지 않는다. 로그 줄에는 카드
 * 순번과 번호 꼴({@code execution:<숫자>}, {@code memory:<숫자>})의 기록만 찍고 그 밖의 원소는 개수만 찍는다. 카드 글과 {@code readFrom} 은 로그에 넣지 않는다.
 *
 * <p>받은 순서대로 검사와 그때의 숨김, 시작 제어를 통과한 카드 가운데 앞 {@link #KEPT_MAX} 장만 남긴다. 결과를 적는 끝 처리보다 먼저 적어 {@code FINDINGS}
 * 인데 카드가 없는 순간이 없게 한다. 칸은 비어 있을 때만 한 번 적는다(rule-68). 봉인의 AAD 는
 * {@code proactive_check:<id>:result:user:<user_id>} 다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskSuggestResults {

    /** 하루에 보이는 제안의 최대 수다(스펙 DECISION9). */
    public static final int KEPT_MAX = 5;
    static final int VERSION = 2;
    static final String OPENING = "맡길 일 제안 고르기를 시작한다. Control Plane 지시대로 새로 맡길 만한 일을 고른다.";
    /** 입력에 넣는 구역마다의 최대 줄 수다. */
    static final int SECTION_MAX = 30;
    /** 이미 맡긴 일의 갈래와 최근 끝난 일의 줄 상한이다. 넘치면 구역 끝에 「일부 읽지 못함」 을 적는다. */
    public static final int TITLES_MAX = 200;
    /** 읽지 못한 구역에 쓰는 글이다. 지시가 이 글로 없는 것과 나눈다. */
    static final String UNREAD = "읽지 못함";
    /** 같은 부탁이 이만큼 되풀이돼야 예약 카드를 받는다(docs/features/proactive/repeat-schedule/spec.md 의 DECISION1). */
    public static final int REPEAT_MIN = 3;
    /** 닫힌 예약 카드를 찾는 기간이다. 카드는 나온 날에만 숨길 수 있어 쉬는 30일에 하루를 더한다. */
    public static final Duration REPEAT_LOOKBACK = Duration.ofDays(31);
    /** 예약 카드의 근거 앞머리다. 뒤에 가장 오래된 부탁의 메시지 번호를 붙인다. 비서가 쓸 수 있는 근거 종류에는 없다. */
    private static final String REPEAT_BASIS = "repeat:";
    private static final DateTimeFormatter ASKED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd E HH:mm", Locale.KOREAN);

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 로그에 찍을 수 있는 읽은 기록의 꼴이다. 번호라 사용자 글이 아니다. */
    private static final Pattern LOGGED_ID = Pattern.compile("(?:execution|memory):\\d{1,19}");

    private final ProactiveCheckRepository checks;
    private final TextCipher cipher;
    private final SuggestBases bases;
    private final TransactionTemplate transactions;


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
        String plain = write(kept, read.skipped());
        Optional<SealedText> sealed = cipher.seal(check.userId(), aad(check), plain);
        transactions.executeWithoutResult(status -> checks.recordResult(
            check.id(), sealed.map(SealedText::content).orElse(plain), sealed.map(SealedText::keyId).orElse(null)));
        return new SuggestReceipt(CheckOutcome.FINDINGS, null);
    }


    /** 저장하고 해시를 낼 근거다. 지난 부탁의 근거는 입력의 번호를 메시지 번호로 바꾸고, 입력에 없는 번호면 null 이다. */
    private static String storedBasis(String basis, SuggestContext context) {
        Optional<String> number = SuggestionBlock.askNumber(basis);
        return number.isEmpty() ? basis
            : context.messageIds(List.of(number.get())).stream().findFirst().map(SuggestionBlock::askBasis).orElse(null);
    }


    /** 예약 카드를 버릴 까닭 분류다. 받으면 null 이다. 같은 부탁인지와 예약할 일인지는 다시 판정하지 않는다. */
    private static String rejectedRepeat(List<Long> asks, Set<Long> closedAsks, List<SuggestedCard> kept) {
        if (asks.size() < REPEAT_MIN) {
            return "ASKS";
        }
        if (!Collections.disjoint(asks, closedAsks)) {
            return "ASKS_CLOSED";
        }
        return kept.stream().anyMatch(SuggestedCard::repeat) ? "REPEAT_EXTRA" : null;
    }


    /** 지금 숨김이나 시작으로 닫힌 예약 카드가 댄 부탁의 메시지 번호다. 그 부탁을 다시 댄 카드는 같은 제안이다. */
    private Set<Long> closedAsks(ProactiveCheck check, Set<String> closed) {
        return since(check.userId(), check.startedAt().minus(REPEAT_LOOKBACK)).stream()
            .flatMap(row -> cardsOf(row).stream())
            .filter(card -> closed.contains(card.id()))
            .flatMap(card -> card.asks().stream())
            .collect(Collectors.toSet());
    }


    /** 그 줄에 적은 카드다. 없거나 풀지 못하면 비어 있다. 풀지 못한 까닭은 번호만 로그에 남긴다. */
    public List<SuggestedCard> cardsOf(ProactiveCheck check) {
        if (check.resultText() == null) {
            return List.of();
        }
        String plain = check.resultKeyId() == null
            ? check.resultText()
            : cipher.open(check.resultKeyId(), check.userId(), aad(check), check.resultText()).orElse(null);
        if (plain == null) {
            log.warn("비서 제안 카드를 풀지 못했다 checkId={}", check.id());
            return List.of();
        }
        try {
            JsonNode root = JSON.readTree(plain);
            int version = root.path("version").asInt(0);
            if (version != 1 && version != 2) {
                log.warn("비서 제안 카드의 버전을 모른다 checkId={} version={}", check.id(), version);
                return List.of();
            }
            List<SuggestedCard> cards = new ArrayList<>();
            for (JsonNode card : root.path("cards")) {
                cards.add(new SuggestedCard(card.path("id").asString(), card.path("title").asString(), card.path("description").asString(),
                    optional(card, "evidence"), optional(card, "why"), optional(card, "offer"), card.path("goal").asString(),
                    strings(card.path("steps")), card.path("category").asString(), card.path("basis").asString(), strings(card.path("readIds")),
                    optional(card, "readFrom"), longs(card.path("asks"))));
            }
            return cards;
        } catch (JacksonException ex) {
            log.warn("비서 제안 카드를 읽지 못했다 checkId={}", check.id());
            return List.of();
        }
    }


    /** 그 사용자의 그 시각 뒤 비서 제안 줄이다. 번호 순이다. */
    public List<ProactiveCheck> since(Long userId, Instant since) {
        return checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(userId, CheckTrigger.TASK_SUGGEST, since);
    }


    /** 번호로 비서 제안 줄을 찾는다. */
    public Optional<ProactiveCheck> find(Long checkId) {
        return checks.findById(checkId).filter(check -> check.trigger() == CheckTrigger.TASK_SUGGEST);
    }


    /**
     * 그 사용자의 끝난 비서 제안 줄을 지운다. 평가 전용 사용자의 발화가 하루 한 번 제한과 앞 평가가 남긴 지난 제안에 걸리지 않게, 부르는 쪽이 평가 사용자인지 확인하고
     * 쓴다.
     */
    public void forgetEnded(Long userId) {
        transactions.executeWithoutResult(status -> checks.deleteEndedOfUser(userId, CheckTrigger.TASK_SUGGEST, CheckStatus.RUNNING));
    }


    /** 그 사용자가 그 하루에 이미 돌고 있거나 결과를 낸 비서 제안 줄을 가졌는가. 여는 자리의 잠금 안에서 부른다. 실패한 줄은 세지 않아 다시 연다. */
    boolean taken(Long userId, Instant dayStart) {
        return since(userId, dayStart).stream().anyMatch(check -> check.status() == CheckStatus.RUNNING
            || check.status() == CheckStatus.SUCCEEDED && (check.outcome() == CheckOutcome.FINDINGS || check.outcome() == CheckOutcome.NOTHING_NEW));
    }


    /**
     * 비서 제안 실행의 입력이다. 오늘 날짜와 요일, 직접 읽을 서비스, 이미 맡긴 일의 갈래, 최근 끝난 일, 지난 제안, 지난 부탁, 범주를 넣는다. 읽지 못한 구역은 「읽지 못함」 이다. 사용자 글과 모델이 쓴 값이 든 구역은 {@code <external-data>} 로
     * 감싼다(rule-55). 기억 문맥은 지시문의 Memory 구역이 준다. 예약 카드의 재료가 있으면 반복 예약 작업과 쉬는 예약 제안도 넣는다.
     */
    static String input(SuggestContext context, Instant now, ZoneId zone, String zoneName) {
        var today = now.atZone(zone).toLocalDate();
        StringBuilder input = new StringBuilder(OPENING)
            .append("\n\n오늘: ").append(today).append(' ').append(today.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.KOREAN))
            .append(" (").append(zoneName).append(')');
        if (!context.services().isEmpty()) {
            // 카탈로그의 이름이라 사용자 글이 아니다.
            input.append("\n\n직접 읽을 서비스\n").append(context.services().stream().map(name -> "- " + name).collect(Collectors.joining("\n")));
        }
        titles(input, "이미 맡긴 일: 진행 중인 일", context.entrusted().running());
        titles(input, "이미 맡긴 일: 사람을 기다리는 일", context.entrusted().waiting());
        titles(input, "이미 맡긴 일: 열린 할 일", context.entrusted().todos());
        titles(input, "이미 맡긴 일: 예약 작업", context.entrusted().schedules());
        titles(input, "최근 끝난 일", context.finished());
        past(input, context, zone);
        if (context.asks().readable()) {
            asks(input, context.asks().items(), zone);
        } else {
            unread(input, "지난 부탁");
        }
        if (context.repeats().present()) {
            repeats(input, context.repeats(), zone);
        }
        input.append("\n\n범주\n").append(context.categories().stream()
            .map(category -> "- " + category.id() + ": " + category.label())
            .collect(Collectors.joining("\n")));
        return input.toString();
    }


    private static void titles(StringBuilder input, String title, SuggestContext.Facts<String> facts) {
        if (facts.readable()) {
            whole(input, title, facts.items().stream().limit(TITLES_MAX).map(item -> "- " + item).toList());
            if (facts.items().size() > TITLES_MAX) {
                input.append("\n일부 ").append(UNREAD);
            }
        } else {
            unread(input, title);
        }
    }


    private static void unread(StringBuilder input, String title) {
        input.append("\n\n").append(title).append('\n').append(UNREAD);
    }


    /** 지난 제안이다. 지난 부탁이 근거인 카드는 이번 입력의 번호로 바꿔 보이고, 입력에 없는 부탁이거나 예약 카드면 번호를 적지 않는다. */
    private static void past(StringBuilder input, SuggestContext context, ZoneId zone) {
        List<SuggestContext.Ask> asks = context.asks().items();
        Map<String, String> shown = IntStream.range(0, asks.size()).boxed().collect(Collectors.toMap(
            index -> SuggestionBlock.askBasis(asks.get(index).messageId()), index -> "ask:" + SuggestContext.askNumber(index), (first, second) -> first));
        List<String> lines = context.past().stream().limit(SECTION_MAX).map(card -> {
            boolean fromAsk = card.repeat() || SuggestionBlock.askNumber(card.basis()).isPresent();
            String basis = fromAsk ? shown.getOrDefault(card.basis(), "지난 부탁") : card.basis();
            return "- " + card.title() + " (근거 " + basis + ", " + pastState(card, zone) + ")";
        }).toList();
        if (context.pastComplete()) {
            whole(input, "지난 제안", lines);
            return;
        }
        if (lines.isEmpty()) {
            unread(input, "지난 제안");
            return;
        }
        whole(input, "지난 제안", lines);
        input.append("\n일부 ").append(UNREAD);
    }


    /** 지난 부탁이다. 줄 수는 재료를 모은 쪽이 정해 여기서 자르지 않는다. */
    private static void asks(StringBuilder input, List<SuggestContext.Ask> asks, ZoneId zone) {
        whole(input, "지난 부탁", IntStream.range(0, asks.size()).mapToObj(index -> {
            SuggestContext.Ask ask = asks.get(index);
            return SuggestContext.askNumber(index) + " " + ASKED_AT.format(ask.at().atZone(zone)) + " " + ask.text();
        }).toList());
    }


    /** 예약 카드의 재료 두 구역이다. 줄 수는 재료를 모은 쪽이 정해 여기서 자르지 않는다. */
    private static void repeats(StringBuilder input, SuggestContext.Repeats repeats, ZoneId zone) {
        whole(input, "반복 예약 작업", repeats.tasks().stream()
            .map(task -> "- " + task.title() + " (cron " + task.cron() + (task.paused() ? ", 멈춤)" : ")"))
            .toList());
        whole(input, "쉬는 예약 제안", repeats.resting().stream()
            .map(card -> "- " + card.title() + " (" + card.until().atZone(zone).toLocalDate() + " 까지)")
            .toList());
    }


    private static void whole(StringBuilder input, String title, List<String> lines) {
        input.append("\n\n").append(title).append('\n').append(lines.isEmpty() ? "없음" : ExternalData.wrap(String.join("\n", lines)));
    }


    /** 빼 달라고 한 제안에는 그날을 함께 적는다. 날이 없으면 모델이 "이번 달만" 처럼 기간이 지난 말도 계속 지킨다. */
    private static String pastState(SuggestContext.PastCard card, ZoneId zone) {
        return switch (card.state()) {
            case "HIDDEN" -> "사용자가 숨김";
            case "STARTED" -> "사용자가 시작함";
            case "EXCLUDED" -> "사용자가 " + card.excludedAt().atZone(zone).toLocalDate() + "에 빼 달라고 말함";
            case "SEEN" -> "보았지만 누르지 않음";
            default -> "보지 않음";
        };
    }


    private static String write(List<SuggestedCard> cards, List<String> skipped) {
        List<Map<String, Object>> rows = cards.stream().map(card -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", card.id());
            row.put("title", card.title());
            row.put("description", card.description());
            row.put("evidence", card.evidence());
            row.put("why", card.why());
            row.put("offer", card.offer());
            row.put("goal", card.goal());
            row.put("steps", card.steps());
            row.put("category", card.category());
            row.put("basis", card.basis());
            row.put("readIds", card.readIds());
            row.put("readFrom", card.readFrom());
            if (card.repeat()) {
                row.put("asks", card.asks());
            }
            return row;
        }).toList();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", VERSION);
        root.put("cards", rows);
        root.put("skipped", skipped);
        return JSON.writeValueAsString(root);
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


    private static String optional(JsonNode card, String field) {
        JsonNode value = card.get(field);
        return value == null || !value.isString() ? null : value.asString();
    }


    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(item -> values.add(item.asString()));
        return values;
    }


    private static List<Long> longs(JsonNode array) {
        List<Long> values = new ArrayList<>();
        array.forEach(item -> values.add(item.asLong()));
        return values;
    }


    private static String aad(ProactiveCheck check) {
        return "proactive_check:" + check.id() + ":result:user:" + check.userId();
    }
}
