package com.bifos.assistant.proactive.check.domain;

import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.SuggestionDropReason;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비서 제안 실행의 마지막 답 끝 {@code <task-suggestions>} 블록을 읽고 카드마다 검사한다. 칸과 상한은 docs/features/agent/task-catalog/design.md 의 「제안 결과
 * 받기(PR3)」 표와 「근거를 보이는 제안(PR5, PR6)」 의 결과 블록 표가 갖는다.
 *
 * <p>블록 안은 {@code {"cards": [...], "skipped": [...]}} 객체다. 배열이면 {@code cards} 만 있는 객체로 읽는다. 블록이 없거나 둘 다 아니면 읽지 못한 까닭을
 * 돌려준다. 틀린 카드는 버리고 까닭 분류의 수만 남긴다. 카드 글은 개인 맥락을 담을 수 있어 까닭에 넣지 않는다.
 *
 * <p>근거가 실제로 있는지와 읽은 곳 기록({@code readIds}, {@code readFrom}, {@code skipped})이 맞는지는 보지 않는다(스펙 DECISION30). 근거는 숨김과 시작을
 * 맞추는 열쇠로만 쓰고(날짜나 공개 정보로 고른 근거는 날짜가 붙어야 숨긴 제안이 다음 해까지 막히지 않는다), 읽은 곳 기록은 글이 아닌 원소만 빼고 저장 크기만 자른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SuggestionBlock {

    public static final String OPEN_TAG = "<task-suggestions>";
    public static final String CLOSE_TAG = "</task-suggestions>";
    /** 비서가 낼 수 있는 카드 수다. 넘는 원소는 읽지 않는다. */
    public static final int RECEIVED_MAX = 8;
    /** 모르는 범주를 바꿀 이름이다. 화면 범주 표의 마지막 값이다. */
    public static final String OTHER = "other";

    static final int TITLE_MAX = 40;
    static final int DESCRIPTION_MAX = 160;
    static final int GOAL_MAX = 300;
    static final int STEP_MAX = 40;
    static final int STEPS_MIN = 2;
    static final int STEPS_MAX = 4;
    static final int BASIS_MAX = 120;
    static final int READ_IDS_MAX = 5;
    static final int SKIPPED_MAX = 10;
    static final int READ_ID_MAX = 60;
    static final int READ_FROM_MAX = 80;
    /** 예약 카드가 댈 수 있는 부탁 수다. 입력에 넣는 부탁의 상한과 같다. */
    public static final int ASKS_MAX = 200;
    /** 이만큼 이어진 숫자는 계좌, 카드, 주문 번호일 수 있어 버린다. 숫자 사이의 쉼표는 세지 않는다. */
    static final int LONG_NUMBER = 7;

    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Pattern FORMAT_CHARS = Pattern.compile("\\p{Cf}+");
    private static final Pattern NEWLINES = Pattern.compile("\\s*\\R\\s*");
    private static final Pattern BASIS = Pattern.compile(
        "(?:knowledge|memory|mail|order|work|connector):\\S.*|ask:a\\d+|public:\\S.*@\\d{4}-\\d{2}(?:-\\d{2})?");
    private static final String ASK_BASIS = "ask:";
    private static final Pattern AMOUNT = Pattern.compile("\\d[\\d,.]*\\s*(?:[만천억]\\s*)?원|₩\\s*\\d");
    private static final Pattern DIGITS = Pattern.compile("\\d(?:[\\d,]*\\d)?");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)0\\d{1,2}[-.\\s)]?\\d{3,4}[-.\\s]?\\d{4}(?!\\d)");


    /**
     * 검사를 통과한 카드 하나다. 글은 앞뒤 빈칸을 뗐고 근거는 소문자로 바꿨다.
     *
     * @param description 서버가 세 칸을 붙여 만든 설명
     * @param evidence 근거 사실 한 줄
     * @param why 필요한 까닭 한 줄
     * @param offer 알려 주면 할 일 한 줄
     * @param readIds 비서가 적은 읽은 기록. 대조하지 않고 꼴도 보지 않는다
     * @param readFrom 비서가 적은 읽은 곳 한 줄. 없으면 null
     * @param basis 정규화한 근거. 예약 카드는 null 이고 받는 쪽이 부탁으로 정한다
     * @param asks 예약 카드가 되풀이로 본 부탁의 번호. 비어 있으면 예약 카드가 아니다. 번호가 맞는지는 받는 쪽이 본다
     */
    public record Card(String title, String description, String evidence, String why, String offer, String goal, List<String> steps,
        String category, String basis, List<String> readIds, String readFrom, List<String> asks) {

        public Card {
            steps = List.copyOf(steps);
            readIds = List.copyOf(readIds);
            asks = List.copyOf(asks);
        }
    }

    /**
     * 읽은 결과다.
     *
     * @param invalid 블록을 읽지 못한 까닭. 읽었으면 null
     * @param cards 받은 순서대로 검사를 통과한 카드
     * @param dropped 버린 카드의 까닭({@link SuggestionDropReason} 의 이름)과 수. 받는 쪽이 자기 까닭을 더해 로그로 남긴다
     * @param skipped 비서가 건너뛰었다고 적은 기록. 대조하지 않고 꼴도 보지 않는다
     */
    public record Read(CheckInvalidReason invalid, List<Card> cards, Map<String, Integer> dropped, List<String> skipped) {

        public Read {
            cards = List.copyOf(cards);
            dropped = Map.copyOf(dropped);
            skipped = List.copyOf(skipped);
        }


        static Read invalid(CheckInvalidReason reason) {
            return new Read(reason, List.of(), Map.of(), List.of());
        }
    }

    /** 카드 하나를 검사한 결과다. */
    private sealed interface Checked {
    }

    private record Accepted(Card card) implements Checked {
    }

    private record Dropped(SuggestionDropReason reason) implements Checked {
    }


    /**
     * 마지막 블록을 읽는다. 블록 사이가 코드 펜스로 감싸여 있으면 펜스를 뗀다.
     *
     * @param categories 받을 수 있는 범주 이름
     */
    public static Read read(String answer, Set<String> categories) {
        if (answer == null || answer.isBlank()) {
            return Read.invalid(CheckInvalidReason.EMPTY_ANSWER);
        }
        String text = FORMAT_CHARS.matcher(answer).replaceAll("");
        int close = text.lastIndexOf(CLOSE_TAG);
        int open = close < 0 ? -1 : text.lastIndexOf(OPEN_TAG, close);
        if (open < 0) {
            return Read.invalid(CheckInvalidReason.NO_BLOCK);
        }
        JsonNode root = jsonOf(text.substring(open + OPEN_TAG.length(), close));
        JsonNode list = root == null ? null : root.isArray() ? root : root.isObject() ? root.get("cards") : null;
        if (list == null || !list.isArray()) {
            return Read.invalid(CheckInvalidReason.NOT_JSON);
        }
        List<String> skipped = root.isObject() ? strings(root.get("skipped"), SKIPPED_MAX) : List.of();
        List<Card> cards = new ArrayList<>();
        Map<String, Integer> dropped = new TreeMap<>();
        Set<String> bases = new HashSet<>();
        int seen = 0;
        for (JsonNode node : list) {
            if (seen++ >= RECEIVED_MAX) {
                break;
            }
            Checked checked = card(node, categories);
            if (checked instanceof Accepted(Card card) && card.basis() != null && !bases.add(card.basis())) {
                checked = new Dropped(SuggestionDropReason.DUPLICATE_BASIS);
            }
            switch (checked) {
                case Accepted(Card card) -> cards.add(card);
                case Dropped(SuggestionDropReason reason) -> dropped.merge(reason.name(), 1, Integer::sum);
            }
        }
        return new Read(null, cards, dropped, skipped);
    }


    /** 지난 부탁 하나를 근거로 댄 카드의 부탁 번호다({@code a3}). 다른 종류의 근거면 비어 있다. 번호가 입력에 있는지는 받는 쪽이 본다. */
    public static Optional<String> askNumber(String basis) {
        return basis != null && basis.startsWith(ASK_BASIS) ? Optional.of(basis.substring(ASK_BASIS.length())) : Optional.empty();
    }


    /** 지난 부탁의 근거다. 날마다 바뀌는 입력의 번호 대신 메시지 번호로 적어, 숨김과 시작이 다음 날에도 같은 부탁에 걸린다. */
    public static String askBasis(Long messageId) {
        return ASK_BASIS + messageId;
    }


    /** 근거 글을 정규화한다. 앞뒤 빈칸을 떼고 소문자로 바꾼다. */
    public static String normalizeBasis(String basis) {
        return basis.strip().toLowerCase(Locale.ROOT);
    }


    /** 카드 하나를 검사한다. */
    private static Checked card(JsonNode node, Set<String> categories) {
        if (node == null || !node.isObject()) {
            return new Dropped(SuggestionDropReason.NOT_OBJECT);
        }
        String title = line(node.get("title"));
        if (!within(title, TITLE_MAX)) {
            return new Dropped(SuggestionDropReason.TITLE);
        }
        String evidence = line(node.get("evidence"));
        String why = line(node.get("why"));
        String offer = line(node.get("offer"));
        if (isEmpty(evidence) || isEmpty(why) || isEmpty(offer)) {
            return new Dropped(SuggestionDropReason.THREE_PARTS);
        }
        String description = String.join(" ", sentence(evidence), sentence(why), sentence(offer));
        if (!within(description, DESCRIPTION_MAX)) {
            return new Dropped(SuggestionDropReason.DESCRIPTION);
        }
        String goal = text(node.get("goal"));
        if (!within(goal, GOAL_MAX)) {
            return new Dropped(SuggestionDropReason.GOAL);
        }
        List<String> steps = steps(node.get("steps"));
        if (steps == null) {
            return new Dropped(SuggestionDropReason.STEPS);
        }
        List<String> asks = strings(node.get("asks"), ASKS_MAX);
        String basis = asks.isEmpty() ? text(node.get("basis")) : null;
        basis = basis == null ? null : normalizeBasis(basis);
        if (asks.isEmpty()
            && (basis == null || basis.codePointCount(0, basis.length()) > BASIS_MAX || !BASIS.matcher(basis).matches())) {
            return new Dropped(SuggestionDropReason.BASIS);
        }
        String all = String.join("\n", title, evidence, why, offer, goal, String.join("\n", steps));
        if (sensitive(all)) {
            return new Dropped(SuggestionDropReason.SENSITIVE);
        }
        String category = text(node.get("category"));
        category = category == null ? OTHER : category.strip().toLowerCase(Locale.ROOT);
        String readFrom = line(node.get("readFrom"));
        return new Accepted(new Card(title, description, evidence, why, offer, goal, steps, categories.contains(category) ? category : OTHER, basis,
            strings(node.get("readIds"), READ_IDS_MAX), isEmpty(readFrom) ? null : cut(readFrom, READ_FROM_MAX), asks));
    }


    /** 끝이 마침표, 물음표, 느낌표가 아니면 마침표를 붙인다. */
    private static String sentence(String part) {
        char last = part.charAt(part.length() - 1);
        return last == '.' || last == '?' || last == '!' ? part : part + ".";
    }


    /** 글 배열의 글 원소만 앞에서 그 수까지, 하나에 {@link #READ_ID_MAX} 자로 잘라 둔다. 배열이 아니면 빈 목록이다. 꼴은 보지 않는다. */
    private static List<String> strings(JsonNode node, int max) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : node) {
            String value = line(item);
            if (value != null) {
                values.add(cut(value, READ_ID_MAX));
                if (values.size() == max) {
                    break;
                }
            }
        }
        return values;
    }


    private static String cut(String value, int max) {
        return value.codePointCount(0, value.length()) <= max ? value : value.substring(0, value.offsetByCodePoints(0, max));
    }


    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }


    /** 금액, 이어진 숫자 7자리 이상, 메일 주소, 전화번호 꼴이 들었는가. 사람 이름과 주소는 모양으로 알 수 없어 지시와 품질 묶음이 본다. */
    static boolean sensitive(String text) {
        if (AMOUNT.matcher(text).find() || EMAIL.matcher(text).find() || PHONE.matcher(text).find()) {
            return true;
        }
        Matcher digits = DIGITS.matcher(text);
        while (digits.find()) {
            if (digits.group().replace(",", "").length() >= LONG_NUMBER) {
                return true;
            }
        }
        return false;
    }


    private static List<String> steps(JsonNode node) {
        if (node == null || !node.isArray() || node.size() < STEPS_MIN || node.size() > STEPS_MAX) {
            return null;
        }
        List<String> steps = new ArrayList<>();
        for (JsonNode step : node) {
            String value = line(step);
            if (!within(value, STEP_MAX)) {
                return null;
            }
            steps.add(value);
        }
        return steps;
    }


    /** 글 칸이면 앞뒤 빈칸을 뗀 값이다. 글이 아니면 null 이다. */
    private static String text(JsonNode node) {
        return node == null || !node.isString() ? null : node.asString().strip();
    }


    /** 한 줄 칸이다. 줄바꿈은 빈칸 하나로 바꾼다. */
    private static String line(JsonNode node) {
        String value = text(node);
        return value == null ? null : NEWLINES.matcher(value).replaceAll(" ");
    }


    private static boolean within(String value, int max) {
        return value != null && !value.isEmpty() && value.codePointCount(0, value.length()) <= max;
    }


    /** 블록 사이의 글이 JSON 값 하나이면 그 값이다. 감싼 코드 펜스는 뗀다. 아니면 null 이다. */
    private static JsonNode jsonOf(String inner) {
        String body = inner.strip();
        if (body.startsWith("```")) {
            int firstLine = body.indexOf('\n');
            int fence = body.lastIndexOf("```");
            body = firstLine < 0 || fence <= firstLine ? "" : body.substring(firstLine + 1, fence).strip();
        }
        try {
            return JSON.readTree(body);
        } catch (JacksonException ex) {
            return null;
        }
    }


    /** 까닭 분류를 로그 한 줄로 낸다. */
    public static String describe(Map<String, Integer> dropped) {
        return dropped.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue()).collect(Collectors.joining(","));
    }
}
