package com.bifos.assistant.quality.screenaction.domain;

/** 서버가 차례 도중 동작을 거절했다. 차례 기다리기를 끝내고 문항 비우기로 넘어간다. */
public final class EvalActionRejected extends RuntimeException {

    public EvalActionRejected(String reason) {
        super(reason);
    }
}
