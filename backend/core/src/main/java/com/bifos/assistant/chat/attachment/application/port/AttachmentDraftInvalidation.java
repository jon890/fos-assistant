package com.bifos.assistant.chat.attachment.application.port;

/**
 * 첨부를 지우기 시작할 때 그 첨부를 가리키는 원고 revision 을 무효로 만든다.
 *
 * <p>구현은 위 하위 기능 {@code chat.contentdraft} 가 갖는다. 첨부 쪽은 원고 저장 방식을 모른다.
 */
public interface AttachmentDraftInvalidation {

    /** 그 대화에서 이 첨부를 가리키는 유효한 revision 을 무효로 만든다. 첨부 삭제를 요청하는 트랜잭션 안에서 부른다. */
    void invalidateForAttachment(Long conversationId, Long attachmentId);
}
