package com.bifos.assistant.chat.delivery.application.dto;

import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.context.application.dto.ContextItem;
import java.util.List;

/**
 * 결과를 전하는 turn 의 Hermes 입력과 그 입력에 실은 결과 항목이다. 자동 turn 과 다시 전달이 함께 쓴다.
 *
 * <p>{@code input} 에 결과 본문이 들어 있어 {@link #toString()} 은 글자 수와 항목 수만 낸다.
 *
 * @param items 입력에 실은 순서의 결과 항목. 위임 결과가 먼저이고 그 뒤로 그 밖의 결과다
 * @param fromUnattendedWork 전하는 결과 가운데 사람이 시작하지 않은 일에서 나온 것이 있다
 * @param viewOnly 전하는 결과 가운데 바깥 서비스를 보기만 하는 실행에서 나온 것이 있다
 * @param evaluation 전하는 결과가 모두 품질 평가의 실행에서 나왔다
 * @param followedExecutionId 결과를 전하는 답이 AI 계정을 따를 실행. 결과마다 계정이 같아 첫 결과의 것이다. 모르면 null 이다
 * @param accepted 그 일을 받을 때 정한 AI 계정. {@code followedExecutionId} 보다 먼저 본다. 없으면 null 이다
 */
public record DeliveryInput(String input, List<ContextItem> items, boolean memoryReadOnly, boolean fromUnattendedWork, boolean viewOnly,
    boolean evaluation, Long followedExecutionId, AcceptedAccount accepted) {

    public DeliveryInput(String input, List<ContextItem> items) {
        this(input, items, false, true, false, false, null, null);
    }


    public DeliveryInput {
        items = items == null ? List.of() : List.copyOf(items);
    }


    /** 본문이 로그에 남지 않게 글자 수와 항목 수만 낸다. */
    @Override
    public String toString() {
        return "DeliveryInput[chars=" + input.length() + ", items=" + items.size() + "]";
    }
}
