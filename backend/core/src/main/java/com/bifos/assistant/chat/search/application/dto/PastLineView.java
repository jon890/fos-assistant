package com.bifos.assistant.chat.search.application.dto;

import java.time.ZonedDateTime;
import java.util.List;

/**
 * 비서에게 줄 지난 대화의 한 줄이다.
 *
 * @param at 서비스 시간대의 시각
 * @param text 발췌나 본문
 * @param cut 본문을 잘랐는가
 * @param link 화면에서 그 자리로 가는 링크. 화면에서 열리지 않는 대화면 null 이다
 */
public record PastLineView(
    long message, ZonedDateTime at, boolean fromUser, String text, boolean cut, List<PastAttachment> attachments, String link) {
}
