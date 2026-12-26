package com.bifos.assistant.chat.modelask.application;

/** 부르는 쪽이 준 시간 안에 모델의 답이 오지 않았다. */
final class AnswerTimedOut extends RuntimeException {

    AnswerTimedOut(Throwable cause) {
        super(cause);
    }
}
