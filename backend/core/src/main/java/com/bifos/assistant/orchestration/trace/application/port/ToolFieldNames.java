package com.bifos.assistant.orchestration.trace.application.port;

import java.util.Set;

/** Control Plane 의 도구가 입력 스키마에 선언한 칸 이름을 찾는다. 내용을 남기지 않는 도구의 실패 기록에 이 이름만 적는다. */
public interface ToolFieldNames {
    /**
     * @param toolName Hermes 가 보낸 등록 이름
     * @return 맨 바깥 칸의 이름. 도구를 찾지 못하면 빈 묶음이다
     */
    Set<String> of(String toolName);
}
