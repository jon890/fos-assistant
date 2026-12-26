package com.bifos.assistant.quality.domain.type;

/** 시나리오 단계의 행동이다. 단계 결과에 {@link #key} 글로 저장되고 관리자 화면이 읽는다. */
public enum ScenarioAction {
    SEND("send"),
    PRESS("press"),
    BRIEF("brief"),
    TASK("task");


    private final String key;


    ScenarioAction(String key) {
        this.key = key;
    }


    public String key() {
        return key;
    }


    /** 저장한 글이 이 행동인가. 모르는 글이면 거짓이다. */
    public boolean matches(String value) {
        return key.equals(value);
    }
}
