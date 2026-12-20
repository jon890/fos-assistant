package com.bifos.assistant.task.application.port;

import java.util.Collection;
import java.util.Set;

/**
 * 할 일 보드 대기 카드에서 다시 시킨 멈춤을 묻는다(docs/features/agent/task-catalog/design.md 의 「이어 하기(PR3)」). 브리핑의 [이어 하기] 가 보드에서 이미 다시 시킨
 * 일을 이어 가는 중으로 본다. 보드의 표시는 층 순서에서 위인 {@code taskcatalog} 가 가지므로 그쪽이 구현한다. 읽기만 한다.
 */
public interface TabResumes {

    /** 그 사용자의 그 멈춤 열쇠 가운데 지금 탭의 제어가 「다시 시킴」 인 것이다. */
    Set<String> resumedStops(Long userId, Collection<String> keys);
}
