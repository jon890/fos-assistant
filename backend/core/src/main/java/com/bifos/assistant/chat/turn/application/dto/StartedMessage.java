package com.bifos.assistant.chat.turn.application.dto;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 할 일의 「지금 하기」 로 보냈거나 제안과 같은 일을 부탁한 사용자 메시지 하나와 그 메시지에서 이어진 일이 시작한 할 일들이다. 글은 로그에 남기지 않는다.
 *
 * @param messageId 시작 글이 든 사용자 메시지
 * @param sentAt 그 메시지를 저장한 시각
 * @param texts 할 일의 공개 식별자마다 그 할 일이 보낸 글이다. 보낸 순서다. 합친 글의 경계가 맞지 않아 나누지 못했으면 모두 빈 글이다
 * @param merged 여러 글이 한 메시지로 합쳐졌거나 이어진 글이 다른 할 일을 더 시작했는가. 참이면 결과가 어느 글의 것인지 서버가 모른다
 */
public record StartedMessage(Long messageId, Instant sentAt, Map<String, String> texts, boolean merged) {

    /** 같은 시작 메시지로 이어지는 두 길의 할 일을 모은다. 메시지 번호는 이쪽 것이고, 보낸 때는 이른 쪽이다. */
    public StartedMessage with(StartedMessage other, boolean joined) {
        Map<String, String> all = new LinkedHashMap<>(texts);
        other.texts.forEach(all::putIfAbsent);
        return new StartedMessage(messageId, sentAt.isAfter(other.sentAt) ? other.sentAt : sentAt, all, merged || joined);
    }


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
