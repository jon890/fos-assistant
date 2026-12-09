package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.login.domain.LoginSites;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 화면의 탭 목록과 지금 화면을 다루는 값 함수다. {@code tabs} 와 {@code screen} 사건의 본문을 정한다. {@link BrowserScreenSession} 이 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BrowserScreenTabs {

    /**
     * {@code tabs} 사건의 본문이다. 탭마다 지금 붙은 탭인지({@code active}), 에이전트가 쥐었는지({@code agent}), 주소의 등록 도메인({@code site})을 둔다.
     * {@code site} 는 넘겨받은 화면이 가짜 페이지를 알아보게 보이는 사이트 주소이고, IP 주소처럼 정하지 못하면 null 이다(docs/features/browser/handoff-screen/
     * design.md 의 「서버의 비서 글(3번)」 5, DECISION7, DECISION10).
     */
    static List<Map<String, Object>> views(List<CdpTarget> tabs, String current, Set<String> agent) {
        List<Map<String, Object>> views = new ArrayList<>();
        for (CdpTarget tab : tabs) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", tab.id());
            view.put("title", tab.title());
            view.put("url", tab.url());
            view.put("active", tab.id().equals(current));
            view.put("agent", agent.contains(tab.id()));
            view.put("site", LoginSites.urlSite(tab.url()).orElse(null));
            views.add(view);
        }
        return views;
    }


    /**
     * {@code screen} 사건의 본문이다. 지금 화면의 제목과 주소, 딸린 창인지({@code attached}), 주소의 등록 도메인({@code site})을 둔다. {@code site} 는
     * {@code tabs} 의 같은 칸과 같은 값이고 정하지 못하면 null 이다.
     */
    static Map<String, Object> screen(CdpTarget current, boolean attached) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("title", Objects.requireNonNullElse(current.title(), ""));
        view.put("url", Objects.requireNonNullElse(current.url(), ""));
        view.put("attached", attached);
        view.put("site", LoginSites.urlSite(current.url()).orElse(null));
        return view;
    }
}
