package com.bifos.assistant.quality.taskoutcome.application.dto;

import com.bifos.assistant.connector.offer.application.dto.PurchaseTask;

/**
 * 판정할 구매 일 하나와 판정을 적을 루트 실행이다.
 *
 * @param task 일의 사실
 * @param rootId 일의 첫 turn 의 루트 실행 번호. 판정을 이 줄에 적는다
 */
public record TaskCandidate(PurchaseTask task, Long rootId) {
}
