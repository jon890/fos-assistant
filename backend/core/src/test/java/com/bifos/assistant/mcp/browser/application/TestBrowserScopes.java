package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 브라우저 도구의 단위 테스트가 쓰는 범위 판정 대역이다. 어느 실행도 판정하지 않아 도구가 지금 그대로 돈다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestBrowserScopes {

    public static BriefingBrowserScope none() {
        BriefingBrowserScope scope = mock(BriefingBrowserScope.class);
        when(scope.access(any())).thenReturn(BrowserScopeAccess.NONE);
        return scope;
    }
}
