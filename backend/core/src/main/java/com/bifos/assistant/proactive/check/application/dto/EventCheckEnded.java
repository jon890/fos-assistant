package com.bifos.assistant.proactive.check.application.dto;

/**
 * 사건 실행 하나가 끝나 결과를 지금 알리기로 했다는 사건이다(ADR-20261105 / event-watch). 아침 브리핑에 넘긴 실행은 내지 않는다. 예외나 멈춤으로 끝난 실행은 내지 않는다. 그 실패는 점검 대화의
 * 알림 줄이 알린다.
 *
 * <p>{@code task} 가 받아 알림을 만든다. {@code proactive} 는 바인딩과 알림을 모른다.
 *
 * @param userId 살펴보기를 연 사용자
 * @param conversationId 답을 남긴 점검 대화
 * @param batch 그 실행이 살펴본 새 항목. {@code sourceId} 가 원천을 가리킨다
 * @param notifyCount 「새로 알릴 것」 으로 남은 발견 가운데 {@code topicKey} 가 입력 식별자인 것의 서로 다른 수. 입력 밖 식별자는 세지 않는다
 */
public record EventCheckEnded(Long userId, Long conversationId, EventBatch batch, int notifyCount) {
}
