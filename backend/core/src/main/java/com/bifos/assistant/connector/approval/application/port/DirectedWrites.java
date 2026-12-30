package com.bifos.assistant.connector.approval.application.port;

import com.bifos.assistant.connector.approval.application.dto.DirectedGrant;
import java.util.Optional;

/**
 * 사용자가 예약 작업의 지시로 시킨 쓰기인지 묻는 길이다(docs/features/proactive/scheduled-write-permission/design.md 의 「판정」). 작업과 발화는
 * {@code task} 가 가지므로 그쪽이 구현한다.
 */
public interface DirectedWrites {

    /**
     * 그 실행이 도는 발화의 루트이고, 켜진 작업의 지금 지시가 그 도구를 시켰으면 그 작업이 정한 쓸 곳을 답한다. 아니면 빈 값이다. 호출마다 지금 상태를 새로 읽는다.
     *
     * @param executionId 도구를 부른 실행
     * @param hermesTool 도구의 등록 이름
     */
    Optional<DirectedGrant> grant(Long executionId, String hermesTool);
}
