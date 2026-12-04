package com.bifos.assistant.shared.util;

import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 이름 뒤에 받침에 맞는 조사를 붙인다. 화면의 {@code web/src/lib/korean-particle.ts} 와 같은 규칙이다(한글 받침, 영어로 읽을 때의 끝 자음,
 * 한국어로 읽을 때의 숫자).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class KoreanParticles {

    /** 영어로 읽을 때 받침처럼 끝나는 글자다. 「Gmail 을」, 「Notion 을」 */
    private static final Pattern CLOSED_LATIN = Pattern.compile("[bcdgjklmnpqrstvxzBCDGJKLMNPQRSTVXZ]");

    /** 영어 글자다. 위 묶음에 들지 않으면 받침이 없는 것으로 읽는다. 「Kakao 를」 */
    private static final Pattern LATIN = Pattern.compile("[a-zA-Z]");

    /** 한국어로 읽을 때 받침이 있는 숫자다. 영, 일, 삼, 육, 칠, 팔, 십 */
    private static final Pattern CLOSED_DIGIT = Pattern.compile("[013678]");

    private static final Pattern DIGIT = Pattern.compile("[0-9]");


    /** 끝 글자가 한글 음절인가. */
    public static boolean endsWithHangul(String word) {
        if (word == null || word.isEmpty()) {
            return false;
        }
        char last = word.charAt(word.length() - 1);
        return last >= '가' && last <= '힣';
    }


    /** 끝 글자에 받침이 있으면 참, 없으면 거짓이다. 한글, 영어, 숫자가 아닌 글자로 끝나거나 비었으면 모르므로 null 이다. */
    public static Boolean closed(String word) {
        if (word == null || word.isEmpty()) {
            return null;
        }
        if (endsWithHangul(word)) {
            return (word.charAt(word.length() - 1) - '가') % 28 != 0;
        }
        String last = word.substring(word.length() - 1);
        if (LATIN.matcher(last).matches()) {
            return CLOSED_LATIN.matcher(last).matches();
        }
        if (DIGIT.matcher(last).matches()) {
            return CLOSED_DIGIT.matcher(last).matches();
        }
        return null;
    }


    /**
     * 이름 뒤에 조사를 붙인다. {@code closedParticle} 은 받침이 있을 때(「을」), {@code openParticle} 은 없을 때(「를」)다. 한글로 끝나는 이름은
     * 바로 붙이고, 한글이 아닌 글자로 끝나면 한 칸 띄운다(「네이버 쇼핑을」, 「Gmail 을」). 받침을 모르면 「을(를)」 처럼 둘 다 쓴다.
     */
    public static String attach(String word, String closedParticle, String openParticle) {
        Boolean closed = closed(word);
        String particle = closed == null ? closedParticle + "(" + openParticle + ")" : closed ? closedParticle : openParticle;
        return word + (endsWithHangul(word) ? "" : " ") + particle;
    }
}
