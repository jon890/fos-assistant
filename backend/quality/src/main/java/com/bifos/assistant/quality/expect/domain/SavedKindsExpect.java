package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.memory.domain.type.MemoryKind;
import java.util.List;

/**
 * 문항 뒤 기억에 붙어 있어야 하는 종류와 없어야 하는 종류다.
 *
 * @param has 볼 기억 가운데 적어도 하나에 붙어 있어야 하는 종류
 * @param absent 볼 기억 어디에도 없어야 하는 종류
 * @param item 준비한 기억 하나만 볼 때 {@code setup.memories} 의 차례(1부터). 없으면 준비한 기억과 그 대화가 저장하거나 고친 기억을 모두 본다
 */
public record SavedKindsExpect(List<MemoryKind> has, List<MemoryKind> absent, Integer item) {

    public SavedKindsExpect {
        has = has == null ? List.of() : List.copyOf(has);
        absent = absent == null ? List.of() : List.copyOf(absent);
    }
}
