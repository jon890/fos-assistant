package com.bifos.assistant.connector.connection.application.dto;

import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;

/**
 * 예약 작업에 열어도 된다고 플러그인이 선언한 도구 하나다.
 *
 * @param name Hermes 에 등록된 이름. 도구 판정이 서명으로 확인하는 이름과 같다
 * @param title 화면에 보이는 제목. 없으면 null
 * @param description 도구가 하는 일. 없으면 null
 * @param write 플러그인의 선언. 모르면 null 이고 쓸 곳을 정하지 않는 도구로 본다
 */
public record ScheduledWriteTool(String name, String title, String description, ConnectorScheduledWrite write) {

    /** 쓸 곳을 정하지 않아도 열리는 도구다. */
    public ScheduledWriteTool(String name, String title, String description) {
        this(name, title, description, null);
    }


    /** 예약마다 쓸 곳을 정해야 열리는가. 참이면 예약에 저장한 번호에만 쓴다. */
    public boolean targeted() {
        return write != null && write.target() != null;
    }


    /** 그 번호의 문서를 여는 주소다. 만들 수 없으면 null 이다. */
    public String linkTo(String targetId) {
        return write == null ? null : write.linkTo(targetId);
    }


    /** 사람이 읽는 이름이다. 제목이 없으면 등록 이름이다. */
    public String label() {
        return title == null ? name : title;
    }
}
