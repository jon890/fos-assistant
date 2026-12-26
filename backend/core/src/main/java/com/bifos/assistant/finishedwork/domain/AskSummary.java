package com.bifos.assistant.finishedwork.domain;

import com.bifos.assistant.chat.conversation.domain.SuggestionStartText;
import java.util.List;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 사용자가 직접 쓴 부탁을 완료한 일 줄에 보일 한두 줄로 줄인다. 줄바꿈과 이어진 공백은 한 칸이 되고 한도는 결과 한 줄과 같다(todo-screen 스펙 DECISION25). 비서의 제안으로 시작한 글은 목표 글부터 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AskSummary {
    /** @return 줄인 글. 쓴 글이 없으면 null */
    public static String of(List<String> typed) {
        String text = typed.stream().map(SuggestionStartText::withoutHead).collect(Collectors.joining(" ")).replaceAll("\\s+", " ").strip();
        return text.isEmpty() ? null : FirstSentence.clip(text);
    }
}
