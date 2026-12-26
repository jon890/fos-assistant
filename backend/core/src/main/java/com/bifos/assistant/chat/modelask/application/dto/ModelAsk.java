package com.bifos.assistant.chat.modelask.application.dto;

import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Duration;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 모델에게 한 번 묻는 물음 하나다. {@link #toString()} 은 지시문과 입력을 내지 않는다.
 *
 * @param origin 무엇 때문에 묻는가
 * @param instructions 고정 지시문을 읽는다. 입력에 함께 담으면 null 을 준다. 실행 줄을 만든 뒤에 부르므로 읽지 못해도 실패한 줄이 남는다
 * @param answerLimit 자리의 한도보다 먼저 그만둘 때까지의 시간을 읽는다. 두지 않으면 null 을 준다. 부르는 때는 지시문과 같다
 * @param reader 답 글을 값으로 바꾼다. 답 글은 null 일 수 있다. 읽지 못했으면 null 을 준다
 */
public record ModelAsk<T>(
    CurrentUser user, ModelAskOrigin origin, Supplier<String> instructions, String input, Supplier<Duration> answerLimit, Function<String, T> reader) {

    /** 읽다 실패할 것이 없는 지시문으로 자리의 한도까지 기다린다. */
    public ModelAsk(CurrentUser user, ModelAskOrigin origin, String instructions, String input, Function<String, T> reader) {
        this(user, origin, () -> instructions, input, () -> null, reader);
    }


    @Override
    public String toString() {
        return "ModelAsk[kind=" + origin.kind() + "]";
    }
}
