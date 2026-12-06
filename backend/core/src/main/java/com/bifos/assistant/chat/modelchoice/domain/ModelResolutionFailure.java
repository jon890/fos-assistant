package com.bifos.assistant.chat.modelchoice.domain;

/** 모델 해석과 실행 줄 생성의 실패를 구분해 해석 실패의 실행 줄을 남길 때 쓴다. */
public final class ModelResolutionFailure extends RuntimeException {

    public ModelResolutionFailure(RuntimeException cause) {
        super(cause);
    }


    public RuntimeException failure() {
        return (RuntimeException)getCause();
    }
}
