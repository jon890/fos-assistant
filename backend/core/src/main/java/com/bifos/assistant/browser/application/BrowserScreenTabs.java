package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.CdpTarget;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 화면의 탭 목록을 다루는 값 함수다. {@code tabs} 사건의 본문을 정한다. {@link BrowserScreenSession} 이 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BrowserScreenTabs {

    /** {@code tabs} 사건의 본문이다. 탭마다 지금 붙은 탭인지({@code active})와 에이전트가 쥐었는지({@code agent})를 싣는다. */
    static List<Map<String, Object>> views(List<CdpTarget> tabs, String current, Set<String> agent) {
        List<Map<String, Object>> views = new ArrayList<>();
        for (CdpTarget tab : tabs) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", tab.id());
            view.put("title", tab.title());
            view.put("url", tab.url());
            view.put("active", tab.id().equals(current));
            view.put("agent", agent.contains(tab.id()));
            views.add(view);
        }
        return views;
    }
}
