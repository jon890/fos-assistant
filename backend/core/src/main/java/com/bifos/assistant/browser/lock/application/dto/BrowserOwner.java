package com.bifos.assistant.browser.lock.application.dto;

/**
 * 브라우저를 지금 누가 조작하는가다(docs/features/browser/browser-lock/design.md 의 「주인 판정」). 사람만 원격 화면으로 입력할 수 있다.
 */
public enum BrowserOwner {
    /** 비서 일이 차례를 쥐었다. 가져올 수 있는 승인한 실행(글 저장 같은 플러그인 승인, 화면 조작 카드)도 여기 든다 */
    AGENT,
    /** 가져오기를 막는 승인한 실행(브라우저를 쓰는 구매, 금융)이 돈다 */
    APPROVED,
    /** 사람이 가져왔거나 비서가 넘기기 카드로 넘겨줬다 */
    HUMAN,
    /** 아무도 쓰지 않는다 */
    NONE;


    /** 사람의 원격 입력을 막는 주인인가. 사람만 입력한다. 아무도 쓰지 않을 때도 보기 전용이다(스펙 DECISION27). */
    public boolean blocksHuman() {
        return this != HUMAN;
    }


    /** 옛 화면의 「에이전트가 쥔 탭」 표시({@code tabs} 의 {@code agent})를 켜는 주인인가. 옛 웹은 이 표시로 막힌 띠를 그린다. */
    public boolean agentUses() {
        return this == AGENT || this == APPROVED;
    }
}
