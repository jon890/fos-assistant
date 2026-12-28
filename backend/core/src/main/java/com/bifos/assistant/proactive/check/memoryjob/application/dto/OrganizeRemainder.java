package com.bifos.assistant.proactive.check.memoryjob.application.dto;

import com.bifos.assistant.memory.application.dto.OrganizeDocument;
import java.util.List;

/**
 * 하루 정리 실행 하나가 볼 문서를 끝내지 못한 앞 실행들이 읽었는지로 나눈 것이다.
 *
 * @param unread 앞 실행이 읽지 않았거나 읽은 뒤에 바뀐 문서
 * @param read 앞 실행이 지금 글을 읽은 문서. 정리를 마쳤다는 뜻은 아니다
 */
public record OrganizeRemainder(List<OrganizeDocument> unread, List<OrganizeDocument> read) {

    public OrganizeRemainder {
        unread = List.copyOf(unread);
        read = List.copyOf(read);
    }
}
