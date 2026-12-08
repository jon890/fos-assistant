package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;

/**
 * 사람이 가져가서 멈춘 비서 일의 「사람이 브라우저를 쓰는 중」 넘기기를 적는다(docs/features/browser/browser-lock/design.md 의 「가져오기와 멈춤」).
 * 넘기기는 {@code connector} 가 갖고 {@code mcp} 가 그 패키지보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface BrowserTakenNotices {

    /**
     * 그 실행의 일이 가져가서 멈췄다고 적는다. 한 실행 트리(하위 작업이면 그 하위 작업)에 열린 것은 하나만 둔다. 먼저 살펴보기 트리는 적지 않는다.
     *
     * @param tab 그 일이 쓰던 탭. 모르면 {@code null}
     */
    void record(AgentExecution caller, String tab);
}
