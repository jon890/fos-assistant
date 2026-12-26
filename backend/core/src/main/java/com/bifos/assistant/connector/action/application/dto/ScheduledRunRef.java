package com.bifos.assistant.connector.action.application.dto;

/**
 * 도구를 부른 예약 작업 발화다.
 *
 * @param runId 발화 번호({@code task_run.id}). 한 발화의 승인 줄을 카드 한 장으로 묶는다
 * @param taskId 그 발화의 예약 작업. 24시간 허용이 통하는 범위다
 * @param ownerUserId 예약 작업의 주인
 */
public record ScheduledRunRef(Long runId, Long taskId, Long ownerUserId) {
}
