package com.bifos.assistant.task.domain;

import java.util.Objects;

/**
 * 예약 작업이 묻지 않고 써도 되는 곳 하나다(docs/features/proactive/scheduled-write-permission/design.md 의 「정한 곳에만 쓰기」). 서버는 {@code id} 만
 * 견주고, 나머지는 사용자와 모델이 읽는 글이다.
 *
 * @param id 문서 번호. 바깥 서비스가 정한 값이다
 * @param tab 문서 안의 탭 이름
 * @param title 문서 이름
 * @param link 사용자가 눌러 맞는 문서인지 볼 주소. 번호로 서버가 만들고, 만들지 못했으면 null
 */
public record WriteTarget(String id, String tab, String title, String link) {

    public WriteTarget {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tab, "tab");
        Objects.requireNonNull(title, "title");
    }


    /** 링크를 만들지 못한 곳이다. */
    public WriteTarget(String id, String tab, String title) {
        this(id, tab, title, null);
    }


    /** 링크는 번호에서 나온 표시라 견주지 않는다. */
    public boolean samePlace(WriteTarget other) {
        return other != null && id.equals(other.id) && tab.equals(other.tab) && title.equals(other.title);
    }


    /** 자리는 {@code stored} 와 같고, 거기 비어 있는 링크를 이 값이 갖고 있는가. 플러그인 목록을 읽지 못한 때 저장한 곳이 그렇다. */
    public boolean fillsLinkOf(WriteTarget stored) {
        return samePlace(stored) && stored.link == null && link != null;
    }


    /** 문서 번호와 이름을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "WriteTarget[]";
    }
}
