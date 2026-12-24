package com.bifos.assistant.people.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 허용 목록의 사람 하나와, 그 사람이 들어온 적이 있는지({@code app_user} 가 있는지)다.
 *
 * @param evaluation 배포 뒤 확인에 쓰는 평가 전용 사용자인가. 관리자 사용자 목록이 「평가용」 으로 표시한다
 * @param userIds 그 메일 주소의 사용자 번호. 들어온 적이 없으면 비어 있다. 주소의 대소문자만 다른 옛 사용자가 있으면 둘 이상이다
 */
public record PersonAccess(PersonSnapshot person, boolean joined, Instant lastConversationAt, boolean evaluation, List<Long> userIds) {

    public PersonAccess {
        userIds = List.copyOf(userIds);
    }
}
