package com.bifos.assistant.memory.evaluation.application.dto;

import com.bifos.assistant.memory.domain.MemoryKinds;

/**
 * 평가 문항 앞에 만들 기억 하나다.
 *
 * @param collection 둘 영역. 개인 지식({@code knowledge})은 문서만 두므로 받지 않는다
 * @param archived 참이면 보관한 채로 만든다
 */
public record EvaluationMemory(String title, String content, String collection, MemoryKinds kinds, boolean archived) {

    /** 제목과 본문을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "EvaluationMemory[collection=" + collection + ", kinds=" + kinds + ", archived=" + archived + "]";
    }
}
