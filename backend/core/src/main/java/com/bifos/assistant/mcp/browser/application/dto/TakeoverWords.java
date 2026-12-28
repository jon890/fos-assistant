package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * 사용자가 구매 화면을 직접 하겠다고 했는지 볼 말 하나다.
 *
 * @param question 비서가 카드에서 물은 글. 대화에 쓴 글이면 비어 있다
 * @param picked 고르거나 쓴 글
 */
public record TakeoverWords(Instant at, String question, List<String> options, List<String> picked) {

    public static TakeoverWords written(Instant at, String text) {
        return new TakeoverWords(at, "", List.of(), List.of(text));
    }


    /** 답한 카드의 질문마다 하나다. */
    public static Stream<TakeoverWords> answered(Instant at, AskContent card) {
        return IntStream.range(0, card.questions().size()).mapToObj(index -> new TakeoverWords(at, card.questions().get(index).text(),
            card.questions().get(index).options().stream().map(AskContent.Option::label).toList(), card.answers().get(index)));
    }
}
