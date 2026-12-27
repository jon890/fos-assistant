package com.bifos.assistant.browser.bankaccount.application.service;

import com.bifos.assistant.browser.bankaccount.application.support.BankAccountWorkLogs;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 아직 저장하지 않고 카드의 답을 기다리는 번호를 봉인하고 푼다(docs/features/memory/account-numbers/design.md 의 「카드」). 암호문은 카드의 줄이 갖는다. 번호를 글로 만들지
 * 않고, 풀기 전에 작업 기록을 남기며, 남기지 못하면 풀지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WaitingAccountNumbers {

    private final BinaryCipher cipher;
    private final BankAccountWorkLogs workLogs;


    public boolean enabled() {
        return cipher.enabled();
    }


    /**
     * 봉인하고 받은 번호를 지운다.
     *
     * @param cardId 암호문을 둘 카드 줄의 번호. 다른 줄로 옮긴 암호문은 풀리지 않는다
     * @throws ApiException {@code SAVED_ACCOUNT_UNAVAILABLE}
     */
    public SealedText seal(Long userId, Long cardId, byte[] number) {
        try {
            return cipher.sealBytes(userId, aad(userId, cardId), number).orElseThrow(BankAccounts::unavailable);
        } catch (IllegalStateException ex) {
            log.warn("카드의 계좌번호를 봉인하지 못했다 userId={} kind={}", userId, ex.getClass().getSimpleName());
            throw BankAccounts.unavailable();
        } finally {
            Arrays.fill(number, (byte)0);
        }
    }


    /**
     * 숫자 바이트로 푼다. 받은 쪽이 쓴 뒤 지운다.
     *
     * @throws ApiException {@code SAVED_ACCOUNT_UNAVAILABLE}. 원인의 글은 넣지 않는다
     */
    public byte[] open(Long userId, Long executionId, Long cardId, Long keyId, String sealed) {
        Long workLog = null;
        boolean done = false;
        try {
            workLog = workLogs.openingCard(userId, executionId);
            byte[] number = cipher.openBytes(keyId, userId, aad(userId, cardId), sealed).orElseThrow(BankAccounts::unavailable);
            done = true;
            return number;
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("카드의 계좌번호를 풀지 못했다 userId={} kind={}", userId, ex.getClass().getSimpleName());
            throw BankAccounts.unavailable();
        } finally {
            if (workLog != null) {
                workLogs.finished(workLog, done ? WorkLogResult.DONE : WorkLogResult.FAILED);
            }
        }
    }


    /** 승인 줄의 다른 본문과 다른 이름을 써서, 승인 본문을 푸는 길로는 번호가 풀리지 않는다. */
    private static String aad(Long userId, Long cardId) {
        return "connector_action:" + cardId + ":column:args_json.account_number:user:" + userId;
    }
}
