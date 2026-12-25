package com.bifos.assistant.chat.attachment.domain.type;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.Arrays;

/** 사진에서 본 범위다. 관찰 본문(JSON)에 이름 그대로 저장되므로 값을 바꾸면 옛 관찰을 읽지 못한다. */
public enum ObservationCoverageMode {
    /** 원본 전체다. */
    ORIGINAL,
    /** 줄인 전체다. */
    OVERVIEW,
    /** 잘라 본 구역이다. 구역 칸이 함께 있다. */
    CROP,
    /** 움직이는 사진의 첫 장이다. 장 번호는 0 이다. */
    FIRST_FRAME;


    /** 이름이 똑같은 값만 읽는다. 앞뒤 공백, 순번 글, 모르는 글은 null 이고 입력 검사가 거절한다. */
    @JsonCreator
    static ObservationCoverageMode of(String value) {
        return Arrays.stream(values()).filter(it -> it.name().equals(value)).findFirst().orElse(null);
    }
}
