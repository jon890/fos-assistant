package com.bifos.assistant.mcp.tool.task.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;

/**
 * 예약 작업이 묻지 않고 써도 되는 곳 하나다. 도구가 받고 같은 모양으로 돌려준다. 돌려줄 때는 {@code tab} 과 {@code title} 을 바깥에서 온 글로 감싼다. 서버는
 * {@code id} 만 견준다.
 */
public record TaskWriteTarget(
    @ToolField(value = "문서 번호. 주소가 아니라 그 도구에 넣는 번호를 그대로 준다.", pattern = "^[A-Za-z0-9_.@:-]{1,200}$") String id,
    @ToolField(value = "문서 안에서 쓸 탭의 이름", pattern = ONE_LINE) String tab,
    @ToolField(value = "문서 이름. 읽어서 확인한 이름을 그대로 준다.", pattern = LONG_LINE) String title) {


    /** 사용자가 화면에서 보는 이름이라 한 줄로 받는다. */
    private static final String ONE_LINE = "^[^\\r\\n]{1,100}$";

    /** 문서 이름은 탭 이름보다 길 수 있다. 보이기만 하는 글이라 넉넉히 받는다. */
    private static final String LONG_LINE = "^[^\\r\\n]{1,1000}$";

    /** 문서 번호와 이름을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "TaskWriteTarget[]";
    }
}
