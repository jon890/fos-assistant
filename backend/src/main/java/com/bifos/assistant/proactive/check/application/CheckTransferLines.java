package com.bifos.assistant.proactive.check.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 옮긴 줄의 첫 줄에 쓰는 낱말을 다듬는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class CheckTransferLines {

    private static final char HANGUL_FIRST = '가';
    private static final char HANGUL_LAST = '힣';
    private static final int FINAL_CONSONANTS = 28;


    /** 명사에 받침에 맞는 목적격 조사(을, 를)를 붙인다. 끝 글자가 한글이 아니면 「을(를)」 이다. 명사가 없으면 「소식을」 이다. */
    static String withObject(String noun) {
        if (noun == null || noun.isBlank()) {
            return "소식을";
        }
        char last = noun.charAt(noun.length() - 1);
        if (last < HANGUL_FIRST || last > HANGUL_LAST) {
            return noun + "을(를)";
        }
        return noun + ((last - HANGUL_FIRST) % FINAL_CONSONANTS == 0 ? "를" : "을");
    }
}
