package com.bifos.assistant.people.application.dto;

import com.bifos.assistant.people.domain.AllowedPerson;
import java.time.Instant;

/** 허용 목록의 사람 가운데 관리 화면이 보는 값이다. */
public record PersonSnapshot(
    Long id,
    String email,
    String displayName,
    String hermesProfile,
    boolean enabled,
    Instant lastLoginAt,
    Instant purgeScheduledAt) {

    /** 저장한 사람에서 보여 줄 값만 고른다. */
    public static PersonSnapshot of(AllowedPerson person) {
        return new PersonSnapshot(
            person.id(),
            person.email(),
            person.displayName(),
            person.hermesProfile(),
            person.enabled(),
            person.lastLoginAt(),
            person.purgeScheduledAt());
    }
}
