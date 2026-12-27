package com.bifos.assistant.memory.taskknowledge.application.dto;

import java.time.Instant;
import java.util.Set;

/**
 * 비서가 낸 고침이나 새 사이트 제안이다.
 *
 * @param root 실행 트리의 루트. 그 사이트에서 일했는지를 여기서 본다
 * @param conversationId 그 실행의 대화. 앞 답에서 읽은 제안의 표시를 이을 때 쓴다. 대화가 없으면 null 이다
 * @param readsSince 앞 답에서 읽은 제안을 이 시각부터 본다. 그 앞에 읽은 글은 지금 실행의 입력에 없다. null 이면 대화 전체다
 * @param reads 이 실행이 읽은 것으로 볼 참조. 카드를 마친 뒤 이어 간 실행이면 앞 실행의 것도 든다. 부르는 쪽이 정한다
 * @param spoken 사람이 직접 묻고 바깥 글을 읽지 않은 대화의 실행인가. 부르는 쪽이 실행 기록으로 판정한다. 브라우저 공통 요령에는 쓰지 않는다
 * @param unverified 비서가 이번에 화면에서 직접 확인하지 않은 내용이 들어 있다고 알렸는가
 */
public record ProposalRequest(Long root, Long conversationId, Instant readsSince, Set<String> reads, String site, String section, String content, boolean spoken,
    boolean unverified) {
}
