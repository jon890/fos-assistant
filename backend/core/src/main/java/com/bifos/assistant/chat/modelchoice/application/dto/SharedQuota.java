package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.usage.quota.domain.type.DailyQuotaStatus;
import java.time.Instant;

/**
 * 사용자가 오늘 공용 계정으로 쓸 수 있는 양이다. 금액은 관리자 화면에만 있으므로 역할과 상관없이 담지 않는다
 * (docs/features/admin/usage-daily-quota/spec.md 의 REQ7).
 *
 * @param remainingPercent 남은 비율. 0 은 다 썼을 때만 나온다
 * @param resetsAt 한도가 다시 채워지는 다음 0시
 * @param exhausted 새 글을 보내면 할 일. 다 썼을 때만 있고 아니면 null 이다
 */
public record SharedQuota(int remainingPercent, DailyQuotaStatus status, Instant resetsAt, SharedQuotaExhausted exhausted) {
}
