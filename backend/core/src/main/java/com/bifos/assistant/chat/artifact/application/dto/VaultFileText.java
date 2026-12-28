package com.bifos.assistant.chat.artifact.application.dto;

/**
 * 「내 파일」 파일 하나의 글을 읽은 결과다(docs/features/agent/file-space-read/design.md 의 「읽기의 흐름」).
 *
 * @param status 읽은 결과
 * @param path 보관할 때의 뿌리 파일 상대 경로. 제목이 없을 때 보이는 이름을 만든다. 찾지 못했으면 null
 * @param title 붙인 제목. 없으면 null
 * @param description 한 줄 설명. 없으면 null
 * @param format 확장자. 형식 표에 없는 옛 보관본이면 null
 * @param text 정리한 글에서 요청한 자리부터 요청한 글자 수까지의 구간. {@link Status#READ} 일 때만 있다
 * @param total 정리한 글 전체의 글자 수(코드 포인트). {@link Status#READ} 가 아니면 0 이다
 */
public record VaultFileText(Status status, String path, String title, String description, String format, String text, int total) {

    /** 읽은 결과의 종류다. */
    public enum Status {
        /** 글을 읽었다. */
        READ,
        /** 없거나 지웠거나 남의 파일이다. 셋을 가르지 않는다. */
        NOT_FOUND,
        /** PDF, 워드, 파워포인트, 엑셀이다. 제목과 설명만 있고, 내용은 실행 공간에 놓아 에이전트가 읽는다. */
        DOCUMENT,
        /** 글도 문서도 아니다. 제목과 설명만 있다. */
        UNSUPPORTED_FORMAT,
        /** 글 형식이지만 UTF-8 로도 CP949 로도 풀리지 않았다. */
        UNREADABLE_TEXT,
        /** 읽기 자리가 나지 않았다. */
        BUSY
    }


    public static VaultFileText of(Status status) {
        return new VaultFileText(status, null, null, null, null, null, 0);
    }
}
