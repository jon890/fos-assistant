package com.bifos.assistant.chat.conversation.domain;

/**
 * 아침 브리핑에서 짚은 멈춘 일의 [이어 하기] 로 보낸 글이 어느 브리핑 답의 어느 항목에서 왔는지다(resume-yesterday 설계 「다시 시키기(PR2)」).
 *
 * <p>대기 글({@link PendingMessage})과 저장한 글의 경계({@link SentParts.Part})가 같은 값을 들고 간다. 사용자 글은 담지 않는다. 저장된 칸이
 * 반쯤 깨졌을 수 있어 생성자는 검증하지 않고, 읽는 쪽이 {@link #complete()} 로 거른 뒤 버린다. 생성자에서 던지면 그 칸 하나 때문에 대기 줄
 * 전체를 읽지 못한다.
 *
 * @param messageId 브리핑 답 메시지 번호
 * @param itemId 그 답의 결과 블록 항목 {@code resume} 속성 값({@code r1} 부터)
 */
public record ResumeRef(Long messageId, String itemId) {

    /** 두 칸이 모두 있다. */
    public boolean complete() {
        return messageId != null && itemId != null && !itemId.isBlank();
    }


    /** 깨진 칸은 없는 것으로 읽는다. */
    public static ResumeRef readable(ResumeRef stored) {
        return stored != null && stored.complete() ? stored : null;
    }
}
