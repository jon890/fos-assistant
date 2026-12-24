package com.bifos.assistant.browser.lock.application.dto;

/**
 * 브라우저를 지금 누가 조작하는가다(docs/features/browser/browser-lock/design.md 의 「주인 판정」). 사람만 원격 화면으로 입력할 수 있다.
 */
public enum BrowserOwner {
    /** 비서 일이 조작한다 */
    AGENT,
    /** 사람이 승인한 실행이 조작한다 */
    APPROVED,
    /** 비서가 카드로 넘겨줘 사람이 조작한다 */
    HUMAN,
    /** 아무도 쓰지 않는다 */
    NONE;


    /** 사람의 원격 입력을 막는 주인인가. 사람만 입력한다. 아무도 쓰지 않을 때도 보기 전용이다(스펙 DECISION27). */
    public boolean blocksHuman() {
        return this != HUMAN;
    }


    /** 비서 쪽(비서 일이나 승인한 실행)이 조작하는가. */
    public boolean agentUses() {
        return this == AGENT || this == APPROVED;
    }
}
