package com.bifos.assistant.browser.bankaccount.application.support;

import com.bifos.assistant.browser.login.application.port.LoginWorkLogContexts;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 저장한 계좌번호를 풀기 직전에 값 없는 작업 기록 한 줄을 남긴다(ADR-20261203 / work-log). 은행, 별명, 뒤 네 자리도 적지 않는다. 트랜잭션 밖에서 불러 줄은 바로
 * 커밋된다. 남기지 못하면 던지고, 부르는 쪽은 번호를 풀지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BankAccountWorkLogs {

    private static final String KEY_PREFIX = "secret:account:";
    private static final String TARGET = "저장한 계좌";

    private final WorkLogWriter writer;
    private final WorkLogResults results;
    private final LoginWorkLogContexts contexts;


    /** 계좌를 더하거나 고치거나 지우려고 꺼낸다. */
    public Long editing(Long userId) {
        return opening(userId, null, "내 프로필에서 저장한 계좌를 바꾸려고 꺼냈다");
    }


    /** 대화의 실행이나 그 대화의 카드가 계좌를 더하거나 고치거나 지우려고 꺼낸다. */
    public Long editingInChat(Long userId, Long executionId) {
        return opening(userId, executionId, "대화에서 저장한 계좌를 바꾸려고 꺼냈다");
    }


    /** 대화에서 말한 번호가 이미 저장한 계좌인지 보려고 꺼낸다. */
    public Long comparing(Long userId, Long executionId) {
        return opening(userId, executionId, "대화에서 저장한 계좌를 말한 번호와 견주려고 꺼냈다");
    }


    /** 사용자에게 번호 전체를 보이려고 꺼낸다. */
    public Long revealing(Long userId) {
        return opening(userId, null, "저장한 계좌번호를 사용자에게 보이려고 꺼냈다");
    }


    /** 답을 기다리는 카드의 번호를 저장하거나 사용자에게 보이려고 꺼낸다. */
    public Long openingCard(Long userId, Long executionId) {
        return opening(userId, executionId, "대화의 카드에 둔 계좌번호를 꺼냈다");
    }


    /** 꺼낸 줄의 끝을 채운다. 실패해도 하던 일은 이어 가도록 던지지 않는다. */
    public void finished(Long workLogId, WorkLogResult result) {
        try {
            results.settle(workLogId, result);
        } catch (RuntimeException ex) {
            log.warn("저장한 계좌 작업 기록의 결과를 채우지 못했다 cause={}", FailureCause.trace(ex));
        }
    }


    private Long opening(Long userId, Long executionId, String summary) {
        return writer.record(new WorkLogEntry(contexts.of(userId, executionId), WorkLogKind.SECRET, TARGET, summary, KEY_PREFIX + UUID.randomUUID(), null)).id();
    }
}
