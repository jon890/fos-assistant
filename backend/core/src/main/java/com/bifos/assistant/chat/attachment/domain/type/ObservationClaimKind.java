package com.bifos.assistant.chat.attachment.domain.type;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.Arrays;

/** 관찰한 주장의 종류다. 관찰 본문(JSON)에 이름 그대로 저장되므로 값을 바꾸면 옛 관찰을 읽지 못한다. */
public enum ObservationClaimKind {
    /** 모델이 눈으로 본 것이다. */
    VISUAL,
    /** 모델이 읽은 글자다. */
    OCR,
    /** 사용자가 고친 것이다. 사용자 정정에만 쓴다. */
    USER;


    /** 이름이 똑같은 값만 읽는다. 앞뒤 공백, 순번 글, 모르는 글은 null 이고 입력 검사가 거절한다. */
    @JsonCreator
    static ObservationClaimKind of(String value) {
        return Arrays.stream(values()).filter(it -> it.name().equals(value)).findFirst().orElse(null);
    }
}
