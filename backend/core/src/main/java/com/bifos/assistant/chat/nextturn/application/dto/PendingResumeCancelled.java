package com.bifos.assistant.chat.nextturn.application.dto;

import com.bifos.assistant.chat.conversation.domain.ResumeRef;

/**
 * 아침 브리핑의 [이어 하기] 로 넣은 대기 글을 사용자가 취소했다. {@code task} 가 받아 그 항목의 이어 하기 표시를 비워 다시 누를 수 있게 한다
 * (resume-yesterday 설계 「다시 시키기(PR2)」 7번). 줄을 바꾼 트랜잭션이 끝난 뒤 낸다.
 *
 * @param conversationId 대기 줄의 대화 번호
 * @param userId 대화 주인
 * @param resume 취소한 글의 브리핑 답과 항목
 */
public record PendingResumeCancelled(Long conversationId, Long userId, ResumeRef resume) {
}
