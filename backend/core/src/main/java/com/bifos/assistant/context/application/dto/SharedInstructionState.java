package com.bifos.assistant.context.application.dto;

/** 공통 지침 절의 상태다. 저장하지 않고 읽을 때 정한다({@code docs/features/admin/shared-instructions/design.md} 의 「저장할 곳」). */
public enum SharedInstructionState {
    /** 고친 글이 없어 배포된 기본값을 따른다. */
    DEFAULT,
    /** 고친 글을 쓰고, 마지막 저장 때의 기본값이 지금 기본값과 같다. */
    MODIFIED,
    /** 고친 글을 쓰지만 배포로 기본값이 마지막 저장 때와 달라졌다. 관리자가 새 기본값으로 바꾸거나 고친 글을 유지할 때까지 이 상태다. */
    DEFAULT_CHANGED
}
