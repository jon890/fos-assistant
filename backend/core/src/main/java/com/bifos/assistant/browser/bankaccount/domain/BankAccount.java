package com.bifos.assistant.browser.bankaccount.domain;

import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 저장한 계좌 하나다. 번호는 숫자만 있는 바이트이고 글로 만들지 않는다. {@link #toString()} 은 값을 내지 않고, 다 쓴 쪽이 {@link #wipe()} 로 지운다.
 *
 * @param id 서버가 만든 임의 글자
 * @param holder 예금주. 적지 않았으면 빈 글이다
 */
public record BankAccount(String id, AccountOwner owner, String holder, String bank, String nickname, byte[] number) {


    /** 번호의 자릿수다. 15자리와 16자리인 카드 번호가 들어오지 않게 한다. */
    public static final int MIN_DIGITS = 7;
    public static final int MAX_DIGITS = 14;
    private static final int LAST = 4;

    /** 비서와 화면에 보이는 유일한 번호 조각이다. */
    public String last4() {
        return last4(number);
    }


    public static String last4(byte[] number) {
        return new String(number, number.length - LAST, LAST, StandardCharsets.US_ASCII);
    }


    /** 빈칸만 다른 별명은 같은 별명으로 본다. */
    boolean sameNickname(String other) {
        return sameNickname(nickname, other);
    }


    public static boolean sameNickname(String one, String other) {
        return compact(one).equals(compact(other));
    }


    void wipe() {
        Arrays.fill(number, (byte)0);
    }


    private static String compact(String text) {
        return text.replaceAll("[\\s\\p{Z}]", "");
    }


    @Override
    public String toString() {
        return "BankAccount[값 숨김]";
    }
}
