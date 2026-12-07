package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Collection;

/**
 * 같은 대화의 앞 turn 이 띄운 채 남은 로그인 카드를, 뒤 turn 이 같은 사이트를 쓰기 시작하면 이어 가지 않고 닫는다(docs/features/agent/multi-task-card/design.md
 * 의 「대화가 넘어간 로그인 카드」). 닫으면 그 카드가 쥔 브라우저 차례와 로그인 탭도 놓여 뒤 turn 과 그 turn 이 맡긴 일이 기다리지 않는다.
 *
 * <p>같은 사이트인지는 사이트 이름이 아니라 카드의 사이트 키(로그인 화면의 등록 도메인)로 정한다. 넘기기 줄은 {@code connector} 가 갖고 {@code mcp} 가 그보다
 * 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다. 어느 메서드도 예외를 내지 않는다. 닫지 못하면 부르는 도구는 그대로 간다.
 */
public interface EarlierLoginCards {

    /**
     * 그 실행이 그 주소(또는 호스트)의 사이트를 쓰기 시작했다. 같은 대화에서 다른 turn 트리의 비서 실행이 띄운 열린 로그인 카드 가운데 같은 사이트 키인 것을 닫는다.
     *
     * @param address 쓰려는 주소나 호스트. 비었거나 사이트를 알 수 없으면 아무것도 하지 않는다
     */
    void siteUsed(AgentExecution caller, String address);


    /**
     * 그 실행이 그 탭을 다시 쓰려 한다. 그 탭이 다른 turn 트리의 비서 실행이 띄운 열린 로그인 카드가 남긴 탭이면 그 카드를 닫는다. 사이트를 읽으려고 CDP 를
     * 부르지 않고 탭 번호만 맞춘다. 차례를 청하기 전에 부른다.
     */
    void tabUsed(AgentExecution caller, String tabId);


    /** 그 실행이 그 에이전트들에게 일을 맡긴다. 맡을 에이전트에 붙은 플러그인이 선언한 로그인 주소의 사이트마다 {@link #siteUsed} 와 같다. */
    void delegating(AgentExecution caller, Collection<String> agentCodes);
}
