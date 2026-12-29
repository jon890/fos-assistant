package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.OwnedSite;
import java.util.List;

/**
 * 조작이 볼 화면이다(docs/features/browser/browser-service/design.md 의 「3단계 바꾸는 동작」). 부르는 쪽이 같은 호출 안에서 방금 읽은 결과가 있으면 넘겨 조작이 다시
 * 읽지 않게 한다. 없으면 조작이 한 번 읽는다. 어느 쪽이든 서비스에 가는 요청은 읽기 한 번과 조작 한 번이다.
 *
 * @param tabId 조작하려는 창. 지금 화면이 이 창이 아니면 하지 않는다. 지금 화면에 그대로 하면 null 이다
 * @param seen 방금 읽은 결과. 없으면 null 이다
 * @param ownedSites 플러그인이 맡는 사이트. 읽기와 조작의 판정 목록에 넣고, 서비스가 답한 단계 직전 주소를 다시 판정할 때 쓴다
 * @param caller 구매가 아닌 조작을 부른 범위. 비서가 떠난 결제 화면의 탭을 이 범위에만 푼다. 없으면 null 이고 지킬 탭은 모두 막는다
 */
public record PageActScreen(String tabId, ScreenRead seen, List<OwnedSite> ownedSites, BrowserTabScope caller) {

    public PageActScreen {
        ownedSites = List.copyOf(ownedSites);
    }


    /** 그 범위의 비서가 하는 조작이다. 구매와 결제 조작은 이 범위를 보지 않는다. */
    public PageActScreen by(BrowserTabScope scope) {
        return new PageActScreen(tabId, seen, ownedSites, scope.forActs());
    }


    /** 방금 읽은 화면에 한다. */
    public static PageActScreen seen(ScreenRead seen, List<OwnedSite> ownedSites) {
        return new PageActScreen(seen.tabId(), seen, ownedSites, null);
    }


    /** 읽은 것이 없다. 조작이 지금 화면을 읽고, {@code tabId} 가 있으면 그 창일 때만 한다. */
    public static PageActScreen unread(String tabId, List<OwnedSite> ownedSites) {
        return new PageActScreen(tabId, null, ownedSites, null);
    }
}
