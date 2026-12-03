package com.bifos.assistant.memory.domain.type;

/** 에이전트가 {@code memory_remember} 나 지식 도구로 남긴 기록이 무엇을 했는지다(ADR-20261204 / memory-direct-save). */
public enum MemoryCaptureKind {
    /** 바로 저장해 새 항목을 만들었다. 되돌리면 그 항목을 지운다. */
    CREATED,
    /** 바로 저장해 기존 항목의 본문을 고쳤다. 되돌리면 고치기 전의 판으로 돌린다. */
    UPDATED,
    /** 제안으로 남겼다. 사람이 받아들이거나 거절한다. */
    PROPOSED,
    /** 지식 문서를 바로 보관했다. 되돌리면 보관 전의 판으로 돌린다(ADR-20261203 / personal-knowledge). */
    ARCHIVED;


    /** 기존 항목을 고친 기록인가. 되돌리면 앞 판으로 돌린다. */
    public static boolean revised(MemoryCaptureKind kind) {
        return kind == UPDATED || kind == ARCHIVED;
    }
}
