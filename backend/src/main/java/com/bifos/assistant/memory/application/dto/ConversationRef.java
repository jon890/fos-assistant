package com.bifos.assistant.memory.application.dto;

import java.util.UUID;

/**
 * 출처 표시의 대화를 요청자가 화면에서 어떻게 여는지다. {@link com.bifos.assistant.memory.application.port.ConversationRefs} 가 낸다.
 *
 * @param chatId 대화 화면이 그리는 대화(기본 대화방)의 공개 식별자. 지난 대화처럼 대화 화면이 없으면 null 이고, 그때는 그 표시의 실행 기록 화면으로 연다
 */
public record ConversationRef(UUID chatId) {
}
