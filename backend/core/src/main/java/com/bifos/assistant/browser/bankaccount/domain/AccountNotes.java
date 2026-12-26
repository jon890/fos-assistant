package com.bifos.assistant.browser.bankaccount.domain;

import java.util.Optional;
import tools.jackson.core.JacksonException;

/**
 * 계좌 줄의 {@code history} 칸에 두는 JSON 이다. 계좌가 없으면 요약도 없다.
 *
 * @param summary 번호 대신 뒤 네 자리가 있는 계좌 목록의 암호문. 목록을 볼 때 번호를 풀지 않게 한다
 */
public record AccountNotes(String summary) {

    public static AccountNotes empty() {
        return new AccountNotes(null);
    }


    /** 읽지 못하면 빈 값이다. */
    public static Optional<AccountNotes> parse(String json) {
        try {
            return Optional.ofNullable(AccountJson.JSON.readValue(json, AccountNotes.class));
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }


    public String toJson() {
        return AccountJson.JSON.writeValueAsString(this);
    }
}
