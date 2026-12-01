package com.bifos.assistant.connector.connection.application.dto;

/**
 * 플러그인이 선언한 정기 작업 하나의 사용자 쪽 상태다.
 *
 * @param key 선언의 {@code id}
 * @param title 선언의 제목
 * @param state 그 사용자의 작업 줄 상태({@code ACTIVE}, {@code PAUSED}, {@code ARCHIVED}). 줄이 없고 작업 수가 상한이면 {@link #LIMIT_REACHED}
 */
public record ScheduledTaskState(String key, String title, String state) {

    /** 작업 수 상한이라 만들지 못했다. 연결 화면이 한 줄로 알린다. */
    public static final String LIMIT_REACHED = "LIMIT_REACHED";
}
