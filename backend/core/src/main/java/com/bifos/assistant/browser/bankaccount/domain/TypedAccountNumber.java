package com.bifos.assistant.browser.bankaccount.domain;

import java.io.ByteArrayOutputStream;
import java.text.Normalizer;
import java.util.List;
import java.util.Optional;
import java.util.function.IntPredicate;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 사용자가 쓴 글에서 계좌번호 하나를 꺼낸다. 어디부터 어디까지가 번호인지 하나로 정하지 못하면 짐작하지 않는다. 규칙은 docs/features/memory/account-numbers/design.md 의
 * 「메시지에서 번호 꺼내기」 가 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TypedAccountNumber {

    /** 붙여 쓴 숫자와, 숫자 사이에 하이픈 하나만 있는 것을 한 덩어리로 본다. */
    private static final Pattern RUN = Pattern.compile("[0-9]+(?:-[0-9]+)*");


    /**
     * @param tail 번호의 뒤 네 자리
     * @return 숫자만 있는 바이트. 받은 쪽이 쓴 뒤 지운다. 없거나 하나로 정하지 못하면 빈 값이다
     */
    public static Optional<byte[]> find(String text, String tail) {
        String plain = Normalizer.normalize(text, Normalizer.Form.NFKC);
        List<MatchResult> found = RUN.matcher(plain).results().filter(run -> fits(plain, run, tail)).toList();
        return found.size() == 1 && standsAlone(plain, found.getFirst()) ? Optional.of(digits(plain, found.getFirst())) : Optional.empty();
    }


    private static boolean fits(String plain, MatchResult run, String tail) {
        byte[] digits = digits(plain, run);
        return digits.length >= BankAccount.MIN_DIGITS && digits.length <= BankAccount.MAX_DIGITS
            && IntStream.range(0, tail.length()).allMatch(at -> digits[digits.length - tail.length() + at] == tail.charAt(at));
    }


    private static byte[] digits(String plain, MatchResult run) {
        ByteArrayOutputStream digits = new ByteArrayOutputStream();
        plain.substring(run.start(), run.end()).chars().filter(each -> each != '-').forEach(digits::write);
        return digits.toByteArray();
    }


    /** 앞뒤의 다른 숫자와 사이에 글자가 있는가. 목록 번호나 빈칸으로 나눈 번호의 조각이 붙어 있으면 거짓이다. */
    private static boolean standsAlone(String plain, MatchResult run) {
        int[] before = new StringBuilder(plain.substring(0, run.start())).reverse().codePoints().toArray();
        int[] after = plain.substring(run.end()).codePoints().toArray();
        return letterComesFirst(before) && letterComesFirst(after);
    }


    private static boolean letterComesFirst(int[] outward) {
        IntPredicate digit = Character::isDigit;
        return IntStream.of(outward).filter(digit.or(AccountLabels::isLetter)).limit(1).noneMatch(digit);
    }
}
