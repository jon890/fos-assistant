package com.bifos.assistant.memory.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 비서가 기억을 고치며 쓰는 "바뀐 점 한 줄" 의 모양이다. 대화의 고친 줄에 한 문장으로 보인다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryChangeNote {

    /** 글자 수의 상한이다. */
    public static final int MAX = 100;


    /** 줄바꿈과 겹친 빈칸을 빈칸 하나로 줄인다. 주지 않았거나 빈 글이면 null 이다. */
    public static String oneLine(String given) {
        String line = given == null ? "" : given.strip().replaceAll("\\s+", " ");
        return line.isEmpty() ? null : line;
    }


    public static boolean tooLong(String line) {
        return line != null && line.codePointCount(0, line.length()) > MAX;
    }
}
