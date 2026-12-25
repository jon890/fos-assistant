package com.bifos.assistant.chat.attachment.domain.type;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.Arrays;

/** 관찰한 주장의 확신이다. 관찰 본문(JSON)에 이름 그대로 저장되므로 값을 바꾸면 옛 관찰을 읽지 못한다. */
public enum ObservationConfidence {
    /** 확인했다. */
    CONFIRMED,
    /** 확실하지 않다. */
    UNCERTAIN;


    /** 이름이 똑같은 값만 읽는다. 앞뒤 공백, 순번 글, 모르는 글은 null 이고 입력 검사가 거절한다. */
    @JsonCreator
    static ObservationConfidence of(String value) {
        return Arrays.stream(values()).filter(it -> it.name().equals(value)).findFirst().orElse(null);
    }
}
