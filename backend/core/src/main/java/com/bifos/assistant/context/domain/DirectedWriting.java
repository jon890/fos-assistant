package com.bifos.assistant.context.domain;

import java.util.List;

/**
 * 이번 예약 발화가 묻지 않고 할 쓰기다. 발화를 시작할 때 한 번 정하고 그 실행 내내 같은 값을 쓴다(docs/features/proactive/scheduled-write-permission/design.md 의 「시킨 쓰기
 * 읽기」).
 *
 * @param tools 사용자가 시킨 쓰기 도구. 비면 바깥 서비스를 보기만 한다
 * @param undecided 시켰는지 판단하지 못했는가. 시키지 않은 것과 달리 사용자에게 까닭을 알린다
 * @param target 시킨 도구가 쓸 곳을 정해야 하는 것이면 예약에 저장한 그곳. 그런 도구가 없으면 null
 */
public record DirectedWriting(List<Tool> tools, boolean undecided, Target target) {


    /** 시킨 쓰기가 없다. */
    public static final DirectedWriting NONE = new DirectedWriting(List.of(), false);
    /** 두 번 물어도 판단하지 못했다. */
    public static final DirectedWriting UNDECIDED = new DirectedWriting(List.of(), true);

    public DirectedWriting {
        tools = List.copyOf(tools);
    }


    /** 쓸 곳을 정하는 도구가 없다. */
    public DirectedWriting(List<Tool> tools, boolean undecided) {
        this(tools, undecided, null);
    }


    /**
     * 시킨 쓰기 도구 하나다.
     *
     * @param name 등록 이름
     * @param title 사람이 읽는 이름. 없으면 null 이다
     */
    public record Tool(String name, String title) {
    }

    /** 예약에 저장한 쓸 곳이다. 서버는 {@code id} 가 같은 호출만 받는다. */
    public record Target(String id, String tab, String title) {

        /** 문서 번호와 이름을 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "Target[]";
        }
    }
}
