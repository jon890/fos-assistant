package com.bifos.assistant.agent.application.port;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * 에이전트 표 밖에서 이미 쥐고 있는 profile 이름을 알려 준다. {@code AllowedPersonProfileNames} 가 {@code user} 의 허용 목록으로 답한다.
 */
public interface ReservedProfileNames {

    /** 허용 목록의 누군가가 그 profile 이름을 쓰고 있는가. */
    boolean reservedByPerson(String profileName);


    /** 그 메일의 사람이 허용 목록에서 쥔 기본 profile 이다. 허용 목록에 없거나 꺼진 사람이면 비어 있다. */
    Optional<String> profileOf(String email);


    /**
     * 그 사용자들이 허용 목록에서 쥔 기본 profile 이다. 사용자 번호에서 profile 로 가는 표이고, 허용 목록에 없거나 꺼진 사람은 들지 않는다.
     * 한 번에 읽어 목록이 사용자마다 조회하지 않게 한다.
     */
    Map<Long, String> profilesOfUsers(Collection<Long> userIds);
}
