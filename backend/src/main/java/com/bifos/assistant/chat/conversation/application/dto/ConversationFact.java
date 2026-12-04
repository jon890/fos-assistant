package com.bifos.assistant.chat.conversation.application.dto;

import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import java.util.UUID;

/**
 * 대화 하나의 종류와 지운 여부다. 대화를 가리지 않고 사용자 단위로 모으는 읽기(완료한 일)가 줄의 갈 곳을 정할 때 쓴다.
 *
 * @param deleted 사람이 지웠거나 정리가 본문을 지운 대화인가
 */
public record ConversationFact(Long id, UUID publicId, ConversationPurpose purpose, boolean deleted) {

    /** 지우지 않은 기본 대화인가. 「대화에서 보기」 가 갈 수 있는 대화다. */
    public boolean liveRoom() {
        return purpose == ConversationPurpose.ROOM && !deleted;
    }


    /** 점검 대화(먼저 살펴보기)인가. 사람이 없는 일이다. */
    public boolean check() {
        return purpose != null && purpose.isCheck();
    }
}
