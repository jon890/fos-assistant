package com.bifos.assistant.mcp.tool.memory.domain;

import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * 저장과 찾기 도구가 함께 쓰는 {@code kinds} 인자의 이름과 설명이다. 계약은 {@code docs/features/memory/career-doc-types/design.md} 의
 * 「종류를 붙이는 도구」 가 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryKindArguments {
    /** 도구들이 함께 쓰는 인자 이름이다. */
    public static final String FIELD = "kinds";
    /** 종류의 수다. {@link MemoryKind} 와 같은지 테스트가 본다. */
    public static final int MAX = 6;
    /** 칸 설명이다. 표시에 넣으려고 상수로 두고, {@link MemoryKind} 와 같은지 테스트가 본다. */
    public static final String DESCRIPTION = "커리어 문서의 종류. career=경력(지난 경력과 담당 업무, 경험의 경계), role-preference=역할 선호(찾는 일과 피하는 일, 회사를 고르는 기준), "
        + "application=지원 이력(지원했거나 준비하는 회사와 단계, 결과), resume=이력서(이력서의 방향, 강조할 내용, 정리한 요약. 원본은 근거 폴더에 둔다), "
        + "study=공부(배우는 주제와 진도, 학습 관심사), interview=면접 준비(예상 질문, 연습 결과, 보완할 점)";


    /**
     * {@code memory_read} 의 본문 뒤에 붙일 지금 종류 줄이다. 내용만 고칠 때 비서가 종류를 새로 짐작하지 않게 한다. 종류가 없으면 빈 글이라 커리어가 아닌 글의 결과는 그대로다.
     */
    public static String lineOf(MemoryKinds kinds) {
        return kinds.isEmpty() ? "" : "\n\n[지금 종류(kinds): " + String.join(", ", kinds.keys()) + ". 이 줄은 본문이 아니다]";
    }


    /** {@code kinds} 를 줬는가. {@code null} 은 주지 않은 것이다. */
    public static boolean given(JsonNode arguments) {
        return arguments.hasNonNull(FIELD);
    }
}
