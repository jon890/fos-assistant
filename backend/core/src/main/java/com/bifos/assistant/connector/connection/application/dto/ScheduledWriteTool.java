package com.bifos.assistant.connector.connection.application.dto;

/**
 * 예약 작업에 열어도 된다고 플러그인이 선언한 도구 하나다.
 *
 * @param name Hermes 에 등록된 이름. 도구 판정이 서명으로 확인하는 이름과 같다
 * @param title 화면에 보이는 제목. 없으면 null
 * @param description 도구가 하는 일. 없으면 null
 * @param targeted 예약마다 쓸 곳을 정해야 열리는가. 참이면 예약에 저장한 번호에만 쓴다
 */
public record ScheduledWriteTool(String name, String title, String description, boolean targeted) {

    /** 쓸 곳을 정하지 않아도 열리는 도구다. */
    public ScheduledWriteTool(String name, String title, String description) {
        this(name, title, description, false);
    }


    /** 사람이 읽는 이름이다. 제목이 없으면 등록 이름이다. */
    public String label() {
        return title == null ? name : title;
    }
}
