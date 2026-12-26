package com.bifos.assistant.chat.modelask.application.dto;

import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Duration;
import java.util.function.Function;

/**
 * 모델에게 한 번 묻는 물음 하나다. {@link #toString()} 은 지시문과 입력을 내지 않는다.
 *
 * @param origin 무엇 때문에 묻는가
 * @param instructions 고정 지시문. 입력에 함께 담으면 null 이다
 * @param answerLimit 자리의 한도보다 먼저 그만둘 때까지의 시간. 두지 않으면 null 이다
 * @param reader 답 글을 값으로 바꾼다. 답 글은 null 일 수 있다. 읽지 못했으면 null 을 준다
 */
public record ModelAsk<T>(
    CurrentUser user, ModelAskOrigin origin, String instructions, String input, Duration answerLimit, Function<String, T> reader) {

    public ModelAsk(CurrentUser user, ModelAskOrigin origin, String instructions, String input, Function<String, T> reader) {
        this(user, origin, instructions, input, null, reader);
    }


    @Override
    public String toString() {
        return "ModelAsk[kind=" + origin.kind() + "]";
    }
}
