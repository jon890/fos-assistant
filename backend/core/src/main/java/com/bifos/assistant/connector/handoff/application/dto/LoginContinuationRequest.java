package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.function.Supplier;

/**
 * 카드를 마친 뒤 사용자 메시지 없이 같은 답을 이어 가는 turn 하나를 여는 데 필요한 것이다.
 *
 * @param user 대화 주인
 * @param conversationId 이어 갈 대화
 * @param originExecutionId 그 넘기기를 낸 실행. 이어 간 답이 이 실행의 답에 붙는다
 * @param input Hermes 입력으로만 보내는 글. 사용자 메시지로 저장하지 않는다. 미룬 동안 온 글도 담을 수 있게 이어 가는 실행을 열 때 만든다
 * @param close 대화 잠금을 잡은 뒤 넘기기를 닫는다. 이미 닫혔으면 거짓이다
 * @param card 마친 카드의 번호. 같은 카드의 이어 가기를 두 번 미루지 않게 한다. 카드 없이 이어 가면 null
 * @param giveBack 닫은 뒤 이어 가는 실행이 생기기 전에 실패하면 할 일. 되돌리지 않으면 null
 * @param failedNotice 이어 가는 실행이 실패했을 때 대화에 남길 글이다. 카드를 되돌렸으면 그 안내가 대신 남는다. 기본 글을 쓰면 null
 * @param started 이어 가는 실행이 생기면 그 번호를 받는다. 알 필요가 없으면 null
 */
public record LoginContinuationRequest(CurrentUser user, Long conversationId, Long originExecutionId, Supplier<String> input, BooleanSupplier close,
    UUID card, GiveBack giveBack, String failedNotice, LongConsumer started) {

    /**
     * 닫은 카드를 되돌려 사용자가 다시 하게 하는 일이다.
     *
     * @param reopen 닫은 것을 되돌린다
     * @param notice 되돌린 뒤 대화에 남길 안내
     */
    public record GiveBack(Runnable reopen, String notice) {
    }


    public LoginContinuationRequest(CurrentUser user, Long conversationId, Long originExecutionId, String text, BooleanSupplier close) {
        this(user, conversationId, originExecutionId, () -> text, close, null, null, null, null);
    }


    public LoginContinuationRequest(CurrentUser user, Long conversationId, Long originExecutionId, String text, BooleanSupplier close,
        UUID card, GiveBack giveBack) {
        this(user, conversationId, originExecutionId, () -> text, close, card, giveBack, null, null);
    }


    public String text() {
        return input.get();
    }


    public LoginContinuationRequest withFailedNotice(String notice) {
        return new LoginContinuationRequest(user, conversationId, originExecutionId, input, close, card, giveBack, notice, started);
    }


    public LoginContinuationRequest whenStarted(LongConsumer listener) {
        return new LoginContinuationRequest(user, conversationId, originExecutionId, input, close, card, giveBack, failedNotice, listener);
    }
}
