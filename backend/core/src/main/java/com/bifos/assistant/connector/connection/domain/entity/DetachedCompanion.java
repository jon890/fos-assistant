package com.bifos.assistant.connector.connection.domain.entity;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 연결이 다른 에이전트에 남아 있어도 이 에이전트에서 사용자가 직접 뗀 선택은 보존한다. */
@Entity
@Table(name = "detached_companion")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DetachedCompanion {

    @EmbeddedId
    private DetachedCompanionId id;


    public DetachedCompanion(DetachedCompanionId id) {
        this.id = id;
    }
}
