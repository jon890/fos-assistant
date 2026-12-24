package com.bifos.assistant.chat.search.application.dto;

/**
 * 찾은 줄에 있던 첨부의 종류와 수다. 이름과 내용은 담지 않는다.
 *
 * @param kind {@code photo} 나 {@code document}
 * @param available 아직 볼 수 있는가. 보관 기간이 지났거나 지웠으면 거짓이다
 */
public record PastAttachment(String kind, long count, boolean available) {
}
