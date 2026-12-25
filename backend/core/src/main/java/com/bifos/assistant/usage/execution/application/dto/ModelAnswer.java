package com.bifos.assistant.usage.execution.application.dto;

import com.bifos.assistant.runtime.application.dto.RunResult;

/**
 * 모델에게 한 번 물은 결과다. {@link #toString()} 은 답 글을 내지 않는다.
 *
 * @param value 읽은 답. 실패했거나 모델이 답 글을 내지 않았으면 null 일 수 있다
 * @param result 런타임이 준 결과. 받지 못했으면 null 이다. 받은 뒤에 실패해도 남는다
 * @param failureCode 실행 줄에 적은 오류 코드. 성공이면 null 이다
 */
public record ModelAnswer<T>(T value, RunResult result, String failureCode) {

    @Override
    public String toString() {
        return "ModelAnswer[received=" + (result != null) + ", failureCode=" + failureCode + "]";
    }
}
