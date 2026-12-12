package com.bifos.assistant.mcp.browser.application.dto;

import java.util.Map;

/**
 * 브라우저 도구 한 호출의 범위 판정이다(docs/features/proactive/briefing-personalization/design.md 의 「브리핑 트리의 브라우저 경계(PR3)」).
 *
 * @param refusal 범위가 없는 트리의 거절 결과. 없으면 null
 * @param root 범위가 있는 루트의 상태. 없으면 null
 */
public record BrowserScopeAccess(Map<String, Object> refusal, BrowserScopeRoot root) {

    /** 판정하지 않는 실행이다. 지금 그대로 둔다. */
    public static final BrowserScopeAccess NONE = new BrowserScopeAccess(null, null);


    public static BrowserScopeAccess refused(Map<String, Object> refusal) {
        return new BrowserScopeAccess(refusal, null);
    }


    public static BrowserScopeAccess scoped(BrowserScopeRoot root) {
        return new BrowserScopeAccess(null, root);
    }


    public boolean scoped() {
        return root != null;
    }
}
