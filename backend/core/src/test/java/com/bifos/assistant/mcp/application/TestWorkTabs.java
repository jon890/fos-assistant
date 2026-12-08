package com.bifos.assistant.mcp.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.lock.application.dto.BrowserTabOpened;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.McpBrowserWorkTabs;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 탭 도구 테스트가 쓰는 비서 일의 탭이다. 탭 열기는 늘 새 탭이고 그 밖의 기록은 하지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestWorkTabs {

    /** 탭 열기를 {@link BrowserTabControl#open} 에 그대로 넘긴다. */
    public static McpBrowserWorkTabs passThrough(BrowserTabControl tabs) {
        McpBrowserWorkTabs workTabs = mock(McpBrowserWorkTabs.class);
        when(workTabs.open(any(McpCaller.class), anyString(), anyBoolean()))
            .thenAnswer(call -> tabs.open(((McpCaller)call.getArgument(0)).user().id(), call.getArgument(1), call.getArgument(2))
                .map(tab -> new BrowserTabOpened(tab, false)));
        return workTabs;
    }
}
