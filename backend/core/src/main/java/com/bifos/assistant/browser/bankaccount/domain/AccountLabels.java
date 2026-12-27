package com.bifos.assistant.browser.bankaccount.domain;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.lang.Character.UnicodeScript;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Objects;
import java.util.stream.IntStream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 목록과 비서에게 그대로 보이는 이름표(예금주, 은행, 별명)에 계좌번호가 들어가지 않게 한다. 검사할 때만 글을 바꾸고 저장하는 값은 그대로 둔다. 막지 않는 모양은
 * docs/features/memory/account-numbers/design.md 의 「이름표에 번호 넣지 않기」 가 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AccountLabels {

    /** 여덟 자리인 날짜는 받는다. */
    private static final int MIN_NUMBER_DIGITS = 9;
    private static final String LETTER = " ";


    /**
     * 저장할 모습의 계좌를 본다.
     *
     * @throws ApiException 이름표에 번호로 보이는 숫자나 그 계좌의 번호가 있을 때. 메시지에 받은 값은 없다
     */
    public static BankAccount requireNoNumber(BankAccount account) {
        requireNoNumber(account.number(), account.holder(), account.bank(), account.nickname());
        return account;
    }


    /**
     * 아직 저장하지 않은 이름표를 본다. 주지 않은 이름표는 null 이다.
     *
     * @param number 그 계좌의 번호. 아직 모르면 null 이고 번호로 보이는 숫자만 본다
     * @throws ApiException {@link #requireNoNumber(BankAccount)} 와 같다
     */
    public static void requireNoNumber(byte @Nullable [] number, @Nullable String... labels) {
        if (Arrays.stream(labels).filter(Objects::nonNull).anyMatch(label -> holdsNumber(label, number))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "예금주, 은행, 별명은 목록에 그대로 보여서 계좌번호를 적을 수 없어요. 번호는 번호 칸에만 적어 주세요.");
        }
    }


    private static boolean holdsNumber(String label, byte @Nullable [] number) {
        StringBuilder digits = new StringBuilder();
        Normalizer.normalize(label, Normalizer.Form.NFKC).codePoints().forEach(each -> {
            if (Character.isDigit(each)) {
                digits.append(Character.digit(each, 10));
            } else if (isLetter(each)) {
                digits.append(LETTER);
            }
        });
        return Arrays.stream(digits.toString().split(LETTER)).map(run -> run.getBytes(StandardCharsets.US_ASCII))
            .anyMatch(run -> run.length >= MIN_NUMBER_DIGITS || number != null && contains(run, number));
    }


    /** 한글과 영문만 숫자를 끊는다. 한글 글자로 분류되지만 보이지 않는 채움 글자(U+115F, U+1160)는 끊지 않는다. */
    static boolean isLetter(int codePoint) {
        UnicodeScript script = UnicodeScript.of(codePoint);
        return Character.isLetter(codePoint) && (script == UnicodeScript.HANGUL || script == UnicodeScript.LATIN) && codePoint != 0x115F && codePoint != 0x1160;
    }


    private static boolean contains(byte[] run, byte[] number) {
        return IntStream.rangeClosed(0, run.length - number.length).anyMatch(from -> Arrays.equals(run, from, from + number.length, number, 0, number.length));
    }
}
