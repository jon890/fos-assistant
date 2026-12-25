package com.bifos.assistant.chat.turn.application.dto;

import java.time.Instant;
import java.util.Set;

/**
 * 결과를 전하거나 이어 가는 실행이 끝낼 수 있는 할 일들이다.
 *
 * @param followUps 그 일을 시작한 할 일의 공개 식별자. 이미 끝났거나 지워진 것도 들어 있다
 * @param since 가장 먼저 시작한 메시지의 시각. 바깥 글을 읽었는지 이때부터는 꼭 본다. 할 일이 없으면 null
 */
public record FinishableStarts(Set<String> followUps, Instant since) {

    public static final FinishableStarts NONE = new FinishableStarts(Set.of(), null);
}
