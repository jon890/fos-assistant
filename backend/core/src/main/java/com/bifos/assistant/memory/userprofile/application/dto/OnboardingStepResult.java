package com.bifos.assistant.memory.userprofile.application.dto;

import java.util.Arrays;
import java.util.Optional;

/** 첫 방문 단계를 끝낸 방법이다. 요청의 {@code result} 가 이름 그대로다. */
public enum OnboardingStepResult {
    DONE,
    SKIPPED;


    /** 이름이 똑같은 값만 읽는다. 모르는 글이면 빈 값이다. */
    public static Optional<OnboardingStepResult> of(String value) {
        return Arrays.stream(values()).filter(result -> result.name().equals(value)).findFirst();
    }
}
