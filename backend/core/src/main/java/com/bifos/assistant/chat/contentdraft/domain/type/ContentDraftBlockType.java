package com.bifos.assistant.chat.contentdraft.domain.type;

import java.util.Arrays;
import java.util.Optional;

/** 원고 블록의 종류다. 모델이 보내는 글, 저장한 원고, 요청 해시가 {@link #key} 를 쓰므로 값을 바꾸면 옛 원고를 읽지 못한다. */
public enum ContentDraftBlockType {
    PARAGRAPH("paragraph"),
    IMAGE("image"),
    STICKER("sticker"),
    MAP("map");


    private final String key;


    ContentDraftBlockType(String key) {
        this.key = key;
    }


    public String key() {
        return key;
    }


    /** 블록의 {@code type} 글이 이 종류인가. 모르는 글이면 거짓이다. */
    public boolean matches(String value) {
        return key.equals(value);
    }


    /** 모르는 글이면 빈 값이고 부르는 쪽이 자기 오류로 거절한다. */
    public static Optional<ContentDraftBlockType> of(String value) {
        return Arrays.stream(values()).filter(type -> type.matches(value)).findFirst();
    }
}
