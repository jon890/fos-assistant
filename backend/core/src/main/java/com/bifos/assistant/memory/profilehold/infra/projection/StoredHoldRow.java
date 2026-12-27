package com.bifos.assistant.memory.profilehold.infra.projection;

/** 가림이 있는 기억 줄의 번호와 가림 글(평문이나 암호문)이다. 쿼리의 별칭과 이름을 맞춘다. */
public interface StoredHoldRow {

    Long getId();


    String getProfileHold();
}
