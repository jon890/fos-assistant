package com.bifos.assistant.memory.domain;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 요청해도 기억하지 않는 비밀값의 모양이다(ADR-20261204 / memory-auto-save). 신분번호, 계좌와 카드 번호, 비밀번호와 PIN 만 본다. 전화번호, 주소,
 * 회원번호는 비밀값이 아니므로 모양이 겹치지 않게 둔다(기억 저장 기준 스펙 DECISION43). 판정 표의 원본은 이 클래스다.
 *
 * <p>지시가 모델에게 같은 규칙을 알리고, 이 검사는 모델이 놓친 경우를 막는 마지막 자리다. 사람이 화면에서 쓰는 글은 보지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemorySecrets {

    /** 주민등록번호와 외국인등록번호. 생년월일 6자리, 선택 하이픈, 성별 자리 1부터 8, 6자리. */
    private static final Pattern RESIDENT = Pattern.compile("(?<!\\d)\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])-?[1-8]\\d{6}(?!\\d)");
    /** 운전면허번호. */
    private static final Pattern DRIVER = Pattern.compile("(?<!\\d)\\d{2}-\\d{2}-\\d{6}-\\d{2}(?!\\d)");
    /** "여권" 낱말 근처의 영문 한두 자와 숫자 7자리나 8자리. */
    private static final Pattern PASSPORT = Pattern.compile("여권[^\\n]{0,20}?(?<![A-Za-z])[A-Za-z]{1,2}\\d{7,8}(?!\\d)");
    /** 카드 번호 후보. 공백과 하이픈을 뺀 13자리부터 19자리이고 Luhn 검사를 통과해야 한다. */
    private static final Pattern CARD = Pattern.compile("(?<!\\d)\\d(?:[ -]?\\d){12,18}(?!\\d)");
    /** 계좌 낱말과 은행 이름 근처의 하이픈을 포함한 숫자. 숫자가 10자리 이상이어야 한다. */
    private static final Pattern ACCOUNT = Pattern.compile("(계좌|통장|은행|뱅크|농협|우체국|새마을금고)[^\\n\\d]{0,15}(\\d[\\d-]{8,}\\d)");
    /**
     * 비밀번호와 PIN 이름 뒤에 구분 표지와 값이 온다. 값은 한글이 아닌 4자 이상이라 「비밀번호는 바꿨어」 는 걸리지 않는다. 「암호」 는 낱말 하나일 때만 보아
     * 「암호화」, 「암호화폐」 는 걸리지 않는다.
     */
    private static final List<Pattern> PASSWORDS = List.of(
        Pattern.compile("(비밀번호|비번|패스워드|핀번호)\\s*(?:[:=]|는|은|이)\\s*[^\\s가-힣]{4,}"),
        Pattern.compile("(?i)\\b(password|pin)\\b\\s*(?:[:=]|는|은|이)\\s*[^\\s가-힣]{4,}"),
        Pattern.compile("(?<![가-힣])암호\\s*(?:[:=]|는|은|이)\\s*[^\\s가-힣]{4,}"));
    private static final int ACCOUNT_DIGITS_MIN = 10;


    /** 글 가운데 하나라도 비밀값 모양을 담고 있는가. null 은 건너뛴다. */
    public static boolean present(String... texts) {
        for (String text : texts) {
            if (text != null && present(text)) {
                return true;
            }
        }
        return false;
    }


    private static boolean present(String text) {
        if (RESIDENT.matcher(text).find() || DRIVER.matcher(text).find() || PASSPORT.matcher(text).find()) {
            return true;
        }
        if (PASSWORDS.stream().anyMatch(pattern -> pattern.matcher(text).find())) {
            return true;
        }
        Matcher account = ACCOUNT.matcher(text);
        while (account.find()) {
            if (account.group(2).replace("-", "").length() >= ACCOUNT_DIGITS_MIN) {
                return true;
            }
        }
        Matcher card = CARD.matcher(text);
        while (card.find()) {
            if (luhn(card.group().replaceAll("[ -]", ""))) {
                return true;
            }
        }
        return false;
    }


    private static boolean luhn(String digits) {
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
