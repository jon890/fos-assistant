package com.bifos.assistant.proactive.check.domain;

import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
 * 받기(PR3)」 표가 갖는다.
 *
 * <p>블록이 없거나 JSON 배열이 아니면 읽지 못한 까닭을 돌려준다. 틀린 카드는 버리고 까닭 분류의 수만 남긴다. 카드 글은 개인 맥락을 담을 수 있어 까닭에 넣지 않는다. 근거가
 * 실제로 있는지는 보지 않는다. 근거는 숨김과 시작을 맞추는 열쇠로만 쓴다.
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
    /** 이만큼 이어진 숫자는 계좌, 카드, 주문 번호일 수 있어 버린다. 숫자 사이의 쉼표는 세지 않는다. */
    static final int LONG_NUMBER = 7;

    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Pattern FORMAT_CHARS = Pattern.compile("\\p{Cf}+");
    private static final Pattern NEWLINES = Pattern.compile("\\s*\\R\\s*");
    private static final Pattern BASIS = Pattern.compile("(knowledge|memory|mail|order|work|connector):\\S.*");
    private static final Pattern AMOUNT = Pattern.compile("\\d[\\d,.]*\\s*(?:[만천억]\\s*)?원|₩\\s*\\d");
    private static final Pattern DIGITS = Pattern.compile("\\d(?:[\\d,]*\\d)?");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)0\\d{1,2}[-.\\s)]?\\d{3,4}[-.\\s]?\\d{4}(?!\\d)");


    /** 검사를 통과한 카드 하나다. 글은 앞뒤 빈칸을 뗐고 근거는 소문자로 바꿨다. */
    public record Card(String title, String description, String goal, List<String> steps, String category, String basis) {

        public Card {
            steps = List.copyOf(steps);
        }
    }

    /**
     * 읽은 결과다.
     *
     * @param invalid 블록을 읽지 못한 까닭. 읽었으면 null
     * @param cards 받은 순서대로 검사를 통과한 카드
     * @param dropped 버린 카드의 까닭 분류와 수
     */
    public record Read(CheckInvalidReason invalid, List<Card> cards, Map<String, Integer> dropped) {

        public Read {
            cards = List.copyOf(cards);
            dropped = Map.copyOf(dropped);
        }


        static Read invalid(CheckInvalidReason reason) {
            return new Read(reason, List.of(), Map.of());
        }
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
        JsonNode root = arrayOf(text.substring(open + OPEN_TAG.length(), close));
        if (root == null) {
            return Read.invalid(CheckInvalidReason.NOT_JSON);
        }
        List<Card> cards = new ArrayList<>();
        Map<String, Integer> dropped = new TreeMap<>();
        Set<String> bases = new HashSet<>();
        int seen = 0;
        for (JsonNode node : root) {
            if (seen++ >= RECEIVED_MAX) {
                break;
            }
            Object checked = card(node, categories);
            if (checked instanceof Card card && !bases.add(card.basis())) {
                checked = "DUPLICATE_BASIS";
            }
            if (checked instanceof Card card) {
                cards.add(card);
            } else {
                dropped.merge((String)checked, 1, Integer::sum);
            }
        }
        return new Read(null, cards, dropped);
    }


    /** 근거 글을 정규화한다. 앞뒤 빈칸을 떼고 소문자로 바꾼다. */
    public static String normalizeBasis(String basis) {
        return basis.strip().toLowerCase(Locale.ROOT);
    }


    /** 카드 하나를 검사한다. 통과하면 {@link Card}, 아니면 버린 까닭 분류다. */
    private static Object card(JsonNode node, Set<String> categories) {
        if (node == null || !node.isObject()) {
            return "NOT_OBJECT";
        }
        String title = line(node.get("title"));
        if (!within(title, TITLE_MAX)) {
            return "TITLE";
        }
        String description = line(node.get("description"));
        if (!within(description, DESCRIPTION_MAX)) {
            return "DESCRIPTION";
        }
        String goal = text(node.get("goal"));
        if (!within(goal, GOAL_MAX)) {
            return "GOAL";
        }
        List<String> steps = steps(node.get("steps"));
        if (steps == null) {
            return "STEPS";
        }
        String basis = text(node.get("basis"));
        basis = basis == null ? null : normalizeBasis(basis);
        if (basis == null || basis.codePointCount(0, basis.length()) > BASIS_MAX || !BASIS.matcher(basis).matches()) {
            return "BASIS";
        }
        String all = String.join("\n", title, description, goal, String.join("\n", steps));
        if (sensitive(all)) {
            return "SENSITIVE";
        }
        String category = text(node.get("category"));
        category = category == null ? OTHER : category.strip().toLowerCase(Locale.ROOT);
        return new Card(title, description, goal, steps, categories.contains(category) ? category : OTHER, basis);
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


    /** 블록 사이의 글이 JSON 배열 하나이면 그 배열이다. 감싼 코드 펜스는 뗀다. 아니면 null 이다. */
    private static JsonNode arrayOf(String inner) {
        String body = inner.strip();
        if (body.startsWith("```")) {
            int firstLine = body.indexOf('\n');
            int fence = body.lastIndexOf("```");
            body = firstLine < 0 || fence <= firstLine ? "" : body.substring(firstLine + 1, fence).strip();
        }
        try {
            JsonNode node = JSON.readTree(body);
            return node != null && node.isArray() ? node : null;
        } catch (JacksonException ex) {
            return null;
        }
    }


    /** 까닭 분류를 로그 한 줄로 낸다. */
    public static String describe(Map<String, Integer> dropped) {
        return dropped.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue()).collect(Collectors.joining(","));
    }
}
