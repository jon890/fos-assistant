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
 * <p>받는 말은 "기억" 과 같은 문장의 "지워", "지우", "삭제", "빼" 와 "잊어 줘", "잊어버려" 같은 "잊어" 꼴이다. 동사는 시키는 꼴("지워 줘",
 * "삭제해", "빼 주세요")이거나 문장 끝에 올 때만 받는다. 그래서 "잊어버렸어", "잊어서 미안", "빼먹었어", "해산물 빼고" 같은 말과 바로 뒤의
 * 금지("지우지 마", "잊어버리지 마")는 받지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryForgetIntent {
    private static final Pattern SENTENCES = Pattern.compile("[.!?。\\n]+");
    /** 시키는 꼴의 어미다. 뒤에 다른 한글이 바로 붙으면 받지 않는다. */
    private static final String ASK = "\\s*(?:줘요?|주세요|주라|줄래|버려(?:\\s*줘요?|요|라)?|버리세요|라)(?![가-힣])";
    /** 어미 없이 문장이 끝나는 꼴이다. "잊어", "기억에서 빼" 가 여기 걸린다. */
    private static final String END = "(?!\\s*[가-힣])";
    private static final Pattern FORGET = Pattern.compile("잊어(?:" + ASK + "|" + END + ")");
    private static final Pattern ERASE = Pattern.compile(
        "(?:지워|빼|삭제\\s*해)(?:" + ASK + "|\\s*요(?![가-힣])|" + END + ")|지우(?:세요|자|라)(?![가-힣])|삭제\\s*(?:하세요|하자|하라)(?![가-힣])");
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
