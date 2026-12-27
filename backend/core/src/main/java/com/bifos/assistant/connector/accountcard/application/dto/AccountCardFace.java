package com.bifos.assistant.connector.accountcard.application.dto;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.dto.RememberedAccount;
import com.bifos.assistant.connector.accountcard.domain.type.AccountCardState;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardKind;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * 카드 줄의 결과 칸에 봉인해 두는 본문이다. 번호 전체는 없고 뒤 네 자리까지만 있다.
 *
 * @param state 끝난 카드의 상태. 답을 기다리는 동안은 {@link AccountCardState#OPEN} 이고 처리 중과 만료는 줄의 시각이 정한다
 * @param account 띄울 때의 계좌. 아직 저장하지 않은 계좌면 {@code id} 와 {@code last4} 가 null 이다
 * @param newLast4 답을 기다리는 새 번호의 뒤 네 자리. 없으면 null
 * @param answerExecutionId 카드를 아래에 그릴 답의 실행. 숨겼다 보인 카드만 갖고, 나머지는 null 이며 카드를 띄운 실행의 답 아래에 그린다
 */
public record AccountCardFace(AccountCardKind kind, AccountCardState state, BankAccountView account, @Nullable String newLast4,
    @Nullable Long answerExecutionId) {

    public static AccountCardFace open(AccountCardKind kind, BankAccountView account, @Nullable String newLast4) {
        return new AccountCardFace(kind, AccountCardState.OPEN, account, newLast4, null);
    }


    /** 숨긴 카드를 그 답 아래에 보인다. */
    public AccountCardFace shownUnder(Long executionId) {
        return new AccountCardFace(kind, state, account, newLast4, executionId);
    }


    public AccountCardFace ended(AccountCardState next) {
        return new AccountCardFace(kind, next, account, newLast4, answerExecutionId);
    }


    public AccountCardFace done(BankAccountView result) {
        return new AccountCardFace(kind, AccountCardState.DONE, result, null, answerExecutionId);
    }


    /** 새 계좌를 더한 결과다. 같은 번호가 이미 있었으면 적은 이름표 대신 그 계좌를 보인다. */
    public AccountCardFace remembered(RememberedAccount result) {
        return new AccountCardFace(kind, result.added() ? AccountCardState.DONE : AccountCardState.ALREADY_SAVED, result.account(), null, answerExecutionId);
    }


    /** 같은 계좌에 같은 일을 묻는 카드인가. 새로 띄우면 앞 카드를 없앤다. 저장할지 묻는 카드는 번호로 가르므로 여기서 없애지 않는다. */
    public boolean replacedBy(AccountCardKind otherKind, BankAccountView other) {
        return kind == otherKind && kind != AccountCardKind.ASK_SAVE && Objects.equals(account.id(), other.id()) && (other.id() != null || account.equals(other));
    }


    /** 사람이 카드에 넣은 번호와 이름표다. 넣지 않은 이름표는 띄울 때의 것을 쓴다. 번호는 그대로 담는다. */
    public BankAccountInput filled(BankAccountInput typed) {
        return labeled(typed, typed.number());
    }


    /**
     * 저장할지 묻는 카드의 이름표와 풀어 낸 번호다.
     *
     * @param typed 사람이 고친 이름표. 고치지 않은 칸은 띄울 때의 것을 쓴다. 고치지 않았으면 null
     */
    public BankAccountInput toSave(@Nullable BankAccountInput typed, byte[] number) {
        return typed == null ? BankAccountInput.of(account.owner(), account.holder(), account.bank(), account.nickname(), number) : labeled(typed, number);
    }


    private BankAccountInput labeled(BankAccountInput typed, byte[] number) {
        return BankAccountInput.of(Optional.ofNullable(typed.owner()).orElse(account.owner()), Optional.ofNullable(typed.holder()).orElse(account.holder()),
            Optional.ofNullable(typed.bank()).orElse(account.bank()), Optional.ofNullable(typed.nickname()).orElse(account.nickname()), number);
    }


    @Override
    public String toString() {
        return "AccountCardFace[kind=" + kind + ", state=" + state + "]";
    }
}
