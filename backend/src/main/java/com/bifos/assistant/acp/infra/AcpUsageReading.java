package com.bifos.assistant.acp.infra;

import com.bifos.assistant.runtime.domain.TokenUsage;

/**
 * 런타임의 사용량 기록에서 실행 하나의 몫을 더한 값이다.
 *
 * @param usage 더한 토큰 수
 * @param model 마지막 기록의 모델 이름. 없으면 null
 * @param calls 더한 기록의 수. 0 이면 이 세션의 기록이 없었다
 */
record AcpUsageReading(TokenUsage usage, String model, int calls) {
}
