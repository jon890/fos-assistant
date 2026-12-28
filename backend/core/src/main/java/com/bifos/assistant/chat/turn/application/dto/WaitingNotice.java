package com.bifos.assistant.chat.turn.application.dto;

import java.util.List;
import java.util.UUID;

/**
 * 연결 준비를 기다리던 일을 비서에게 알리는 구역이다.
 *
 * @param text turn 입력 앞에 넣을 글
 * @param handoffIds 이 글이 알리는 카드의 공개 번호. 비서가 이 글을 받으면 이 카드들의 기다림만 끝낸다
 * @param preparingIds 그 가운데 아직 쓸 수 없지만 준비될 수 있는 카드의 공개 번호. 비서가 준비 뒤에 이어 가기로 정할 수 있다
 */
public record WaitingNotice(String text, List<UUID> handoffIds, List<UUID> preparingIds) {

    public WaitingNotice {
        handoffIds = List.copyOf(handoffIds);
        preparingIds = List.copyOf(preparingIds);
    }
}
