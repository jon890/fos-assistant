package com.bifos.assistant.quality.question.domain.type;

/** 정의의 버전이 생긴 까닭이다. */
public enum DefinitionReason {
    /** 빈 DB 를 저장소 파일로 채웠다. */
    SEED,
    /** 개발 PR 이 더하거나 고친 글이다. 배포 때 반영했거나, 기다리던 글을 관리자가 받았다. */
    DEPLOY,
    /** 관리자가 화면에서 더하거나 고쳤다. */
    EDIT,
    /** 관리자가 앞 버전의 글로 되돌렸다. */
    RESTORE
}
