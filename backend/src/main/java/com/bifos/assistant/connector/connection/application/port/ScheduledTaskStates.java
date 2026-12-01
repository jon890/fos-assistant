package com.bifos.assistant.connector.connection.application.port;

import com.bifos.assistant.connector.connection.application.dto.ScheduledTaskState;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;

/**
 * 연결 응답이 그 플러그인이 선언한 정기 작업의 지금 상태를 읽는다(docs/features/proactive/spending-review/design.md 의 「연결이 만든 작업의 수명」).
 * {@code connector} 가 {@code task} 보다 아래층이라 port 로 두고 위층이 구현한다. 저장하지 않고 읽을 때 계산한다.
 */
public interface ScheduledTaskStates {

    /** 선언 순서대로다. 줄이 없고 상한도 아니면 넣지 않는다. 카탈로그를 읽지 못하면 비어 있다. */
    List<ScheduledTaskState> of(CurrentUser user, String connectorId);
}
