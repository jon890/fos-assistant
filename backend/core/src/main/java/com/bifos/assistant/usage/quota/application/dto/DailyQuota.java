package com.bifos.assistant.usage.quota.application.dto;

import com.bifos.assistant.usage.quota.domain.type.DailyQuotaStatus;
import java.math.BigInteger;
import java.time.Instant;

/**
 * 한 사용자의 오늘 공용 사용량과 한도다. 금액은 모두 백만분의 1달러 단위다.
 *
 * @param usedMicros 오늘 시작한 공용 실행과 그 하위 에이전트의 금액 합
 * @param limitMicros 오늘 적용되는 한도
 * @param defaultLimit 관리자가 따로 정하지 않아 서버 설정의 기본값을 쓴다
 * @param unpricedCount 금액을 확인하지 못해 0원으로 센 실행과 하위 에이전트의 수
 * @param resetsAt 한도가 다시 채워지는 다음 0시
 */
public record DailyQuota(long usedMicros, long limitMicros, boolean defaultLimit, long unpricedCount, Instant resetsAt) {


    private static final int LOW_REMAINING_PERCENT = 20;

    /** 쓴 금액이 한도 이상이면 다 쓴 것이다. 한도가 0 이면 쓰지 않았어도 다 쓴 것이다. */
    public DailyQuotaStatus status() {
        if (usedMicros >= limitMicros) {
            return DailyQuotaStatus.EXHAUSTED;
        }
        // 올림한 비율로 보면 80.5% 를 쓴 때와 79.5% 를 쓴 때가 섞인다. 금액으로 바로 견준다
        BigInteger remaining = BigInteger.valueOf(limitMicros - usedMicros).multiply(BigInteger.valueOf(100));
        BigInteger low = BigInteger.valueOf(limitMicros).multiply(BigInteger.valueOf(LOW_REMAINING_PERCENT));
        return remaining.compareTo(low) <= 0 ? DailyQuotaStatus.LOW : DailyQuotaStatus.AVAILABLE;
    }


    /** 남은 비율이다. 올림하므로 0 은 다 썼을 때만 나온다. */
    public int remainingPercent() {
        if (usedMicros >= limitMicros) {
            return 0;
        }
        BigInteger limit = BigInteger.valueOf(limitMicros);
        return BigInteger.valueOf(limitMicros - usedMicros).multiply(BigInteger.valueOf(100))
            .add(limit).subtract(BigInteger.ONE).divide(limit).intValueExact();
    }
}
