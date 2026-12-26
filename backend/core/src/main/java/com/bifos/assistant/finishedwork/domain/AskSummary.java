package com.bifos.assistant.finishedwork.domain;

import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 사용자가 직접 쓴 부탁을 완료한 일 줄에 보일 한두 줄로 줄인다. 줄바꿈과 이어진 공백은 한 칸이 된다(todo-screen 스펙 DECISION25). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AskSummary {
    /** 부탁한 말의 최대 글자 수다. 결과 한 줄과 같다. 화면은 이보다 짧아도 두 줄에서 자른다. */
    public static final int LIMIT = FirstSentence.LIMIT;


    /** @return 줄인 글. 쓴 글이 없으면 null */
    public static String of(List<String> typed) {
        String text = String.join(" ", typed).replaceAll("\\s+", " ").strip();
        if (text.isEmpty()) {
            return null;
        }
        return text.codePointCount(0, text.length()) <= LIMIT ? text
            : text.substring(0, text.offsetByCodePoints(0, LIMIT)).stripTrailing() + "…";
    }
}
