package com.bifos.assistant.mcp.browser.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;

/**
 * 같은 대화의 앞 답이 띄운 로그인 카드가 새 부탁에 브라우저 자리를 내준다(docs/features/browser/browser-lock/design.md 의 「새 부탁이 거두는 로그인 카드」).
 * 카드는 {@code connector} 가 갖고 {@code mcp} 는 구현한 쪽을 모르므로 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface EarlierLoginCards {

    /**
     * 브라우저를 막은 카드가 모두 이 대화의 앞 답이 띄웠고 사용자가 아직 손대지 않은 로그인 카드면 그 답에 자리를 내준다. 카드는 새 카드가 뜨거나 그 사이트의
     * 로그인이 확인될 때 닫히고, 그러지 않고 답이 끝나면 자리를 되찾는다. 다른 카드가 하나라도 함께 막으면 그대로 둔다.
     *
     * @param asker 사용자가 새로 보낸 글로 시작한 답
     * @return 자리를 내줘 차례를 다시 청해도 되는가
     */
    boolean yieldTo(AgentExecution asker);


    /** 자리를 받은 답이 그 사이트의 로그인을 확인했다. 같은 사이트의 앞 카드를 닫는다. */
    void signedIn(AgentExecution taker, String site);
}
