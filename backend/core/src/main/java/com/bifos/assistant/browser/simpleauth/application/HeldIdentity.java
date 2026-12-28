package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.simpleauth.domain.ChoiceNames;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 넣은 본인 정보를 화면 글에서 찾아 가린다. 사이트가 공백, 폭 없는 문자, 구분 기호, 년월일(한자 포함)을 끼워 다르게 적은 것도 같은 값으로 본다(010 1234 5678, 1990년 1월 1일, 90.01.01).
 * 앱과 통신사 이름, 한 자리 숫자는 화면의 다른 글까지 가리므로 뺀다. 값이 드러나지 않게 {@code toString} 은 내용을 담지 않는다.
 */
final class HeldIdentity {

    static final HeldIdentity NONE = new HeldIdentity(List.of(), List.of());

    /** 가린 뒤에 남기는 글의 길이다. 자르고 나서 가리면 끊긴 조각이 가려지지 않는다. */
    private static final int MAX_TEXT = 200;
    /** 브라우저 서비스는 이름표를 80자, 글을 200자에서 자른다. 그만큼 긴 글은 끝에 걸린 값의 앞부분도 가린다. */
    private static final int CUT = 78;
    private static final int MIN_DIGITS = 3;
    private static final String BIRTH = "birth";
    private static final String MARK = "[\\s\\p{Z}\\p{Cf}\\p{P}\\p{S}]";
    private static final String DATE_MARK = "[\\s\\p{Z}\\p{Cf}\\p{P}\\p{S}년월일생年月日]";
    private static final String GAP = MARK + "{0,3}";
    private static final String DATE_GAP = DATE_MARK + "{0,4}";
    private static final String DATE_SPLIT = DATE_MARK + "{1,4}";

    private static final String NO_DIGIT_BEFORE = "(?<!\\p{Nd})";
    private static final String NO_DIGIT_AFTER = "(?!\\p{Nd})";
    private static final String DASH = "[-‐‑–—]";
    /** 숫자 뒤에서는 시작하지 않는다. 나라 번호 뒤는 된다. */
    private static final String PHONE_START = "(?:" + NO_DIGIT_BEFORE + "|(?<=" + NO_DIGIT_BEFORE + "(?:[0０]{2})?[8８][2２]))";
    private static final String CUT_START = PHONE_START;
    /** 세 자리마다 쉼표를 넣은 금액이다. */
    private static final Pattern AMOUNT = Pattern.compile("\\p{Nd}{1,3}(?:[,，]\\p{Nd}{3})+");

    /** 앞의 것부터 바꾼다. 짧은 조각을 먼저 바꾸면 긴 값의 나머지가 남는다. */
    private final List<Pattern> whole;
    private final List<Pattern> cut;


    private HeldIdentity(List<Pattern> whole, List<Pattern> cut) {
        this.whole = whole;
        this.cut = cut;
    }


    static HeldIdentity of(SimpleAuthValues values) {
        return values == null ? NONE : of(values, true);
    }


    HeldIdentity maskingChoices(List<String> choices) {
        // 본문에서는 두 글자가 넘는 이름을 조사가 붙은 꼴("여성으로")까지 가린다. 한 글자 이름만 단추와 같은 낱말 기준을 쓴다
        List<Pattern> labels = choices.stream().filter(label -> !label.isBlank())
            .map(label -> pattern(label.codePointCount(0, label.length()) == 1 ? ChoiceNames.word(label) : Pattern.quote(label))).toList();
        return new HeldIdentity(Stream.concat(whole.stream(), labels.stream()).toList(), cut);
    }


    /** 여러 화면에 쓰는 것이다. 휴대폰 뒤 네 자리만 따로는 가리지 않는다. 가격과 주문 번호까지 가려진다. */
    static HeldIdentity onScreen(SimpleAuthValues values) {
        List<Pattern> whole = new ArrayList<>();
        List<Pattern> cut = new ArrayList<>();
        String birth = text(values, BIRTH).map(HeldIdentity::digits).orElse("");
        String back = text(values, "rrn_back").map(HeldIdentity::digits).orElse("");
        if (birth.length() == 8 || birth.length() == 6) {
            String day = spaced(birth.substring(birth.length() - 6));
            String front = NO_DIGIT_BEFORE + "(?:(?:[1１]" + GAP + "[9９]|[2２]" + GAP + "[0０])" + GAP + ")?" + day;
            // 뒷자리를 붙여 적은 주민등록번호다. 뒷자리를 가려 적은 것도 앞자리를 가린다
            whole.add(pattern(front + "(?=[0-9０-９][*＊●•○xXｘＸ])"));
            text(values, "gender_digit").map(HeldIdentity::digits).filter(digit -> !digit.isEmpty())
                .ifPresent(digit -> whole.add(pattern(front + spaced(digit) + NO_DIGIT_AFTER)));
            if (!back.isEmpty()) {
                whole.add(pattern(front + GAP + spaced(back) + NO_DIGIT_AFTER));
                cut.add(pattern(front + GAP + head(letters(back), 1)));
            }
            List<Pattern> dates = new ArrayList<>();
            birth(birth, dates, cut);
            dates.forEach(date -> whole.add(pattern(alone(date.pattern()))));
        }
        if (back.length() > MIN_DIGITS + 1) {
            whole.add(pattern(alone(spaced(back))));
            cut.add(pattern(head(letters(back), MIN_DIGITS + 1)));
        }
        text(values, SimpleAuthPlan.PHONE).map(HeldIdentity::digits).filter(phone -> phone.length() >= 10).ifPresent(phone -> {
            String rest = phone.substring(1);
            whole.add(pattern(PHONE_START + "(?:" + digit(phone.charAt(0)) + GAP + ")?" + spaced(rest) + NO_DIGIT_AFTER));
            // 앞의 세 자리를 가려 적은 번호다. 이어진 번호의 가운데면 다른 번호다
            whole.add(pattern(NO_DIGIT_BEFORE + "(?<!\\p{Nd}" + DASH + ")" + spaced(phone.substring(3)) + "(?!" + DASH + "?\\p{Nd})"));
            String area = letters(phone.substring(0, 3)).stream().reduce("", String::concat);
            cut.add(pattern(area + GAP + head(letters(phone.substring(3)), 1)));
            cut.add(pattern("(?<=[8８][2２]" + GAP + ")" + head(letters(rest), MIN_DIGITS)));
        });
        text(values, "name").map(HeldIdentity::letters).filter(letters -> !letters.isEmpty()).ifPresent(letters -> {
            whole.add(pattern(String.join(GAP, letters)));
            if (letters.size() > 2) {
                cut.add(pattern(head(letters, 2)));
            }
        });
        // 끝에서 끊긴 값도 다른 번호의 가운데에서 시작하지 않는다
        return new HeldIdentity(List.copyOf(whole), cut.stream().map(each -> pattern(CUT_START + "(?:" + each.pattern() + ")")).toList());
    }


    private static String alone(String expression) {
        return NO_DIGIT_BEFORE + "(?:" + expression + ")" + NO_DIGIT_AFTER;
    }


    private static HeldIdentity of(SimpleAuthValues values, boolean lastFour) {
        List<Pattern> whole = new ArrayList<>();
        List<Pattern> cut = new ArrayList<>();
        text(values, BIRTH).ifPresent(birth -> birth(digits(birth), whole, cut));
        text(values, SimpleAuthPlan.PHONE).ifPresent(phone -> phone(digits(phone), lastFour, whole, cut));
        // 형식이 다른 값도 적은 그대로는 가린다
        for (String kind : List.of("rrn_back", "name", BIRTH, SimpleAuthPlan.PHONE)) {
            text(values, kind).map(HeldIdentity::letters).filter(letters -> !letters.isEmpty()).ifPresent(letters -> {
                whole.add(pattern(String.join(GAP, letters)));
                boolean name = "name".equals(kind);
                int min = name ? 2 : MIN_DIGITS;
                if (letters.size() > min) {
                    cut.add(pattern(head(letters, min)));
                }
            });
        }
        return new HeldIdentity(List.copyOf(whole), List.copyOf(cut));
    }


    /** 값을 가리고 {@link #MAX_TEXT} 자에서 자른 글이다. */
    String shown(String text) {
        if (text == null) {
            return null;
        }
        String masked = masked(text);
        if (masked.length() <= MAX_TEXT) {
            return masked;
        }
        // 두 글자로 된 문자(이모지 등)의 가운데에서 자르지 않는다
        return masked.substring(0, Character.isHighSurrogate(masked.charAt(MAX_TEXT - 1)) ? MAX_TEXT - 1 : MAX_TEXT);
    }


    /** 값만 가리고 자르지 않은 글이다. */
    String masked(String text) {
        String masked = text;
        for (Pattern value : whole) {
            masked = value.matcher(masked).replaceAll(LoginScreenDigest.MASK);
        }
        if (text.length() >= CUT) {
            for (Pattern value : cut) {
                masked = value.matcher(masked).replaceAll(LoginScreenDigest.MASK);
            }
        }
        return masked;
    }


    /**
     * 가릴 자리다. 시작과 끝을 준다. 금액으로 적은 번호는 뺀다. 비서가 틀린 금액을 읽으면 안 된다.
     *
     * @param ends 글의 끝에서 끊긴 값도 찾을지. 짧은 글은 끊기지 않았으므로 찾지 않는다
     */
    List<int[]> spots(String text, boolean ends) {
        return Stream.concat(whole.stream(), ends && text.length() >= CUT ? cut.stream() : Stream.empty())
            .flatMap(value -> value.matcher(text).results())
            .filter(found -> !amount(text, found.start(), found.end()))
            .map(found -> new int[] {found.start(), found.end()}).toList();
    }


    private static boolean amount(String text, int start, int end) {
        if (!text.substring(start, end).chars().allMatch(HeldIdentity::digitOrComma)) {
            return false;
        }
        if (text.startsWith("원", end) || start > 0 && "₩￦".indexOf(text.charAt(start - 1)) >= 0) {
            return text.charAt(start) != '0';
        }
        int from = start;
        int to = end;
        while (from > 0 && digitOrComma(text.charAt(from - 1))) {
            from--;
        }
        while (to < text.length() && digitOrComma(text.charAt(to))) {
            to++;
        }
        // 다른 말과 잇는 쉼표는 금액의 일부가 아니다
        while (from < start && !Character.isDigit(text.charAt(from))) {
            from++;
        }
        while (to > end && !Character.isDigit(text.charAt(to - 1))) {
            to--;
        }
        return AMOUNT.matcher(text.substring(from, to)).matches();
    }


    private static boolean digitOrComma(int letter) {
        return Character.isDigit(letter) || letter == ',' || letter == '，';
    }


    /** 같은 값을 가리는가. */
    boolean same(HeldIdentity other) {
        return whole.stream().map(Pattern::pattern).toList().equals(other.whole.stream().map(Pattern::pattern).toList());
    }


    /** 가릴 값이 든 글인가. */
    boolean in(String text) {
        return whole.stream().anyMatch(value -> value.matcher(text).find())
            || text.length() >= CUT && cut.stream().anyMatch(value -> value.matcher(text).find());
    }


    private static void birth(String digits, List<Pattern> whole, List<Pattern> cut) {
        if (digits.length() != 8 && digits.length() != 6) {
            return;
        }
        // 여섯 자리를 묻는 화면에 넣은 값은 어느 세기인지 모른다. 사이트가 연도를 네 자리로 되보여도 가린다
        boolean longBirth = digits.length() == 8;
        String century = longBirth ? digit(digits.charAt(0)) + GAP + digit(digits.charAt(1)) + GAP : "(?:[1１]" + GAP + "[9９]|[2２]" + GAP + "[0０])" + GAP;
        int at = longBirth ? 2 : 0;
        String year = spaced(digits.substring(at, at + 2));
        String month = spaced(digits.substring(at + 2, at + 4));
        String day = spaced(digits.substring(at + 4));
        String shortMonth = unpadded(digits.substring(at + 2, at + 4));
        String shortDay = unpadded(digits.substring(at + 4));
        String anyYear = "(?:" + century + ")?" + year;
        whole.add(pattern(anyYear + DATE_GAP + month + DATE_GAP + day));
        whole.add(pattern(anyYear + DATE_SPLIT + shortMonth + DATE_SPLIT + shortDay + "(?!\\p{Nd})"));
        whole.add(pattern("(?<!\\p{Nd})" + shortMonth + DATE_SPLIT + shortDay + DATE_SPLIT + anyYear + "(?!\\p{Nd})"));
        whole.add(pattern("(?<!\\p{Nd})" + shortDay + DATE_SPLIT + shortMonth + DATE_SPLIT + anyYear + "(?!\\p{Nd})"));
        String monthHead = "(?:" + shortMonth + DATE_GAP + "[0-3０-３]?|[01０１])?$";
        cut.add(pattern(century + year + DATE_GAP + monthHead));
        cut.add(pattern(year + DATE_GAP + month + DATE_GAP + "[0-3０-３]?$"));
        cut.add(pattern(year + DATE_SPLIT + shortMonth + DATE_GAP + "[0-3０-３]?$"));
    }


    private static void phone(String digits, boolean lastFour, List<Pattern> whole, List<Pattern> cut) {
        if (digits.length() < 10) {
            return;
        }
        String first = "(?:" + digit(digits.charAt(0)) + GAP + ")?";
        // 나라 번호를 붙이면 맨 앞의 0 을 뺀다
        whole.add(pattern(first + spaced(digits.substring(1))));
        whole.add(pattern(spaced(digits.substring(3))));
        if (lastFour) {
            whole.add(pattern(spaced(digits.substring(digits.length() - 4))));
        }
        cut.add(pattern(first + head(letters(digits.substring(1)), MIN_DIGITS)));
        cut.add(pattern(head(letters(digits.substring(3)), MIN_DIGITS)));
    }


    /** 앞 {@code min} 자부터 글 끝에서 끊긴 값이다. */
    private static String head(List<String> letters, int min) {
        StringBuilder rest = new StringBuilder();
        for (int i = letters.size() - 1; i >= min; i--) {
            rest.insert(0, "(?:" + GAP + letters.get(i)).append(")?");
        }
        return String.join(GAP, letters.subList(0, min)) + rest + GAP + "$";
    }


    private static String spaced(String digits) {
        return String.join(GAP, letters(digits));
    }


    /** 두 자리 달과 날의 앞자리 0 은 없어도 된다. */
    private static String unpadded(String two) {
        return two.charAt(0) == '0' ? digit('0') + "?" + digit(two.charAt(1)) : digit(two.charAt(0)) + digit(two.charAt(1));
    }


    /** 공백과 기호를 뺀 글자마다의 식이다. 모두 기호면 적은 그대로 쓴다. */
    private static List<String> letters(String value) {
        String kept = value.replaceAll(MARK, "");
        return (kept.isEmpty() ? value : kept).codePoints()
            .mapToObj(point -> point >= '0' && point <= '9' ? digit((char)point) : Pattern.quote(Character.toString(point))).toList();
    }


    /** 전각 숫자도 같은 숫자로 본다. */
    private static String digit(char digit) {
        return "[" + digit + (char)(digit - '0' + '０') + "]";
    }


    private static Pattern pattern(String expression) {
        return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }


    private static Optional<String> text(SimpleAuthValues values, String kind) {
        return values.get(kind).map(bytes -> new String(bytes, StandardCharsets.UTF_8));
    }


    private static String digits(String value) {
        return value.replaceAll("\\D", "");
    }


    @Override
    public String toString() {
        return "HeldIdentity[patterns=" + whole.size() + "]";
    }
}
