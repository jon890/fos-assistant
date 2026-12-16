package com.bifos.assistant.agent.application.port;

import java.util.List;

/**
 * 그룹이 쓰는 Memory collection 의 key 목록을 알려 준다. 목록을 가진 {@code memory} 가 구현한다.
 *
 * <p>{@code agent} 는 {@code memory} 를 import 하지 않는다. 기본 비서가 받는 영역을 계산하려고 목록만 이 port 로 받는다
 * ({@code docs/features/memory/memory-topic-thread/design.md} 의 「기본 비서가 받는 영역(PR1)」).
 */
public interface GroupMemoryCollections {

    /** 그 그룹의 collection key 를 화면 순서로 낸다. 개인 지식 collection 도 든다. */
    List<String> keysOf(Long groupId);
}
