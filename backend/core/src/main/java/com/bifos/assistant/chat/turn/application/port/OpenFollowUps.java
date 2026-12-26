package com.bifos.assistant.chat.turn.application.port;

import java.util.Collection;
import java.util.Set;

/**
 * 할 일들 가운데 아직 챙기는 것과 대화의 답이 시작한 것을 고르는 port 다(docs/features/proactive/attention/flow.md). {@code chat} 은 할 일을 저장하는 곳을 모르므로 {@code followup}
 * 이 구현한다.
 */
public interface OpenFollowUps {

    /**
     * @param userId 할 일의 주인. 다른 사용자의 할 일은 빠진다
     * @param publicIds 할 일의 공개 식별자들
     * @return 그 가운데 챙기는 할 일의 공개 식별자. 끝났거나 지워진 것은 없다
     */
    Set<String> openAmong(Long userId, Collection<String> publicIds);


    /**
     * 사용자가 대화에서 부탁해 그 답들이 시작한 할 일이다. 사용자가 되돌린 것은 없다. 이미 끝난 할 일은 들어 있다.
     *
     * @param rootExecutionIds 답의 루트 실행 번호들
     * @return 할 일의 공개 식별자
     */
    Set<String> startedInChat(Long userId, Long conversationId, Collection<Long> rootExecutionIds);
}
