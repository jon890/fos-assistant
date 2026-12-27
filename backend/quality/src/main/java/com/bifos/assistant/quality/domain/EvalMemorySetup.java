package com.bifos.assistant.quality.domain;

import com.bifos.assistant.memory.domain.type.MemoryKind;
import java.util.List;

/**
 * 문항 앞에 평가 사용자에게 만들 기억 하나다(docs/features/memory/career-doc-types/design.md 의 「평가 준비」). 만든 것은 문항 끝에 지운다.
 *
 * @param collection 둘 영역의 key
 * @param kinds 붙일 커리어 종류. 없으면 종류 없는 기억이다
 * @param archived 참이면 보관한 채로 만든다
 */
public record EvalMemorySetup(String title, String content, String collection, List<MemoryKind> kinds, boolean archived) {

    public EvalMemorySetup {
        kinds = kinds == null ? List.of() : List.copyOf(kinds);
    }
}
