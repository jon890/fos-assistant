package com.bifos.assistant.memory.taskknowledge.domain.type;

import lombok.RequiredArgsConstructor;

/** overlay 가 받는 두 종류다. 화면 위치나 절차를 담는 종류는 두지 않는다. */
@RequiredArgsConstructor
public enum OverlayKind {
    USUAL_OPTION("늘 쓰는 옵션"),
    DO_NOT("하지 않기");


    private final String label;


    /** 저장하는 Markdown 에 적는 이름이다. */
    public String label() {
        return label;
    }
}
