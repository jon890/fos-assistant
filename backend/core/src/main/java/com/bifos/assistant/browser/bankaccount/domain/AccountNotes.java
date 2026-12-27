package com.bifos.assistant.browser.bankaccount.domain;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;

/**
 * 계좌 줄의 {@code history} 칸에 두는 JSON 이다. 계좌가 없으면 요약도 없다. 저장하지 않기로 한 번호는 계좌를 모두 지워도 남으므로 key 번호를 따로 갖는다.
 *
 * @param summary 번호 대신 뒤 네 자리가 있는 계좌 목록의 암호문. 목록을 볼 때 번호를 풀지 않게 한다
 * @param declined 저장하지 않기로 한 번호의 뒤 네 자리 목록의 암호문
 * @param declinedKeyId {@code declined} 를 암호화한 데이터 key 번호
 */
public record AccountNotes(@Nullable String summary, @Nullable String declined, @Nullable Long declinedKeyId) {

    public static AccountNotes empty() {
        return new AccountNotes(null, null, null);
    }


    /** 읽지 못하면 빈 값이다. */
    public static Optional<AccountNotes> parse(String json) {
        try {
            return Optional.ofNullable(AccountJson.JSON.readValue(json, AccountNotes.class));
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }


    public AccountNotes withSummary(@Nullable String next) {
        return new AccountNotes(next, declined, declinedKeyId);
    }


    public AccountNotes withDeclined(@Nullable String next, @Nullable Long keyId) {
        return new AccountNotes(summary, next, keyId);
    }


    public String toJson() {
        return AccountJson.JSON.writeValueAsString(this);
    }
}
