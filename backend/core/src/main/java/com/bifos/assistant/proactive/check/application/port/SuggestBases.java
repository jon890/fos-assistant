package com.bifos.assistant.proactive.check.application.port;

import java.util.Set;

/**
 * 비서 제안의 근거 열쇠와 그 열쇠의 지금 제어다(docs/features/agent/task-catalog/design.md 의 「숨기기와 시작 기록(PR3)」). {@code proactive} 가 제안을
 * 받을 때 숨기거나 시작한 근거를 빼려고 부르고, 그 사건을 적는 {@code taskcatalog} 가 구현한다.
 */
public interface SuggestBases {

    /**
     * 정규화한 근거 글의 열쇠다. 사용자 데이터 key 에서 뽑은 key 로 낸 HMAC-SHA256 의 앞 32자(소문자 16진수)이고, KEK 가 없는 설치는 사용자 번호를 섞은
     * SHA-256 의 앞 32자다.
     *
     * @throws IllegalStateException 데이터 key 를 풀지 못할 때
     */
    String key(Long userId, String basis);


    /** 지금 숨겼거나 시작한 근거 열쇠다. 빼 달라고 한 근거는 넣지 않는다. 무엇을 언제까지 뺄지는 모델이 정한다. */
    Set<String> closed(Long userId);
}
