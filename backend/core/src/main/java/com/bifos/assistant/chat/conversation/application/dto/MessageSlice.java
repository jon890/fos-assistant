package com.bifos.assistant.chat.conversation.application.dto;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import java.util.List;

/**
 * 대화 기록에서 읽은 한 범위다.
 *
 * @param messages 번호 오름차순의 줄. 단위와 그 앞 버전, 경계 묶음의 시작 줄을 담는다
 * @param hasOlder 이 범위보다 앞선 단위가 더 있다
 * @param hasNewer 이 범위보다 뒤의 단위가 더 있다
 */
public record MessageSlice(List<ChatMessage> messages, boolean hasOlder, boolean hasNewer) {
}
