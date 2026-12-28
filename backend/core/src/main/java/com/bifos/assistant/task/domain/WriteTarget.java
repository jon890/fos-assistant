package com.bifos.assistant.task.domain;

import java.util.Objects;

/**
 * 예약 작업이 묻지 않고 써도 되는 곳 하나다(docs/features/proactive/scheduled-write-permission/design.md 의 「정한 곳에만 쓰기」). 서버는 {@code id} 만
 * 견주고, 나머지는 사용자와 모델이 읽는 글이다.
 *
 * @param id 문서 번호. 바깥 서비스가 정한 값이다
 * @param tab 문서 안의 탭 이름
 * @param title 문서 이름
 */
public record WriteTarget(String id, String tab, String title) {

    public WriteTarget {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tab, "tab");
        Objects.requireNonNull(title, "title");
    }


    /** 문서 번호와 이름을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "WriteTarget[]";
    }
}
