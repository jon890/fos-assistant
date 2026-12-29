package com.bifos.assistant.browser.application.dto;

/**
 * 탭을 넘겨받을 대화와 하위 작업이다. 서명한 호출의 실행에서 정하고 도구 인자로 받지 않는다.
 *
 * @param acting 구매가 아닌 화면 조작이 묻는가. 참이면 구매를 이어 가는 탭은 그대로 지키고, 비서가 떠난 만료된 결제 화면의 탭만 푼다
 */
public record BrowserTabScope(Long conversationId, Long subtaskId, boolean acting) {

    public BrowserTabScope(Long conversationId, Long subtaskId) {
        this(conversationId, subtaskId, false);
    }


    /** 같은 범위에서 구매가 아닌 화면 조작을 할 때의 범위다. */
    public BrowserTabScope forActs() {
        return new BrowserTabScope(conversationId, subtaskId, true);
    }
}
