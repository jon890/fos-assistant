package com.bifos.assistant.chat.nextturn.application.dto;

import com.bifos.assistant.chat.conversation.domain.ResumeRef;

/**
 * 단추({@link ResumeRef})로 넣은 대기 글을 사용자가 취소했다. 종류마다 받는 쪽이 그 표시를 비워 다시 누를 수 있게 한다. 브리핑 항목은 {@code task}, 할 일 보드
 * 카드는 {@code taskcatalog}, 할 일은 {@code followup} 이 받는다(resume-yesterday 설계 「다시 시키기(PR2)」 7번). 줄을 바꾼 트랜잭션이 끝난 뒤 낸다.
 *
 * @param conversationId 대기 줄의 대화 번호
 * @param userId 대화 주인
 * @param resume 취소한 글의 출처
 */
public record PendingResumeCancelled(Long conversationId, Long userId, ResumeRef resume) {
}
