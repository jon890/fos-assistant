package com.bifos.assistant.chat.artifact.application.dto;

import org.jspecify.annotations.Nullable;

/**
 * 「내 파일」 문서 하나를 실행 공간에 놓은 결과다.
 *
 * @param path 에이전트가 볼 파일 경로. {@link Status#PLACED} 일 때만 있다
 */
public record VaultDocumentPlace(Status status, @Nullable String path) {

    /** 놓은 결과의 종류다. */
    public enum Status {
        PLACED,
        /** 없거나 지웠거나 남의 파일이다. */
        NOT_FOUND,
        /** 대화 첨부의 크기 상한을 넘었다. */
        TOO_LARGE,
        /** 읽기 자리가 나지 않았다. */
        BUSY
    }


    public static VaultDocumentPlace of(Status status) {
        return new VaultDocumentPlace(status, null);
    }
}
