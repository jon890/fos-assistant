package com.bifos.assistant.memory.domain;

import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 사람이 보낸 질문 원문에 기억을 지우라는 말이 있는지 본다. 대화의 기억 지우기는 이 말이 있을 때만 받는다(설계 DECISION8). 바깥 글이나
 * 맡긴 일에서 나온 지우라는 말로는 지우지 못하게 하는 마지막 자리이고, 받는 말의 모양은 이 클래스가 원본이다.
 *
 * <p>받는 말은 "기억" 과 같은 문장의 "지워", "지우", "삭제", "빼" 와 "잊어 줘", "잊어버려" 같은 "잊어" 꼴이다. 바로 뒤에 금지("지우지 마",
 * "잊어버리지 마")가 오면 받지 않는다. "해산물 빼고" 처럼 이어 주는 "빼고", "빼면" 은 지우라는 말로 보지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryForgetIntent {
    private static final Pattern SENTENCES = Pattern.compile("[.!?。\\n]+");
    private static final Pattern FORGET = Pattern.compile("잊어(버려|버리|줘|주|라|요)?");
    private static final Pattern ERASE = Pattern.compile("지워|지우|삭제|빼(?![고면서])");
    /** 동사 바로 뒤의 금지다. "지우지 마", "삭제하지 말아", "잊어버리지 마", "지우면 안 돼" 가 여기 걸린다. */
    private static final Pattern FORBIDDEN_AFTER = Pattern.compile("^[가-힣]{0,3}?(지\\s*(마|말)|면\\s*안)");


    /** 질문 원문에 기억을 지우라는 말이 있는가. 비었으면 거짓이다. */
    public static boolean present(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        for (String sentence : SENTENCES.split(Normalizer.normalize(question, Normalizer.Form.NFKC))) {
            if (asked(FORGET, sentence) || sentence.contains("기억") && asked(ERASE, sentence)) {
                return true;
            }
        }
        return false;
    }


    private static boolean asked(Pattern verb, String sentence) {
        Matcher found = verb.matcher(sentence);
        while (found.find()) {
            if (!FORBIDDEN_AFTER.matcher(sentence.substring(found.end())).find()) {
                return true;
            }
        }
        return false;
    }
}
