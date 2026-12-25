package com.bifos.assistant.chat.turn.application.dto;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * 할 일의 「지금 하기」 로 보낸 사용자 메시지 하나와 그 메시지가 시작한 할 일들이다. 글은 로그에 남기지 않는다.
 *
 * @param messageId 시작 글이 든 사용자 메시지
 * @param sentAt 그 메시지를 저장한 시각
 * @param texts 할 일의 공개 식별자마다 그 할 일이 보낸 글이다. 보낸 순서다. 합친 글의 경계가 맞지 않아 나누지 못했으면 모두 빈 글이다
 * @param merged 여러 글이 한 메시지로 합쳐졌는가. 참이면 결과가 어느 글의 것인지 서버가 모른다
 */
public record StartedMessage(Long messageId, Instant sentAt, Map<String, String> texts, boolean merged) {

    /** 그 메시지가 시작한 할 일들의 공개 식별자다. */
    public Set<String> followUps() {
        return texts.keySet();
    }


    /** 시작 글이 로그에 남지 않게 번호와 수만 낸다. */
    @Override
    public String toString() {
        return "StartedMessage[messageId=" + messageId + ", followUps=" + texts.size() + ", merged=" + merged + "]";
    }
}
