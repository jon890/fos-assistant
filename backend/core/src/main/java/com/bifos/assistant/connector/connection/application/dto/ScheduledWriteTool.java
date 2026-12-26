package com.bifos.assistant.connector.connection.application.dto;

/**
 * 예약 작업에 열어도 된다고 플러그인이 선언한 도구 하나다.
 *
 * @param name Hermes 에 등록된 이름. 도구 판정이 서명으로 확인하는 이름과 같다
 * @param title 화면에 보이는 제목. 없으면 null
 * @param description 도구가 하는 일. 없으면 null
 */
public record ScheduledWriteTool(String name, String title, String description) {
}
