package com.bifos.assistant.user.infra.projection;

import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
/** 사용자 번호와 그 사람이 허용 목록에서 쥔 기본 profile 이다. {@link AllowedPersonRepository#findProfilesOfUsers} 가 별칭으로 채우는 projection 이다. */
public interface UserHermesProfileRow {

    Long getUserId();


    String getProfile();
}
