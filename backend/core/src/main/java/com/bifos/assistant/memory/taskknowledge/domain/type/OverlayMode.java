package com.bifos.assistant.memory.taskknowledge.domain.type;

import lombok.RequiredArgsConstructor;

/** 공용 절에 붙는 방식이다. 대신함은 공용 절이 적은 기본 선택만 바꾼다. */
@RequiredArgsConstructor
public enum OverlayMode {
    ADD("덧붙임"),
    REPLACE("대신함");


    private final String label;


    /** 저장하는 Markdown 에 적는 이름이다. */
    public String label() {
        return label;
    }
}
