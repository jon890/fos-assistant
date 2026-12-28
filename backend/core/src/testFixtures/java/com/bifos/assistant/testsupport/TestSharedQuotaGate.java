package com.bifos.assistant.testsupport;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.modelchoice.application.SharedQuotaGate;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 하루 한도를 다루지 않는 단위 검사가 쓰는 판정이다. 누구든 한도가 남아 있어 실행을 그대로 시작한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestSharedQuotaGate {

    public static SharedQuotaGate withQuotaLeft() {
        DailyQuotaService quotas = mock(DailyQuotaService.class);
        when(quotas.today(any())).thenAnswer(call -> {
            List<Long> ids = call.getArgument(0);
            return Map.of(ids.getFirst(), new DailyQuota(0, 100, true, 0, Instant.EPOCH));
        });
        return new SharedQuotaGate(quotas, null, null, null, null, null);
    }
}
