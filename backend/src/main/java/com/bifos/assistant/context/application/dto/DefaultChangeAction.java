package com.bifos.assistant.context.application.dto;

/** 기본값이 바뀐 절에 관리자가 고르는 처리다(스펙 {@code docs/features/admin/shared-instructions/spec.md} 의 REQ6). */
public enum DefaultChangeAction {
    /** 새 기본값으로 바꾼다. 기본값으로 되돌리기와 같다. */
    ADOPT,
    /** 고친 글을 유지한다. 글과 이력은 그대로 두고 기준만 지금 기본값으로 옮긴다. */
    KEEP
}
