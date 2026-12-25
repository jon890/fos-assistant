package com.bifos.assistant.hermes.application.dto;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 실행 상태 글자 가운데 우리가 판정에 쓰는 것이다.
 *
 * <p>모르는 상태는 빈 값으로 읽고 도는 실행으로 다룬다. 받은 글자는 {@link HermesRunResult#status()} 가 그대로 갖는다. 실행 기록의 오류
 * 코드가 그 글자로 남기 때문이다.
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum HermesRunStatus {
    COMPLETED("completed", true),
    FAILED("failed", true),
    CANCELLED("cancelled", true),
    /** Hermes 가 재기동으로 잃은 실행이다. 해제하기 전까지 같은 session 의 뒤 실행이 대기에 머문다. */
    LOST("unknown", false),
    /** 우리가 멈추지 않았는데 {@link #CANCELLED} 로 끝난 실행에 우리가 붙이는 상태다. 실행 조회는 이 글자를 주지 않는다. */
    INTERRUPTED("interrupted", false);


    private final String word;

    /** 실행 조회가 이 상태를 답하면 실행이 끝난 것인가. */
    private final boolean terminalInLookup;


    /** 대소문자는 가리지 않는다. 모르는 상태와 null 은 빈 값이다. */
    public static Optional<HermesRunStatus> fromWord(String word) {
        if (word == null) {
            return Optional.empty();
        }
        String lower = word.toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(value -> value.word.equals(lower)).findFirst();
    }


    /** 받은 글자가 이 상태인가. */
    public boolean is(String received) {
        return fromWord(received).orElse(null) == this;
    }


    /** 실행 조회가 답한 글자가 끝난 상태인가. 모르는 상태를 끝난 것으로 읽으면 도는 실행을 잃는다. */
    public static boolean finished(String received) {
        return fromWord(received).map(HermesRunStatus::terminalInLookup).orElse(false);
    }
}
