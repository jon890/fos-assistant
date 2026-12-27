package com.bifos.assistant.chat.modelchoice.application.dto;

import java.time.Instant;

/**
 * 오늘 공용 한도를 다 쓴 사용자의 새 부탁이 자기 구독으로 넘어갔다. 넘어갈 때마다 나고, 하루 한 번만 알리는 일은 받는 쪽이 한다.
 *
 * @param resetsAt 판정할 때 본 한도가 다시 채워지는 때. 어느 날의 한도인지를 이것으로 안다
 */
public record SharedQuotaSwitched(Long userId, Instant resetsAt) {
}
