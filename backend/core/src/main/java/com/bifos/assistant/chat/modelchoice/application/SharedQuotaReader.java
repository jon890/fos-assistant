package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuota;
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
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SharedQuotaReader {

    private final DailyQuotaService quotas;
    private final SharedQuotaGate gate;


    /** 그 에이전트의 대화에 보일 요청자의 오늘 값이다. 읽지 못했으면 null 이다. */
    public SharedQuota read(CurrentUser user, Agent agent) {
        try {
            DailyQuota today = quotas.today(List.of(user.id())).get(user.id());
            if (today == null) {
                return null;
            }
            return new SharedQuota(today.remainingPercent(), today.status(), today.resetsAt(),
                today.status() == DailyQuotaStatus.EXHAUSTED ? gate.nextRequest(user, agent) : null);
        } catch (DataAccessException | TransactionException unavailable) {
            log.warn("오늘 공용 사용량을 읽지 못해 단계 목록에서 비운다 userId={}", user.id(), unavailable);
            return null;
        }
    }
}
