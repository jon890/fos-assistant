package com.bifos.assistant.memory.domain;

import java.text.Normalizer;
import java.time.Month;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 요청해도 기억하지 않는 비밀값의 모양이다(ADR-20261204 / memory-auto-save). 신분번호, 계좌와 카드 번호, 비밀번호와 PIN 만 본다. 전화번호, 주소,
 * 회원번호는 비밀값이 아니므로 모양이 겹치지 않게 둔다(기억 저장 기준 스펙 DECISION43). 판정 표의 원본은 이 클래스다.
 *
 * <p>글을 NFKC 로 바꿔 전각 숫자도 같은 숫자로 본다. 숫자 사이의 공백, 점, 하이픈은 구분 글자로 보고 빼서 자릿수와 모양을 본다.
 *
 * <p>지시가 모델에게 같은 규칙을 알리고, 이 검사는 모델이 놓친 경우를 막는 마지막 자리다. 사람이 화면에서 쓰는 글은 보지 않는다. 한글로 쓴 숫자(「일이삼사」)와
 * 낱말 없이 값만 준 비밀번호는 모양으로 가리지 못해 지시에 맡긴다. 감수할 위험이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemorySecrets {

    /** 숫자 한 묶음이다. 묶음 사이가 {@link #JOINER} 면 한 덩어리로 이어 본다. */
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    /** 숫자 묶음 사이의 구분이다. 공백 세 글자까지, 또는 점이나 하이픈과 그 앞뒤 공백. 복사하며 공백이 겹쳐도 한 번호로 본다. */
    private static final Pattern JOINER = Pattern.compile("\\s{1,3}|\\s*[.\\-]\\s*");
    /** 주민등록번호와 외국인등록번호. 생년월일 6자리, 성별 자리 1부터 8, 6자리를 구분을 뺀 13자리로 본다. */
    private static final Pattern RESIDENT = Pattern.compile("\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])[1-8]\\d{6}");
    /** 운전면허번호. 2, 2, 6, 2 자리가 구분으로 나뉜다. */
    private static final Pattern DRIVER = Pattern.compile("(?<!\\d)\\d{2}[\\s.\\-]\\d{2}[\\s.\\-]\\d{6}[\\s.\\-]\\d{2}(?!\\d)");
    /** "여권" 낱말 근처의 영문 한두 자와 숫자 7자리나 8자리. */
    private static final Pattern PASSPORT = Pattern.compile("여권[^\\n]{0,20}?(?<![A-Za-z])[A-Za-z]{1,2}\\s?\\d{7,8}(?!\\d)");
    /** 계좌 낱말과 은행 이름. 뒤 15자 안에 구분을 뺀 10자리 이상의 숫자 덩어리가 오면 계좌 번호다. {@link #DATE} 의 숫자는 세지 않는다. */
    private static final Pattern ACCOUNT_WORD = Pattern.compile("계좌|통장|은행|뱅크|농협|우체국|새마을금고");
    /** 전화번호 모양. 앞자리는 02 나 0 다음 두 자리(010, 031)다. 계좌 낱말 근처여도 계좌 번호로 보지 않는다. */
    private static final Pattern PHONE = Pattern.compile("(?:02|0[1-7]\\d)(?:\\s*[.\\-]\\s*|\\s{1,3})?\\d{3,4}(?:\\s*[.\\-]\\s*|\\s{1,3})?\\d{4}");
    /** 연월일이다. 연도는 1900년대와 2000년대의 네 자리이고 구분은 `2026-12-26`, `2026.12.26`, `2026. 12. 26` 처럼 한 가지다. */
    private static final String DAY = "(?:19|20)\\d{2}(?:-\\d{1,2}-|\\.\\d{1,2}\\.|\\. \\d{1,2}\\. )\\d{1,2}(?!\\d)";
    /** 날짜 뒤의 시각이다. `2026. 12. 26. 10:30` 처럼 날짜가 점으로 끝나도 잇는다. */
    private static final String TIME = "\\.?\\s{1,3}(?:[01]?\\d|2[0-3]):[0-5]\\d(?::[0-5]\\d)?(?!\\d)";
    private static final String RANGE = "\\s{1,3}-\\s{1,3}";
    /** 날짜 하나나 띄어 쓴 하이픈으로 두 날짜를 이은 기간. 앞뒤에 하이픈이나 점으로 다른 숫자가 이어지면 번호의 일부일 수 있어 날짜로 보지 않는다. */
    private static final Pattern DATE = Pattern.compile("(?<!\\d)(?<!\\d\\s{0,3}[.\\-]\\s{0,3})" + DAY + "(?:" + TIME + ")?(?:" + RANGE + DAY + "(?:" + TIME
        + ")?)?(?:(?<=:\\d{2})|(?!\\s*[.\\-]\\s*\\d))");
    private static final Pattern DAY_PARTS = Pattern.compile("(\\d{4})[.\\-] ?(\\d{1,2})[.\\-] ?(\\d{1,2})");
    /**
     * 비밀번호와 PIN 이름 뒤에 구분(공백, `:`, `=`, 조사, is)과 값이 온다. 값은 한글이 아닌 4자 이상이고 숫자나 기호를 하나 넣는다. 그래서 「비밀번호는
     * 바꿨어」 와 「password manager」 는 걸리지 않는다. 「핀」 과 「암호」 는 앞에 한글이 없는 낱말일 때만 보아 「핀란드」, 「암호화폐」 는 걸리지 않는다.
     */
    private static final List<Pattern> PASSWORDS = List.of(
        Pattern.compile("(?:비밀번호|비번|패스워드|핀번호|(?<![가-힣])핀|(?<![가-힣])암호)"
            + "\\s*(?:[:=]|는|은|이|가|을|를|is)?\\s*(?=[^\\s가-힣]*[^\\sA-Za-z가-힣])[^\\s가-힣]{4,}"),
        Pattern.compile("(?i)\\b(?:password|passcode|pin)\\b\\s*(?:[:=]|is|는|은|이|가|을|를)?\\s*(?=[^\\s가-힣]*[^\\sA-Za-z가-힣])[^\\s가-힣]{4,}"));
    private static final int ACCOUNT_DIGITS_MIN = 10;
    private static final int ACCOUNT_WINDOW = 15;
    private static final int CARD_DIGITS_MIN = 13;
    private static final int CARD_DIGITS_MAX = 19;
    private static final int CARD_GROUP_MIN = 3;
    private static final int RESIDENT_DIGITS = 13;


    /**
     * 글 가운데 하나라도 비밀값 모양을 담고 있는가. null 은 건너뛴다. 제목에 종류("비밀번호")를 쓰고 본문에 값을 쓴 경우도 막도록 글들을 이어 붙인 글도
     * 본다.
     */
    public static boolean present(String... texts) {
        StringBuilder joined = new StringBuilder();
        for (String text : texts) {
            if (text == null) {
                continue;
            }
            if (present(Normalizer.normalize(text, Normalizer.Form.NFKC))) {
                return true;
            }
            joined.append(text).append(' ');
        }
        return present(Normalizer.normalize(joined.toString(), Normalizer.Form.NFKC));
    }


    /** 비밀값 자리를 바꿀 글이다. */
    public static final String REDACTED = "[지움]";
    /** 지운 뒤 남은 글이 이것뿐이면 비밀값 밖에 남은 내용이 없다고 본다. 비밀값 이름, 번호라는 말, 조사, 구분 표지다. */
    private static final Pattern LEFTOVER = Pattern.compile(
        "\\[지움]|(?i:password|passcode|pin|is)|주민등록번호|주민번호|외국인등록번호|운전면허번호|운전면허|여권번호|여권|계좌번호|계좌|통장|은행|카드번호|카드"
            + "|비밀번호|비번|패스워드|핀번호|핀|암호|번호|내|제|의|는|은|이|가|을|를|[\\p{Punct}\\s\\u00B7]");
    /** 비밀번호 값만 고르는 끝부분이다. 이름과 구분은 남긴다. */
    private static final Pattern PASSWORD_VALUE = Pattern.compile("[^\\s가-힣]{4,}$");


    /**
     * 비밀값 자리를 {@link #REDACTED} 로 바꾼 글을 낸다. 하루 정리의 코드 단계가 이미 저장된 비밀값을 지운다(스펙 DECISION53). 글은 NFKC 로 바꾼 꼴로 낸다.
     * 비밀번호는 값만, 번호는 이어진 숫자 덩어리를 통째로 바꾸되 앞뒤에 붙은 날짜와 시각은 남긴다. null 은 null 이다.
     */
    public static String redact(String text) {
        if (text == null) {
            return null;
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        List<int[]> spans = new ArrayList<>();
        for (Pattern pattern : List.of(DRIVER, PASSPORT)) {
            Matcher found = pattern.matcher(normalized);
            while (found.find()) {
                spans.add(new int[] {found.start(), found.end()});
            }
        }
        for (Pattern pattern : PASSWORDS) {
            Matcher found = pattern.matcher(normalized);
            while (found.find()) {
                Matcher value = PASSWORD_VALUE.matcher(found.group());
                int start = value.find() ? found.start() + value.start() : found.start();
                spans.add(new int[] {start, found.end()});
            }
        }
        List<MatchResult> dates = dates(normalized);
        for (List<MatchResult> run : numberRuns(normalized, dates)) {
            if (numberSecret(normalized, run, dates)) {
                List<MatchResult> secret = withoutEdgeDates(run, dates);
                spans.add(new int[] {secret.getFirst().start(), secret.getLast().end()});
            }
        }
        if (spans.isEmpty()) {
            return normalized;
        }
        spans.sort((left, right) -> Integer.compare(left[0], right[0]));
        StringBuilder out = new StringBuilder();
        int at = 0;
        for (int[] span : spans) {
            if (span[1] <= at) {
                continue;
            }
            out.append(normalized, at, Math.max(at, span[0])).append(REDACTED);
            at = span[1];
        }
        return out.append(normalized.substring(at)).toString();
    }


    /** 비밀값을 지운 글에 비밀값 이름, 구분 표지, 공백, 문장 부호 밖에 남은 글자가 없는가. 글자 수로 정하지 않아 짧은 사실은 남는다. null 과 빈 글도 참이다. */
    public static boolean nothingLeft(String redacted) {
        return redacted == null || LEFTOVER.matcher(redacted).replaceAll("").isEmpty();
    }


    private static boolean present(String text) {
        if (DRIVER.matcher(text).find() || PASSPORT.matcher(text).find()) {
            return true;
        }
        if (PASSWORDS.stream().anyMatch(pattern -> pattern.matcher(text).find())) {
            return true;
        }
        List<MatchResult> dates = dates(text);
        return numberRuns(text, dates).stream().anyMatch(run -> numberSecret(text, run, dates));
    }


    /** 글 속 날짜와 기간이다. 달력에 없는 날이 들면 날짜로 보지 않는다. */
    private static List<MatchResult> dates(String text) {
        return DATE.matcher(text).results().filter(date -> DAY_PARTS.matcher(date.group()).results().allMatch(MemorySecrets::onCalendar)).toList();
    }


    private static boolean onCalendar(MatchResult day) {
        int month = Integer.parseInt(day.group(2));
        return month >= 1 && month <= Month.values().length
            && YearMonth.of(Integer.parseInt(day.group(1)), month).isValidDay(Integer.parseInt(day.group(3)));
    }


    /** 앞 자리부터 뒤 자리까지가 날짜 하나 안에 있는가. */
    private static boolean inDate(List<MatchResult> dates, int start, int end) {
        return dates.stream().anyMatch(date -> date.start() <= start && end <= date.end());
    }


    /**
     * 숫자 묶음을 구분으로 이어진 덩어리로 모은다. 정규식의 겹친 반복은 긴 숫자열에서 스택을 다 쓰므로 반복문으로 모은다. 날짜에 붙은 시각의 쌍점도 이어, 은행 이름과 계좌 번호 사이에
     * 날짜와 시각이 끼어도 한 덩어리로 본다.
     */
    private static List<List<MatchResult>> numberRuns(String text, List<MatchResult> dates) {
        List<List<MatchResult>> runs = new ArrayList<>();
        List<MatchResult> run = new ArrayList<>();
        Matcher digits = DIGITS.matcher(text);
        while (digits.find()) {
            if (!run.isEmpty() && !JOINER.matcher(text.substring(run.getLast().end(), digits.start())).matches()
                && !inDate(dates, run.getLast().start(), digits.end())) {
                runs.add(run);
                run = new ArrayList<>();
            }
            run.add(digits.toMatchResult());
        }
        if (!run.isEmpty()) {
            runs.add(run);
        }
        return runs;
    }


    /**
     * 덩어리 안에서 이어진 묶음들을 앞에서부터 하나씩 늘려 번호 후보로 본다. 카드 번호 뒤에 갱신 연도가 붙어도 그 앞 묶음들만으로 판정한다. 카드와 신분번호
     * 후보는 세 자리 이상의 묶음만 잇는다. 공백으로 늘어놓은 짧은 숫자 목록이 우연히 Luhn 을 통과하지 않게 한다.
     */
    private static boolean numberSecret(String text, List<MatchResult> run, List<MatchResult> dates) {
        return accountNumber(text, run, dates) || cardOrResident(run);
    }


    private static boolean cardOrResident(List<MatchResult> run) {
        for (int first = 0; first < run.size(); first++) {
            StringBuilder digits = new StringBuilder();
            boolean wide = true;
            for (int last = first; last < run.size(); last++) {
                String group = run.get(last).group();
                digits.append(group);
                wide &= group.length() >= CARD_GROUP_MIN;
                int length = digits.length();
                if (wide && length == RESIDENT_DIGITS && RESIDENT.matcher(digits).matches()) {
                    return true;
                }
                if (wide && length >= CARD_DIGITS_MIN && length <= CARD_DIGITS_MAX && luhn(digits)) {
                    return true;
                }
                if (length > CARD_DIGITS_MAX) {
                    break;
                }
            }
        }
        return false;
    }


    /** 비밀 번호가 든 덩어리에서 앞뒤에 붙은 날짜를 뺀다. 날짜의 연도까지 이어야 카드나 신분번호가 되면 번호의 일부가 남지 않게 그대로 둔다. */
    private static List<MatchResult> withoutEdgeDates(List<MatchResult> run, List<MatchResult> dates) {
        int from = 0;
        int to = run.size();
        while (from < to && inDate(dates, run.get(from).start(), run.get(from).end())) {
            from++;
        }
        while (to > from && inDate(dates, run.get(to - 1).start(), run.get(to - 1).end())) {
            to--;
        }
        List<MatchResult> trimmed = run.subList(from, to);
        return trimmed.isEmpty() || cardOrResident(run) && !cardOrResident(trimmed) ? run : trimmed;
    }


    /** 덩어리 안에 계좌 번호가 있는가. 전화번호를 이루는 묶음에서 후보를 끊고, 날짜의 숫자는 자릿수로 세지 않는다. 계좌 낱말까지의 거리는 앞에 붙은 날짜부터 잰다. */
    private static boolean accountNumber(String text, List<MatchResult> run, List<MatchResult> dates) {
        boolean[] phone = phoneGroups(text, run);
        boolean[] dated = new boolean[run.size()];
        for (int each = 0; each < run.size(); each++) {
            dated[each] = inDate(dates, run.get(each).start(), run.get(each).end());
        }
        for (int first = 0; first < run.size(); first++) {
            int length = 0;
            for (int last = first; last < run.size() && !phone[last] && length < ACCOUNT_DIGITS_MIN; last++) {
                length += dated[last] ? 0 : run.get(last).group().length();
            }
            if (length >= ACCOUNT_DIGITS_MIN && nearAccountWord(text, run.get(first).start())) {
                return true;
            }
        }
        return false;
    }


    /** 전화번호 모양을 이루는 묶음 표시다. 묶음 하나에서 셋까지 이어 본다. */
    private static boolean[] phoneGroups(String text, List<MatchResult> run) {
        boolean[] phone = new boolean[run.size()];
        for (int first = 0; first < run.size(); first++) {
            for (int last = first; last < Math.min(run.size(), first + 3); last++) {
                if (PHONE.matcher(text.substring(run.get(first).start(), run.get(last).end())).matches()) {
                    for (int each = first; each <= last; each++) {
                        phone[each] = true;
                    }
                }
            }
        }
        return phone;
    }


    /** 번호 후보 앞 15자 안에 계좌 낱말이 있다. */
    private static boolean nearAccountWord(String text, int start) {
        Matcher word = ACCOUNT_WORD.matcher(text.substring(Math.max(0, start - ACCOUNT_WINDOW - 5), start));
        return word.find();
    }


    private static boolean luhn(CharSequence digits) {
        int sum = 0;
        boolean twice = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int digit = digits.charAt(i) - '0';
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
}
