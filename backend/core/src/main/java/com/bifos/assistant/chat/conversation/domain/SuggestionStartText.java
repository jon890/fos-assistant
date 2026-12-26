package com.bifos.assistant.chat.conversation.domain;

import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 비서의 제안으로 시작한 사용자 글의 머리다. 첫 줄이 {@link #HEAD}, 둘째 줄이 근거, 셋째 줄이 빈 줄이고 그 아래가 목표 글이다
 * (docs/features/agent/task-catalog/design.md 의 「근거를 보이는 제안(PR5, PR6)」 의 시작한 말풍선). 글은 웹의 {@code startText} 가 만든다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SuggestionStartText {

    public static final String HEAD = "비서의 제안";

    private static final Pattern OPENING = Pattern.compile("\\A" + HEAD + "\n[^\n]*\\S[^\n]*\n\n(?=[\\s\\S]*\\S)");


    /** 글에서 일의 이름이나 요약을 뽑을 때 쓴다. 머리와 근거를 떼어 목표 글부터 돌려주고, 그 꼴이 아니면 받은 그대로다. */
    public static String withoutHead(String content) {
        return OPENING.matcher(content).replaceFirst("");
    }
}
