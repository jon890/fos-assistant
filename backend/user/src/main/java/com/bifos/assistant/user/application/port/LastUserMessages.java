package com.bifos.assistant.user.application.port;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;

/** 사용자가 보낸 마지막 대화 시각을 알려 준다. 대화를 가진 {@code chat} 이 구현한다. */
public interface LastUserMessages {

    /** 사용자 번호에서 시각으로 가는 표다. 보낸 적이 없는 사용자는 들지 않는다. */
    Map<Long, Instant> lastMessageAt(Collection<Long> userIds);
}
