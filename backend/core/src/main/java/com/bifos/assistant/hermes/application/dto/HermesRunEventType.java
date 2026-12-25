package com.bifos.assistant.hermes.application.dto;

import com.bifos.assistant.runtime.application.dto.RunEventKind;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * Hermes 실행 스트림의 사건 이름 가운데 우리가 아는 것이다.
 *
 * <p>모르는 이름은 빈 값으로 읽는다. 받은 글자는 {@link HermesRunEvent#type()} 이 그대로 갖는다.
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum HermesRunEventType {
    RESET("reset", RunEventKind.OTHER),
    RUN_STARTED("run.started", RunEventKind.OTHER),
    RUN_STEERED("run.steered", RunEventKind.OTHER),
    MESSAGE_DELTA("message.delta", RunEventKind.MESSAGE_DELTA),
    MESSAGE_INTERIM("message.interim", RunEventKind.MESSAGE_INTERIM),
    REASONING_AVAILABLE("reasoning.available", RunEventKind.OTHER),
    TOOL_STARTED("tool.started", RunEventKind.TOOL_STARTED),
    TOOL_COMPLETED("tool.completed", RunEventKind.TOOL_COMPLETED),
    SUBAGENT_START("subagent.start", RunEventKind.SUBAGENT_STARTED),
    SUBAGENT_COMPLETE("subagent.complete", RunEventKind.SUBAGENT_COMPLETED),
    APPROVAL_REQUEST("approval.request", RunEventKind.OTHER),
    APPROVAL_RESPONDED("approval.responded", RunEventKind.OTHER),
    RUN_COMPLETED("run.completed", RunEventKind.RUN_COMPLETED),
    RUN_FAILED("run.failed", RunEventKind.RUN_FAILED),
    RUN_CANCELLED("run.cancelled", RunEventKind.RUN_CANCELLED),
    RUN_INTERRUPTED("run.interrupted", RunEventKind.RUN_INTERRUPTED);


    private static final Map<String, HermesRunEventType> BY_WORD = Arrays.stream(values())
        .collect(Collectors.toUnmodifiableMap(HermesRunEventType::word, Function.identity()));

    private final String word;

    /** 런타임에 묶이지 않는 종류다. 옮길 종류가 없으면 {@code OTHER} 다. */
    private final RunEventKind kind;


    /** 대소문자는 가리지 않는다. 모르는 이름과 null 은 빈 값이다. */
    public static Optional<HermesRunEventType> fromWord(String word) {
        return word == null ? Optional.empty() : Optional.ofNullable(BY_WORD.get(word.toLowerCase(Locale.ROOT)));
    }


    /** 실행이 끝났음을 알리는 사건인가. */
    public boolean terminal() {
        return kind.terminal();
    }
}
