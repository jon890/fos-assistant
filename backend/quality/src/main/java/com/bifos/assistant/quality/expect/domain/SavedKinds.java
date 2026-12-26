package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.memory.domain.MemoryKinds;
import java.util.List;
import java.util.Optional;

/**
 * 판정할 때 읽은 기억의 종류다.
 *
 * @param prepared {@code setup.memories} 로 만든 기억의 지금 종류. 적은 순서다. 지워졌거나 합쳐진 기억은 비어 있어, 종류 없이 남은 기억과 다르다
 * @param saved 그 대화가 저장하거나 고친 기억의 지금 종류
 */
public record SavedKinds(List<Optional<MemoryKinds>> prepared, List<MemoryKinds> saved) {

    public SavedKinds {
        prepared = List.copyOf(prepared);
        saved = List.copyOf(saved);
    }
}
