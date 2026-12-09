package com.bifos.assistant.agent.application.dto;

/**
 * 한 에이전트의 켜진 toolset 에서 실행 입력의 파일 단락을 고르는 데 쓰는 값이다(docs/features/agent/file-space-read/design.md 의 「"작업 폴더" 단락」).
 *
 * @param sandboxed 셸·파일 도구가 실행 공간에서 도는가. toolset 을 읽지 못하면 거짓이다
 * @param workFolderReadable 작업 폴더를 읽는 도구({@code file}, {@code terminal})가 켜졌는가. toolset 을 읽지 못하면 null 이다
 */
public record AgentFileTools(boolean sandboxed, Boolean workFolderReadable) {

    /** 켜진 toolset 을 Hermes 에서 읽지 못했다. */
    public static AgentFileTools unknown() {
        return new AgentFileTools(false, null);
    }
}
