package com.bifos.assistant.chat.turn.application.port;

import java.util.Collection;
import java.util.Set;

/**
 * 할 일들 가운데 아직 챙기는 것만 고르는 port 다(docs/features/proactive/attention/flow.md). {@code chat} 은 할 일을 저장하는 곳을 모르므로 {@code followup}
 * 이 구현한다.
 */
public interface OpenFollowUps {

    /**
     * @param userId 할 일의 주인. 다른 사용자의 할 일은 빠진다
     * @param publicIds 할 일의 공개 식별자들
     * @return 그 가운데 챙기는 할 일의 공개 식별자. 끝났거나 지워진 것은 없다
     */
    Set<String> openAmong(Long userId, Collection<String> publicIds);
}
