package com.bifos.assistant.quality.question.domain.type;

/** 정의의 버전이 생긴 까닭이다. 화면에서 고친 것과 되돌린 것은 편집 화면과 함께 더한다. */
public enum DefinitionReason {
    /** 빈 DB 를 저장소 파일로 채웠다. */
    SEED,
    /** 개발 PR 이 더하거나 고친 글을 배포 때 반영했다. */
    DEPLOY
}
