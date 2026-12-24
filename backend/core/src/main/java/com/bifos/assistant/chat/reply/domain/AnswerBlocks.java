package com.bifos.assistant.chat.reply.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 에이전트 답 글의 결과 블록({@code <result>})과 선택 카드({@code <ask>})를 웹과 같은 규칙으로 읽는다(resume-yesterday 설계 DECISION3).
 *
 * <p>웹 짝은 {@code web/src/lib/answer-blocks.ts}(블록 위치), {@code result-block.ts}, {@code ask.ts}, {@code block-text.ts} 다.
 * 두 쪽이 다르게 읽으면 서버가 짚은 카드와 화면의 카드가 어긋난다. 답함 사례 표 {@code test/fixtures/ask-answered.json} 과 결과 블록
 * 사례 표 {@code test/fixtures/result-block.json} 을 두 쪽 테스트가 함께 읽는다. 펜스 코드 블록과 네 칸 들여쓴 줄 안의 블록은 예시라 읽지 않는다.
 *
 * <p>이모지 칸은 꾸밈이라 값만 옮기고 검사하지 않는다. 블록이 유효한지에 영향이 없다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AnswerBlocks {

    /** 자바스크립트 정규식의 {@code \s} 와 같은 공백이다. 자바의 {@code \s} 는 ASCII 공백만 받아 웹과 다르게 읽는다 */
    public static final String SPACE = "[\\t\\n\\x{0B}\\f\\r \\x{A0}\\x{1680}\\x{2000}-\\x{200A}\\x{2028}\\x{2029}\\x{202F}\\x{205F}\\x{3000}\\x{FEFF}]";
    /** 자바스크립트 정규식의 {@code .} 와 같은 글자다. 자바의 {@code .} 는 U+0085 를 받지 않는다 */
    public static final String ANY = "[^\\n\\r\\x{2028}\\x{2029}]";
    /**
     * 속성 묶음이다. 소유 수량자({@code *+})로 되돌아가지 않게 한다. 자바는 무리 되풀이를 재귀로 처리해 속성이 수천 개 붙은 줄에서 스택이
     * 넘친다. 속성 경계가 따옴표로 정해져 결과는 같다
     */
    public static final String ATTRIBUTES = "((?:" + SPACE + "+[a-z]+=\"[^\"]*\")*+)";
    public static final String ASK_OPEN = "<ask>";
    public static final String ASK_CLOSE = "</ask>";
    public static final Pattern RESULT_OPEN = Pattern.compile("^<result" + ATTRIBUTES + SPACE + "*+>$");
    public static final String RESULT_CLOSE = "</result>";
    /** 결과 블록의 항목 한 줄이다. 1번 무리는 속성, 2번 무리는 이름이다 */
    public static final Pattern ITEM = Pattern.compile("^<item" + ATTRIBUTES + SPACE + "*+>(" + ANY + "*)</item>$");
    public static final int MAX_ITEMS = 50;
    public static final int MAX_LABEL = 120;
    public static final int MAX_NOTE = 160;

    private static final int MAX_TITLE = 60;
    private static final int MAX_SINCE = 20;
    private static final int NUMBER_LIMIT = 40;
    private static final int MAX_QUESTIONS = 4;
    private static final int MAX_OPTIONS = 6;
    private static final int MAX_HEADER = 40;
    private static final int MAX_TEXT = 400;
    private static final int MAX_OPTION_LABEL = 120;
    private static final int MAX_DESCRIPTION = 240;

    private static final Pattern ATTRIBUTE = Pattern.compile("([a-z]+)=\"([^\"]*)\"");
    private static final Pattern FENCE = Pattern.compile("^(`{3,}|~{3,})");
    private static final Pattern CLOSING_FENCE = Pattern.compile("^(`{3,}|~{3,})" + SPACE + "*+$");
    private static final Pattern QUESTION = Pattern.compile("^<question" + ATTRIBUTES + SPACE + "*+>(" + ANY + "*?)(</question>)?$");
    private static final Pattern OPTION = Pattern.compile("^<option" + ATTRIBUTES + SPACE + "*+>(" + ANY + "*)</option>$");


    public enum Kind {
        RESULT,
        ASK
    }

    /**
     * 답 글 안의 블록 하나다. 줄 번호는 답을 {@code \n} 으로 나눈 0부터의 번호다.
     *
     * @param result {@code kind} 가 {@code RESULT} 일 때만 있다
     * @param ask {@code kind} 가 {@code ASK} 일 때만 있다
     */
    public record Block(Kind kind, int openLine, int closeLine, ResultBlock result, Ask ask) {
    }

    /** 결과 블록이다. 칸 뜻과 상한은 웹 {@code ResultBlock} 과 같다 */
    public record ResultBlock(String title, String total, String delta, String since, List<ResultItem> items) {

        public ResultBlock {
            items = List.copyOf(items);
        }


        /** 값 칸이 있는 항목이 없으면 줄 목록 모양이다(웹 {@code resultLayout} 의 {@code lines}) */
        public boolean lines() {
            return items.stream().allMatch(item -> item.value() == null);
        }
    }

    /**
     * 결과 블록의 항목이다.
     *
     * @param emoji 에이전트가 쓴 값 그대로다. 비었으면 null 이다
     * @param href http 나 https 주소다. 없거나 규칙에 어긋나면 null 이고, 상한을 넘으면 자르지 않고 null 이다
     * @param attributes 이스케이프를 푼 모든 속성이다. 모르는 속성도 담는다
     */
    public record ResultItem(String label, String note, String value, String emoji, String href,
        Map<String, String> attributes) {

        public ResultItem {
            attributes = Map.copyOf(attributes);
        }
    }

    public record Ask(List<Question> questions) {

        public Ask {
            questions = List.copyOf(questions);
        }
    }

    /** @param options 선택지 이름이다. 순서는 에이전트가 쓴 대로다 */
    public record Question(String header, String text, boolean multiple, List<String> options) {

        public Question {
            options = List.copyOf(options);
        }
    }


    /** 코드 블록 밖에서 닫히고 모양이 맞는 블록을 쓴 순서대로 돌려준다. 닫히지 않거나 어긋난 블록은 빠진다. */
    public static List<Block> blocks(String content) {
        List<Block> blocks = new ArrayList<>();
        if (content == null) {
            return blocks;
        }
        String[] lines = content.split("\n", -1);
        Kind open = null;
        int openLine = -1;
        String fence = null;
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            String trimmed = trim(line);
            if (open != null) {
                if (trimmed.equals(open == Kind.ASK ? ASK_CLOSE : RESULT_CLOSE)) {
                    closed(blocks, open, openLine, index, lines);
                    open = null;
                }
                continue;
            }
            Matcher fenceMark = FENCE.matcher(trimmed);
            if (fenceMark.find()) {
                // 여는 펜스는 뒤에 언어 이름이 붙어도 된다. 닫는 펜스는 같은 문자로 같거나 긴 펜스만 있는 줄이다.
                if (fence == null) {
                    fence = fenceMark.group(1);
                } else if (CLOSING_FENCE.matcher(trimmed).matches() && fenceMark.group(1).startsWith(fence)) {
                    fence = null;
                }
                continue;
            }
            int indent = line.length() - trimStart(line).length();
            if (fence == null && indent <= 3) {
                open = openingKind(trimmed);
                openLine = index;
            }
        }
        return blocks;
    }


    /** {@code <result>} 부터 {@code </result>} 까지를 읽는다. 모양이 어긋나면 비어 있다. */
    public static Optional<ResultBlock> parseResult(String raw) {
        List<String> lines = nonEmptyTrimmed(raw);
        if (lines.size() < 2 || !lines.getLast().equals(RESULT_CLOSE)) {
            return Optional.empty();
        }
        Matcher open = RESULT_OPEN.matcher(lines.getFirst());
        if (!open.matches()) {
            return Optional.empty();
        }
        Map<String, String> attributes = attributes(open.group(1));
        String title = text(attributes.get("title"), MAX_TITLE);
        String total = number(attributes.get("total"));
        String delta = number(attributes.get("delta"));
        if (title == null || tooLong(total) || tooLong(delta)) {
            return Optional.empty();
        }
        List<ResultItem> items = new ArrayList<>();
        for (String line : lines.subList(1, lines.size() - 1)) {
            Matcher item = ITEM.matcher(line);
            if (!item.matches()) {
                return Optional.empty();
            }
            Map<String, String> itemAttributes = attributes(item.group(1));
            ResultItemLink.Split split = ResultItemLink.split(unescape(item.group(2)), itemAttributes.get("href"));
            String label = text(split.text(), MAX_LABEL);
            String value = number(itemAttributes.get("value"));
            if (label == null || tooLong(value)) {
                return Optional.empty();
            }
            String emoji = itemAttributes.get("emoji");
            items.add(new ResultItem(label, fitNote(itemAttributes.get("note")), value,
                emoji == null || trim(emoji).isEmpty() ? null : trim(emoji), split.href(), itemAttributes));
        }
        if (items.isEmpty() || items.size() > MAX_ITEMS) {
            return Optional.empty();
        }
        String since = delta == null ? null : text(attributes.get("since"), MAX_SINCE);
        return Optional.of(new ResultBlock(title, total, delta, since, items));
    }


    /** {@code <ask>} 부터 {@code </ask>} 까지를 읽는다. 모양이 어긋나면 비어 있다. 검사는 웹 {@code parseAsk} 와 같다. */
    public static Optional<Ask> parseAsk(String raw) {
        List<String> lines = nonEmptyTrimmed(raw);
        if (lines.size() < 2 || !lines.getFirst().equals(ASK_OPEN) || !lines.getLast().equals(ASK_CLOSE)) {
            return Optional.empty();
        }
        List<MutableQuestion> questions = new ArrayList<>();
        // 선택지를 question 안에 넣은 꼴(`<question>문장` 뒤 option, `</question>` 로 닫음)을 읽는다.
        boolean nestedOpen = false;
        // 한 줄 question 뒤에 남는 `</question>` 줄은 질문마다 한 번만 받는다.
        boolean strayUsed = false;
        for (String line : lines.subList(1, lines.size() - 1)) {
            if (line.equals("</question>")) {
                MutableQuestion current = questions.isEmpty() ? null : questions.getLast();
                if (nestedOpen) {
                    nestedOpen = false;
                } else if (current != null && !current.options.isEmpty() && !strayUsed) {
                    strayUsed = true;
                } else {
                    return Optional.empty();
                }
                continue;
            }
            Matcher question = QUESTION.matcher(line);
            if (question.matches()) {
                if (nestedOpen || question.group(2).contains("<")) {
                    return Optional.empty();
                }
                nestedOpen = question.group(3) == null;
                strayUsed = false;
                Map<String, String> attributes = attributes(question.group(1));
                String text = trim(unescape(question.group(2)));
                String header = attributes.get("header") == null ? "" : trim(attributes.get("header"));
                if (text.isEmpty() || text.length() > MAX_TEXT || header.length() > MAX_HEADER) {
                    return Optional.empty();
                }
                questions.add(new MutableQuestion(header.isEmpty() ? null : header, text,
                    "true".equals(attributes.get("multiple"))));
                continue;
            }
            Matcher option = OPTION.matcher(line);
            if (!option.matches() || questions.isEmpty()) {
                return Optional.empty();
            }
            String label = trim(unescape(option.group(2)));
            String description = attributes(option.group(1)).get("description");
            if (label.isEmpty() || label.length() > MAX_OPTION_LABEL
                || description != null && trim(description).length() > MAX_DESCRIPTION) {
                return Optional.empty();
            }
            questions.getLast().options.add(label);
        }
        return nestedOpen ? Optional.empty() : finished(questions);
    }


    /** 질문 수, 선택지 수, 같은 이름의 선택지를 본다. */
    private static Optional<Ask> finished(List<MutableQuestion> questions) {
        if (questions.isEmpty() || questions.size() > MAX_QUESTIONS) {
            return Optional.empty();
        }
        List<Question> result = new ArrayList<>();
        for (MutableQuestion question : questions) {
            // 같은 이름의 선택지가 둘이면 어느 것을 골랐는지 구분할 수 없다.
            if (question.options.size() > MAX_OPTIONS || new HashSet<>(question.options).size() != question.options.size()) {
                return Optional.empty();
            }
            result.add(new Question(question.header, question.text, question.multiple, question.options));
        }
        return Optional.of(new Ask(result));
    }


    /**
     * 글이 이 카드의 답 꼴("이름표: 고른 답", 질문마다 한 줄)이면 질문 순서대로 고른 값을 되찾는다. 웹 {@code recoverAnswers} 와 같다.
     */
    public static Optional<List<List<String>>> answers(Ask ask, String text) {
        if (text == null) {
            return Optional.empty();
        }
        String[] lines = text.split("\n", -1);
        if (lines.length != ask.questions().size()) {
            return Optional.empty();
        }
        List<List<String>> answers = new ArrayList<>();
        for (int index = 0; index < lines.length; index++) {
            Question question = ask.questions().get(index);
            String prefix = (question.header() == null ? question.text() : question.header()) + ": ";
            String line = lines[index];
            if (!line.startsWith(prefix) || line.length() == prefix.length()) {
                return Optional.empty();
            }
            String value = line.substring(prefix.length());
            if (!question.multiple()) {
                answers.add(List.of(value));
                continue;
            }
            List<String> picked = picks(question.options(), value);
            if (picked == null) {
                return Optional.empty();
            }
            answers.add(picked);
        }
        return Optional.of(answers);
    }


    /** 속성 글에서 이름과 이스케이프를 푼 값을 읽는다. 같은 이름이 둘이면 뒤 값이다. */
    public static Map<String, String> attributes(String source) {
        Map<String, String> attributes = new LinkedHashMap<>();
        if (source == null) {
            return attributes;
        }
        Matcher match = ATTRIBUTE.matcher(source);
        while (match.find()) {
            attributes.put(match.group(1), unescape(match.group(2)));
        }
        return attributes;
    }


    public static String unescape(String value) {
        return value.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
    }


    /** 속성 값과 항목 이름에 넣을 글이다. {@code &} 를 먼저 바꿔 두 번 바뀌지 않게 한다. */
    public static String escape(String value) {
        return value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }


    /** 자바스크립트 {@code String.prototype.trim} 과 같은 공백을 양 끝에서 뺀다. 두 쪽이 같은 줄을 같게 읽게 한다. */
    public static String trim(String value) {
        int end = value.length();
        while (end > 0 && jsSpace(value.charAt(end - 1))) {
            end--;
        }
        return trimStart(value.substring(0, end));
    }


    /** 상한을 코드 포인트로 센다. 넘으면 상한에서 자르고 {@code …} 를 붙인다. 빈 값은 null 이다. */
    public static String text(String value, int limit) {
        String trimmed = value == null ? "" : trim(value);
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.codePointCount(0, trimmed.length()) <= limit) {
            return trimmed;
        }
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, limit)) + "…";
    }


    /**
     * 브리핑 멈춘 일 노트를 상한에 맞춘다. {@code 이름 (주소)} 로 끝나면 이름은 줄여도 주소와 뒤 문장은 자르지 않는다. 그 밖은 {@link #text} 와 같다.
     */
    public static String fitNote(String value) {
        String trimmed = value == null ? "" : trim(value);
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.codePointCount(0, trimmed.length()) <= MAX_NOTE) {
            return trimmed;
        }
        int open = addressOpen(trimmed);
        if (open >= 0) {
            String tail = trimmed.substring(open);
            if (oneParenPair(tail)) {
                int tailLength = tail.codePointCount(0, tail.length());
                if (tailLength >= MAX_NOTE) {
                    return tail.strip();
                }
                int room = MAX_NOTE - tailLength;
                String head = trimmed.substring(0, open);
                if (room <= 1 || head.codePointCount(0, head.length()) > room) {
                    int keep = Math.max(room - 1, 0);
                    head = keep == 0 ? "" : head.substring(0, head.offsetByCodePoints(0, keep)) + "…";
                }
                return (head + tail).strip();
            }
        }
        return text(trimmed, MAX_NOTE);
    }


    /** {@code 이름 (주소) …에서 멈췄어요} 의 주소 시작이다. 이미 이름만 빠진 줄은 여는 괄호에서 시작한다. */
    private static int addressOpen(String trimmed) {
        if (!trimmed.endsWith("에서 멈췄어요")) {
            return -1;
        }
        int spaced = trimmed.lastIndexOf(" (");
        if (spaced >= 0) {
            return spaced;
        }
        return trimmed.startsWith("(") ? 0 : -1;
    }


    private static boolean oneParenPair(String tail) {
        int open = tail.indexOf('(');
        int close = tail.indexOf(')');
        return open >= 0 && close > open + 1 && tail.indexOf('(', open + 1) < 0 && tail.indexOf(')', close + 1) < 0;
    }


    private static void closed(List<Block> blocks, Kind kind, int openLine, int closeLine, String[] lines) {
        String raw = String.join("\n", List.of(lines).subList(openLine, closeLine + 1));
        if (kind == Kind.ASK) {
            parseAsk(raw).ifPresent(ask -> blocks.add(new Block(kind, openLine, closeLine, null, ask)));
        } else {
            parseResult(raw).ifPresent(result -> blocks.add(new Block(kind, openLine, closeLine, result, null)));
        }
    }


    private static Kind openingKind(String trimmed) {
        if (trimmed.equals(ASK_OPEN)) {
            return Kind.ASK;
        }
        return RESULT_OPEN.matcher(trimmed).matches() ? Kind.RESULT : null;
    }


    /** 여러 개 고르기의 값을 선택지 이름으로 나눈다. 목록에 없는 나머지는 직접 입력한 답이다. 끝이 쉼표면 null 이다. */
    private static List<String> picks(List<String> options, String value) {
        List<String> picked = new ArrayList<>();
        String remaining = value;
        int lastOption = -1;
        while (!remaining.isEmpty()) {
            // 긴 이름을 먼저 본다. 쉼표가 든 선택지를 둘로 잘못 나누지 않기 위해서다.
            String match = null;
            int matchIndex = -1;
            for (int optionIndex = lastOption + 1; optionIndex < options.size(); optionIndex++) {
                String label = options.get(optionIndex);
                boolean fits = remaining.equals(label) || remaining.startsWith(label + ", ");
                if (fits && (match == null || label.length() > match.length())) {
                    match = label;
                    matchIndex = optionIndex;
                }
            }
            if (match == null) {
                picked.add(remaining);
                break;
            }
            picked.add(match);
            lastOption = matchIndex;
            remaining = remaining.equals(match) ? "" : remaining.substring(match.length() + 2);
            if (remaining.isEmpty() && value.endsWith(", ")) {
                return null;
            }
        }
        return picked;
    }


    private static List<String> nonEmptyTrimmed(String raw) {
        List<String> lines = new ArrayList<>();
        for (String line : raw.split("\n", -1)) {
            String trimmed = trim(line);
            if (!trimmed.isEmpty()) {
                lines.add(trimmed);
            }
        }
        return lines;
    }


    /** 숫자 칸은 자르지 않는다. 빈 값은 null 이다. */
    private static String number(String value) {
        String trimmed = value == null ? "" : trim(value);
        return trimmed.isEmpty() ? null : trimmed;
    }


    /** 숫자 칸이 상한을 넘으면 블록 전체를 읽지 않는다. 자르면 틀린 금액이 보인다. */
    private static boolean tooLong(String number) {
        return number != null && number.length() > NUMBER_LIMIT;
    }


    private static String trimStart(String value) {
        int start = 0;
        while (start < value.length() && jsSpace(value.charAt(start))) {
            start++;
        }
        return value.substring(start);
    }


    /** ECMAScript 의 WhiteSpace 와 LineTerminator 다. 주소 검사({@link ResultItemLink})도 같은 공백을 거른다. */
    static boolean jsSpace(char c) {
        return c >= 0x09 && c <= 0x0D || c == 0x20 || c == 0xA0 || c == 0x1680 || c >= 0x2000 && c <= 0x200A
            || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F || c == 0x3000 || c == 0xFEFF;
    }


    private static final class MutableQuestion {
        private final String header;
        private final String text;
        private final boolean multiple;
        private final List<String> options = new ArrayList<>();


        private MutableQuestion(String header, String text, boolean multiple) {
            this.header = header;
            this.text = text;
            this.multiple = multiple;
        }
    }
}
