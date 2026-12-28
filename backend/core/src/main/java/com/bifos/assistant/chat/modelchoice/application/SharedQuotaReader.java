package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuota;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaFallback;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
import com.bifos.assistant.usage.quota.domain.type.DailyQuotaStatus;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

/**
 * 모델을 고르는 자리에 보일 오늘 공용 사용량을 읽는다.
 *
 * <p>읽지 못해도 모델은 고를 수 있어야 하므로 비운다. 실패한 조회가 단계 목록의 트랜잭션을 되돌리지 않게 {@link ModelTierService} 밖에서 부른다.
 * 다 썼을 때 할 일은 실제 판정과 어긋나지 않게 {@link SharedQuotaGate} 에게 묻는다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SharedQuotaReader {

    private final DailyQuotaService quotas;
    private final SharedQuotaGate gate;


    /**
     * 요청자의 오늘 값이다. 읽지 못했으면 null 이다.
     *
     * @param agent 단계 목록을 읽는 에이전트. 다 썼을 때 할 일은 에이전트마다 다를 수 있다
     */
    public SharedQuota read(CurrentUser user, Agent agent) {
        try {
            DailyQuota today = quotas.today(List.of(user.id())).get(user.id());
            return today == null ? null
                : new SharedQuota(today.remainingPercent(), today.status(), today.resetsAt(), fallback(user, agent, today.status()));
        } catch (DataAccessException | TransactionException unavailable) {
            log.warn("오늘 공용 사용량을 읽지 못해 단계 목록에서 비운다 userId={}", user.id(), unavailable);
            return null;
        }
    }


    /** 다 썼을 때 할 일이다. 다 쓰지 않았거나 정하지 못하면 null 이고 남은 비율은 그대로 보인다. */
    private SharedQuotaFallback fallback(CurrentUser user, Agent agent, DailyQuotaStatus status) {
        if (status != DailyQuotaStatus.EXHAUSTED) {
            return null;
        }
        try {
            return gate.fallback(user, agent).orElse(null);
        } catch (DataAccessException | TransactionException unavailable) {
            log.warn("공용 한도를 다 썼을 때 할 일을 정하지 못해 단계 목록에서 비운다 userId={}", user.id(), unavailable);
            return null;
        }
    }
}
