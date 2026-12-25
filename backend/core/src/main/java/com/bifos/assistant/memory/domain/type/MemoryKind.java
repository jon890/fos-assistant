package com.bifos.assistant.memory.domain.type;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Optional;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 커리어 문서의 종류다(ADR-20261225 / career-document-kinds). 도구 정의와 인자 검사가 이 목록에서 만들어진다. 칸에는 {@link #key} 를 이 순서로 적는다.
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum MemoryKind {
    CAREER("career", "경력", "지난 경력과 담당 업무, 경험의 경계"),
    ROLE_PREFERENCE("role-preference", "역할 선호", "찾는 일과 피하는 일, 회사를 고르는 기준"),
    APPLICATION("application", "지원 이력", "지원했거나 준비하는 회사와 단계, 결과"),
    RESUME("resume", "이력서", "이력서의 방향, 강조할 내용, 정리한 요약. 원본은 근거 폴더에 둔다"),
    STUDY("study", "공부", "배우는 주제와 진도, 학습 관심사"),
    INTERVIEW("interview", "면접 준비", "예상 질문, 연습 결과, 보완할 점");


    /** 칸에 저장하고 도구가 주고받는 글자다. */
    @JsonValue
    private final String key;
    private final String label;
    /** 그 종류의 문서가 담는 것이다. 도구 정의에 싣는다. */
    private final String holds;


    public static Optional<MemoryKind> ofKey(String key) {
        return Arrays.stream(values()).filter(kind -> kind.key.equals(key)).findFirst();
    }
}
