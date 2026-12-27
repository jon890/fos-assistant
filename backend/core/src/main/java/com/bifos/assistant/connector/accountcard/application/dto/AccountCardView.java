package com.bifos.assistant.connector.accountcard.application.dto;

import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;
import com.bifos.assistant.connector.accountcard.domain.type.AccountCardState;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardKind;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * 화면에 보일 저장한 계좌 카드다. 번호는 뒤 네 자리만 있다.
 *
 * @param accountId 저장한 계좌. 아직 저장하지 않았으면 null
 * @param last4 저장한 번호의 뒤 네 자리
 * @param newLast4 답을 기다리는 새 번호의 뒤 네 자리
 * @param expiresAt 답을 받는 마지막 시각. 답을 기다리지 않는 카드면 null
 * @param answerExecutionId 카드를 아래에 그릴 답의 실행
 */
public record AccountCardView(UUID cardId, AccountCardKind kind, AccountCardState state, @Nullable String accountId, @Nullable AccountOwner owner,
    @Nullable String holder, @Nullable String bank, @Nullable String nickname, @Nullable String last4, @Nullable String newLast4, @Nullable Instant expiresAt,
    Long answerExecutionId) {

    @Override
    public String toString() {
        return "AccountCardView[cardId=" + cardId + ", kind=" + kind + ", state=" + state + "]";
    }
}
