package com.bifos.assistant.mcp.tool.account.application.port;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import org.jspecify.annotations.Nullable;

/**
 * 저장한 계좌의 카드를 대화에 띄우는 길이다. 구현은 커넥터가 갖고 mcp 는 커넥터를 import 하지 않는다. 카드를 띄우는 것만으로는 저장한 계좌가 바뀌지 않는다
 * (docs/features/memory/account-numbers/design.md 의 「카드」).
 */
public interface AccountCards {

    /**
     * 카드를 띄운다. 같은 대화에서 같은 계좌에 같은 종류의 카드가 답을 기다리면 앞 카드를 없앤다.
     *
     * @param origin 카드를 띄우는 실행. 대화가 있어야 한다
     * @param account 카드에 보일 계좌. 아직 저장하지 않은 계좌면 {@code id} 와 {@code last4} 가 null 이고 모르는 이름표도 null 이다
     * @param number 새 번호. {@link AccountCardKind#keepsNumber} 인 카드만 받고, 봉인한 뒤 지운다
     * @throws ApiException 암호화를 쓸 수 없으면 {@code SAVED_ACCOUNT_UNAVAILABLE}
     */
    void open(AgentExecution origin, AccountCardKind kind, BankAccountView account, byte @Nullable [] number);
}
