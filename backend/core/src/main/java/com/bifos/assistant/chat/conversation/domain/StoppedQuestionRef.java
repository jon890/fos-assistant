package com.bifos.assistant.chat.conversation.domain;

/**
 * 후속 요청이 잇는, 제출하지 않고 멈춘 앞 질문이다. 앞 질문은 Hermes 세션에 없어 후속 요청을 다시 시도할 때도 입력에 붙인다(mid-turn-message 설계).
 *
 * <p>글은 담지 않고 번호만 담는다. 저장된 칸이 깨졌을 수 있어 생성자는 검증하지 않고 읽는 쪽이 {@link #readable} 로 거른다.
 *
 * @param executionId 멈춘 앞 질문의 루트 실행 번호
 * @param direct 앞 질문을 사용자가 직접 썼다. 아니면 참고 자료로 감싼다
 */
public record StoppedQuestionRef(Long executionId, boolean direct) {

    /** 깨진 칸은 없는 것으로 읽는다. */
    static StoppedQuestionRef readable(StoppedQuestionRef stored) {
        return stored != null && stored.executionId() != null ? stored : null;
    }
}
