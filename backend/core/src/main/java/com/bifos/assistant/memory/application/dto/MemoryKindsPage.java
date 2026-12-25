package com.bifos.assistant.memory.application.dto;

import java.util.List;

/**
 * 종류로 찾은 결과 한 페이지다. 전체 개수나 볼 수 없는 문서가 있다는 표시를 두지 않는다.
 *
 * @param nextCursor 다음 페이지의 커서. 마지막 페이지면 null 이다
 */
public record MemoryKindsPage(List<MemoryKindsItem> items, String nextCursor) {

    public MemoryKindsPage {
        items = List.copyOf(items);
    }
}
