package com.bifos.assistant.quality.taskoutcome.application.dto;

import com.bifos.assistant.connector.offer.application.dto.PurchaseTask;
import java.util.List;
import java.util.Map;

/**
 * 찾는 기간 안에 시작한 구매 일과, 그 가운데 아직 판정하지 않은 판정 대상이다.
 *
 * @param tasks 기간 안의 모든 일. 다음 일 시작과 다른 대화의 다시 준비를 찾을 때 쓴다
 * @param roots 일의 시작 실행마다 그 turn 의 루트 실행
 * @param open 사람이 있는 실행이고 평가 전용 사용자가 아니며 아직 판정하지 않은 일. 같은 루트에서 시작한 일은 마지막 것 하나다
 */
public record TaskOutcomeScope(List<PurchaseTask> tasks, Map<Long, Long> roots, List<TaskCandidate> open) {
}
