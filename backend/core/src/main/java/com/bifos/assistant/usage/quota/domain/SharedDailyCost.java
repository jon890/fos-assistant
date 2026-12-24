package com.bifos.assistant.usage.quota.domain;

/**
 * 한 사용자의 하루치 금액 합과, 끝났는데 금액을 모르는 수다. 실행 합과 하위 에이전트 합이 같은 모양을 쓴다.
 *
 * @param micros 금액을 아는 줄의 합. 백만분의 1달러 단위이고, 아는 줄이 없으면 0 이다
 * @param unpriced 금액을 확인하지 못한 줄의 수. 합에는 0원으로 들어간다
 */
public record SharedDailyCost(Long userId, Long micros, Long unpriced) {
}
