package com.bifos.assistant.chat.conversation.application.port;

import com.bifos.assistant.chat.conversation.application.dto.TaskLabel;
import java.util.Collection;
import java.util.Map;

/**
 * 배포 전에 예약 작업이 만든 옛 작업 대화의 작업 이름을 알려 준다. 새 발화는 기본 대화에서 돌아 작업 대화를 만들지 않는다(ADR-20261130 / room-results).
 *
 * <p>{@code chat} 은 작업을 모른다. 구현은 작업 쪽이 갖고, 대화 목록은 이 port 로 작업 이름을 읽는다. 구현이 없어도 대화
 * 목록은 돈다. 그때는 작업 칸이 비어 있다.
 */
public interface ConversationTaskLabels {

    /**
     * 작업 번호마다 공개 식별자와 이름이다. 지운 작업도 돌려준다. 없는 번호는 빠진다.
     *
     * @param taskIds 대화의 {@code task_id} 들
     */
    Map<Long, TaskLabel> labelsOf(Collection<Long> taskIds);
}
