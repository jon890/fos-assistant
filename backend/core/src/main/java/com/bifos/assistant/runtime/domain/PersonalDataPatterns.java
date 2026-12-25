package com.bifos.assistant.runtime.domain;

import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 모델이 쓴 글에서 개인 식별 값 형식(이메일, 전화번호, 주민등록번호, 카드 번호, 계좌번호)을 찾아 가린다
 * (docs/features/agent/multi-task-card/spec.md 의 DECISION57).
 *
 * <p>개인 식별 값을 저장하지 않으려는 안전 경계의 형식 목록이라 사이트별 분기 금지의 예외다. 숫자 형식은 앞뒤에 숫자가 붙지 않을 때만 잡는다.
 * 긴 주문 번호 안의 일부를 잡지 않기 위해서다. 금액({@code 12,800원})과 날짜({@code 2026-12-05})는 잡지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PersonalDataPatterns {

    /** 가린 자리에 넣는 글이다. {@link ToolDetailRedactor} 와 같다. */
    public static final String HIDDEN = "[가림]";

    /** 전자우편 주소다. 앞 조건은 결과를 바꾸지 않고, 주소가 아닌 긴 글자 덩어리에서 모든 위치를 시작으로 다시 읽지 않게 한다. */
    private static final Pattern EMAIL = Pattern.compile("(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9-]{1,63}+(?:\\.[A-Za-z0-9-]{1,63}+){0,10}\\.[A-Za-z]{2,63}+");

    /** 휴대폰 번호다. 나누지 않고 붙여 쓴 모양도 잡는다. */
    private static final Pattern MOBILE = Pattern.compile("(?<!\\d)(?:\\+82[- ]?1[016789]|01[016789])[- ]?\\d{3,4}[- ]?\\d{4}(?!\\d)");

    /** 지역 번호가 붙은 전화번호다. 다른 숫자와 헷갈리지 않게 나눈 모양만 잡는다. */
    private static final Pattern LANDLINE = Pattern.compile("(?<![\\d-])0(?:2|[3-6][1-5]|70)[- )]\\d{3,4}[- ]\\d{4}(?![\\d-])");

    /** 주민등록번호와 외국인등록번호다. 붙여 쓴 모양은 검증 숫자까지 맞을 때만 잡는다. */
    private static final Pattern RESIDENT = Pattern.compile("(?<!\\d)(\\d{2})(\\d{2})(\\d{2})([- ]?)([1-8])(\\d{6})(?!\\d)");

    /** 4자리 넷으로 나눈 카드 번호, 4-6-5 로 나눈 15자리 카드 번호, 붙여 쓴 15, 16자리다. Luhn 이 맞을 때만 잡는다. */
    private static final Pattern CARD = Pattern.compile(
        "(?<![\\d-])(?:\\d{4}[- ]\\d{4}[- ]\\d{4}[- ]\\d{4}|\\d{4}[- ]\\d{6}[- ]\\d{5}|\\d{15,16})(?![\\d-])");

    /**
     * 하이픈이나 공백 한 가지로 나눈 계좌번호다. 날짜 뒤 시각처럼 섞어 나눈 숫자는 잡지 않는다. 숫자만 10에서 14자리일 때 잡는다. 붙여 쓴 계좌번호는 바코드, 주문 번호와 구분할 수 없어 잡지 않는다. 그 칸은
     * {@code SubtaskReportRules} 가 칸 이름으로 가린다.
     */
    private static final Pattern ACCOUNT = Pattern.compile("(?<![\\d-])\\d{2,6}([- ])\\d{2,7}(?:\\1\\d{2,7}){1,2}(?![\\d-])");

    /**
     * 글 속 계좌 낱말이나 은행 이름 뒤의 숫자열이다. 붙여 쓴 계좌번호는 모양만으로 알 수 없어 앞 낱말로 찾는다. JSON 으로 다시 쓴 글에 걸므로 사이의
     * 줄바꿈은 {@code \n} 두 글자로 본다. 은행 이름 목록은 비밀값을 가리는 안전 경계라 코드에 둔다. 흔한 낱말(우리, 하나)이 걸려도 더 가리는 쪽을
     * 고른다.
     */
    private static final Pattern ACCOUNT_AFTER_WORD = Pattern.compile("(?i)((?:계좌|account|acct|bank|은행|뱅크|국민|신한|우리|하나|농협|기업|"
        + "우체국|새마을|신협|수협|씨티|제일|부산|대구|광주|경남|전북|제주|카카오|토스|케이)(?:[^0-9\"\\\\\\n]|\\\\[nrt]){0,10}?)"
        + "\\d[\\d -]{4,}\\d");

    /** 연도 넷을 늘어놓은 모양이다. 카드의 검증 숫자가 우연히 맞기도 하는데, 카드 번호는 19 나 20 으로 시작하지 않는다. */
    private static final Pattern YEARS = Pattern.compile("(?:19|20)\\d{2}(?:[- ](?:19|20)\\d{2}){3}");

    private static final int[] RESIDENT_WEIGHTS = {2, 3, 4, 5, 6, 7, 8, 9, 2, 3, 4, 5};
    private static final int ACCOUNT_MIN_DIGITS = 10;
    private static final int ACCOUNT_MAX_DIGITS = 14;
    private static final int MAX_MONTH = 12;
    private static final int MAX_DAY = 31;


    /** 글에 개인 식별 값 형식이 있는가. */
    public static boolean found(String text) {
        return text != null && !mask(text).equals(text);
    }


    /** 개인 식별 값 형식에 걸린 부분만 {@link #HIDDEN} 으로 바꾼다. null 은 null 이다. */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String masked = maskCommon(text, PersonalDataPatterns::resident, match -> luhn(digits(match.group())));
        return replace(ACCOUNT, masked, match -> {
            int count = digits(match.group()).length();
            return count >= ACCOUNT_MIN_DIGITS && count <= ACCOUNT_MAX_DIGITS;
        });
    }


    /** 계좌 낱말이나 은행 이름 뒤의 숫자열을 가린다. 낱말은 남긴다. JSON 으로 다시 쓴 실패 인자 글에만 쓴다. */
    static String maskAccountAfterWord(String text) {
        return ACCOUNT_AFTER_WORD.matcher(text).replaceAll(match -> Matcher.quoteReplacement(match.group(1) + HIDDEN));
    }


    /**
     * 화면의 글 칸에서 연락처와 식별 번호를 가린다. 읽은 값이 모델에 그대로 가므로 붙여 쓴 주민등록번호는 검증 숫자가 틀려도 가리고, 상품 바코드와 연도 나열만 남긴다. 연도 나열도 잡을 수 있는 계좌 형식은 적용하지
     * 않는다. 브라우저의 읽기 식({@code page-read.ts})이 같은 기준을 쓴다.
     */
    public static String maskFieldText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return maskCommon(text, match -> residentDate(match) && (resident(match) || !barcode(digits(match.group()))),
            match -> !YEARS.matcher(match.group()).matches() && luhn(digits(match.group())));
    }


    private static String maskCommon(String text, Predicate<MatchResult> resident, Predicate<MatchResult> card) {
        String masked = replace(EMAIL, text, match -> true);
        masked = replace(RESIDENT, masked, resident);
        masked = replace(CARD, masked, card);
        masked = replace(MOBILE, masked, match -> true);
        return replace(LANDLINE, masked, match -> true);
    }


    private static String replace(Pattern pattern, String text, Predicate<MatchResult> accept) {
        Matcher matcher = pattern.matcher(text);
        return matcher.replaceAll(match -> Matcher.quoteReplacement(accept.test(match) ? HIDDEN : match.group()));
    }


    private static boolean residentDate(MatchResult match) {
        int month = Integer.parseInt(match.group(2));
        int day = Integer.parseInt(match.group(3));
        return month >= 1 && month <= MAX_MONTH && day >= 1 && day <= MAX_DAY;
    }


    /** 한국 상품 바코드(EAN-13)다. 880 으로 시작하고 검증 숫자가 맞는다. */
    private static boolean barcode(String number) {
        int sum = 0;
        for (int i = 0; i < number.length(); i++) {
            sum += (number.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return number.startsWith("880") && sum % 10 == 0;
    }


    private static boolean resident(MatchResult match) {
        if (!residentDate(match)) {
            return false;
        }
        if (!match.group(4).isEmpty()) {
            return true;
        }
        String number = digits(match.group());
        int sum = 0;
        for (int i = 0; i < RESIDENT_WEIGHTS.length; i++) {
            sum += (number.charAt(i) - '0') * RESIDENT_WEIGHTS[i];
        }
        return (11 - sum % 11) % 10 == number.charAt(RESIDENT_WEIGHTS.length) - '0';
    }


    private static boolean luhn(String number) {
        int sum = 0;
        boolean twice = false;
        for (int i = number.length() - 1; i >= 0; i--) {
            int digit = number.charAt(i) - '0';
            if (twice) {
                digit *= 2;
                if (digit > 9) {
                    digit -= 9;
                }
            }
            sum += digit;
            twice = !twice;
        }
        return sum % 10 == 0;
    }


    private static String digits(String text) {
        return text.replaceAll("\\D", "");
    }
}
