package com.bifos.assistant.quality.taskoutcome.application.dto;

import java.time.Instant;

/**
 * 판정을 적은 구매 일 하나다. 지금 판정 규칙 버전의 줄만 담는다. 사용자, 그룹, 대화는 없다.
 *
 * @param connector 플러그인 id
 * @param outcome 결과 이름({@code TaskOutcomeKind})
 * @param tokens 그 일이 쓴 token
 * @param playbook 읽을 때의 공용 playbook 버전. 읽지 않았으면 null
 * @param endedAt 그 일이 끝난 시각
 */
public record JudgedTask(String connector, String outcome, long tokens, String playbook, Instant endedAt) {
}
