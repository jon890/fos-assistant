package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserScreenLink.Cover;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;

/**
 * 쓰기가 아닌 누르기 하나의 결과다(docs/features/browser/profile-browser-sync/design.md 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」).
 *
 * @param site 그 탭 주소의 호스트. 탭을 찾지 못했으면 빈 글이다
 * @param dialogs 누르는 동안 만난 창. 글은 사이트가 쓴 것이다
 * @param acted 서비스가 그 단계를 시작했는가. 닫지 않은 창 때문에 멈췄으면 눌렸을 수 있다
 * @param cover 대상을 덮은 요소. {@link Status#COVERED} 에만 있고 글은 사이트가 쓴 것이다
 * @param loading 누르기가 띄운 화면이 아직 다 뜨지 않았거나 할 일이 남았는가
 */
public record PageClick(Status status, String site, PageDialogs dialogs, boolean acted, Cover cover, boolean loading) {

    public PageClick(Status status, String site, PageDialogs dialogs, boolean acted) {
        this(status, site, dialogs, acted, null, false);
    }


    public PageClick(Status status, String site) {
        this(status, site, PageDialogs.NONE, false);
    }


    /** 누른 결과다. {@link #CLICKED} 와 {@link #TAKEN_OVER} 밖은 누르지 않았다. */
    public enum Status {
        /** 링크면 그 주소로 탭을 옮겼고, 펼치기면 요소를 눌렀다. */
        CLICKED,
        BROWSER_STOPPED,
        UNKNOWN_TAB,
        NON_PUBLIC_ADDRESS,
        /** 그 탭이나 링크 목적지를 플러그인이 맡는다. 결과의 사이트는 맡는 쪽 호스트다. */
        OWNED_SITE,
        /** 읽는 사이 다른 페이지로 갔거나 누르기 직전 요소가 달라졌다. */
        PAGE_CHANGED,
        /** 팝업 같은 다른 요소가 그 요소를 덮어 누르지 못했다. */
        COVERED,
        /** 그 탭이 접속하지 못한 주소의 Chrome 오류 화면이다({@code PageReadStatus#PAGE_UNREACHABLE}). */
        PAGE_UNREACHABLE,
        /** 앞 화면이 보낸 이동이 아직 응답을 기다린다({@code PageReadStatus#PAGE_WAITING}). */
        PAGE_WAITING,
        /** 그 번호의 요소가 지금 화면에 없다. */
        UNKNOWN_ELEMENT,
        /** 사람만 할 요소다. */
        HUMAN_ONLY,
        /** 쓰기일 수 있는 누르기라 카드를 받아야 한다. */
        WRITE_REQUIRED,
        /** 누르기 전에 사람이 카드로 브라우저를 넘겨받아 누르지 않았다. */
        TAKEN_BEFORE,
        /** 누르는 도중 사람이 카드로 브라우저를 넘겨받았다. 눌렸을 수 있다. */
        TAKEN_OVER;


        /** 사람이 넘겨받아 끝났는가. */
        public boolean taken() {
            return this == TAKEN_BEFORE || this == TAKEN_OVER;
        }
    }
}
