package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import java.time.Instant;

/**
 * 사람이 시킨 일을 받을 때 하루 한도를 보고 정한 계정이다.
 *
 * @param account 그 일이 끝까지 쓸 계정
 * @param switchedUntil 공용 한도를 다 써 자기 구독으로 넘겼으면 그 한도가 다시 채워지는 때. 넘기지 않았으면 null
 */
public record AcceptedQuota(AcceptedAccount account, Instant switchedUntil) {

    public static AcceptedQuota kept(AcceptedAccount account) {
        return new AcceptedQuota(account, null);
    }
}
