package com.bifos.assistant.chat.turn.application.port;

import java.util.List;

/**
 * 예약 작업이 사람의 허용을 받아 부를 수 있는 연결 도구를 읽는 port 다. {@code chat} 은 플러그인 선언을 모르므로 {@code connector} 가 구현한다
 * (docs/features/proactive/scheduled-write-permission/design.md 의 "모델에게 주는 글").
 */
public interface ScheduledWriteTools {

    /** 그 사용자의 연결 가운데 그 에이전트에 붙어 쓸 수 있는 것의 열린 도구 이름이다. 모델이 부르는 등록 이름이고, 없거나 선언을 읽지 못했으면 비어 있다. */
    List<String> openTools(Long userId, Long agentId);
}
