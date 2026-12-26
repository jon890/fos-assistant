package com.bifos.assistant.mcp.tool.payment.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** {@code browser_handoff} 의 {@code type} 이다. 결제가 아닌 값은 넘기기 카드의 종류를 갖는다. */
@RequiredArgsConstructor
public enum HandoffType {
    /** 비서가 제출한 결제 뒤의 본인 확인이다. 화면 넘기기 카드가 아니라 결제 묶음의 인증 넘기기로 간다. */
    PAYMENT(null),
    HUMAN_CHECK("bot_check"),
    CAPTCHA("captcha"),
    IDENTITY("device_check"),
    UNKNOWN_SCREEN("unexpected_page"),
    NO_PROGRESS("unexpected_page"),
    /** 사용자가 넘기라고 했다. 횟수를 세지 않고 카드가 "말씀하신 대로" 로 알린다. */
    USER_ASKED("unexpected_page");


    private final @Nullable String need;


    /** 비서가 주고받는 글자로 찾는다. 대소문자를 가린다. */
    static Optional<HandoffType> of(String wire) {
        return Arrays.stream(values()).filter(type -> type.wire().equals(wire)).findFirst();
    }


    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }


    /** 카드가 쓰는 넘기기 종류의 소문자 이름이다({@code BrowserTabRequests.handOffScreen}). 결제면 null 이다. */
    public @Nullable String need() {
        return need;
    }


    /** 막힌 까닭과 사람이 할 일을 모두 적어야 넘기는 종류인가. */
    public boolean needsExplanation() {
        return this == UNKNOWN_SCREEN || this == NO_PROGRESS;
    }
}
