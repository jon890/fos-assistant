package com.bifos.assistant.usage.quota.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
import com.bifos.assistant.usage.quota.config.DailyQuotaProperties;
import com.bifos.assistant.usage.quota.domain.SharedDailyCost;
import com.bifos.assistant.usage.quota.domain.UserDailyLimit;
import com.bifos.assistant.usage.quota.infra.repository.DailyQuotaRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자마다 오늘 공용 계정으로 쓴 금액과 하루 한도를 낸다(docs/features/admin/usage-daily-quota/design.md 의 "오늘 금액").
 *
 * <p>오늘은 서비스 시간대의 0시부터 다음 0시까지고, 실행은 시작한 날에 든다. 여기서는 세고 바꾸기만 하고, 넘기거나 멈추는 판정은 {@code SharedQuotaGate} 가 한다.
 */
@Service
@RequiredArgsConstructor
public class DailyQuotaService {

    private final DailyQuotaRepository quotas;
    private final DailyQuotaProperties properties;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    /** 사용자 번호마다 오늘 값이다. 없는 사용자는 빠진다. 사용자 수와 상관없이 질의 세 번으로 읽는다. */
    @Transactional(readOnly = true)
    public Map<Long, DailyQuota> today(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        LocalDate day = LocalDate.ofInstant(clock.instant(), serviceTime.zone());
        Instant from = day.atStartOfDay(serviceTime.zone()).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(serviceTime.zone()).toInstant();
        Map<Long, SharedDailyCost> executions = byUser(quotas.sumSharedExecutions(userIds, from, to));
        Map<Long, SharedDailyCost> subagents = byUser(quotas.sumSharedSubagents(userIds, from, to));
        Map<Long, DailyQuota> found = new LinkedHashMap<>();
        for (UserDailyLimit limit : quotas.findLimits(userIds)) {
            SharedDailyCost none = new SharedDailyCost(limit.userId(), 0L, 0L);
            SharedDailyCost own = executions.getOrDefault(limit.userId(), none);
            SharedDailyCost children = subagents.getOrDefault(limit.userId(), none);
            found.put(limit.userId(), new DailyQuota(
                own.micros() + children.micros(),
                limit.limitMicros() == null ? properties.defaultLimitMicros() : limit.limitMicros(),
                limit.limitMicros() == null,
                own.unpriced() + children.unpriced(),
                to));
        }
        return found;
    }


    /**
     * 사용자의 하루 한도를 바꾼다. 다음에 읽을 때부터 새 값이다.
     *
     * @param limitMicros 0 이상. null 이면 서버 설정의 기본값으로 되돌린다
     * @throws IllegalArgumentException 한도가 0 보다 작다
     */
    @Transactional
    public void changeLimit(Long userId, Long limitMicros) {
        if (limitMicros != null && limitMicros < 0) {
            throw new IllegalArgumentException("a daily quota must be at least 0");
        }
        quotas.changeLimit(userId, limitMicros, clock.instant().truncatedTo(ChronoUnit.MICROS));
    }


    private static Map<Long, SharedDailyCost> byUser(List<SharedDailyCost> rows) {
        return rows.stream().collect(Collectors.toMap(SharedDailyCost::userId, Function.identity()));
    }
}
