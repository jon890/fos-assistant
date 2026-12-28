package com.bifos.assistant.mcp.tool.file.application.dto;

import org.jspecify.annotations.Nullable;

/** 내 파일을 찾거나 읽지 못한 까닭이다. */
public record FileSpaceFailure(Status status, String message) {

    /** 도구 결과에 이름 그대로 나간다. */
    public enum Status {
        /** 요청자 혼자 쓰는 에이전트가 아니다. */
        NOT_ALLOWED,
        INVALID_LINK,
        NOT_FOUND,
        UNSUPPORTED_FORMAT,
        UNREADABLE_TEXT,
        /** 문서가 대화 첨부의 크기 상한을 넘었다. */
        TOO_LARGE,
        UNAVAILABLE
    }

    /** 읽지 못하는 형식이거나 놓지 못한 문서다. 제목과 설명은 준다. */
    public record Unsupported(Status status, String title, @Nullable String description, @Nullable String format, String link, String message) {
    }
}
