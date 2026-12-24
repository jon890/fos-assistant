package com.bifos.assistant.memory.taskknowledge.application.dto;

/**
 * 제안을 낸 사람에게만 주는 검토 전 제안이다. 제안자의 수나 지문은 담지 않는다.
 *
 * @param heard 사용자의 말로만 낸 제안이다. 거짓이면 사이트에서 읽은 글이 섞였을 수 있다
 */
public record PendingProposal(Long id, int revision, String section, String body, boolean heard) {

    public String ref() {
        return "proposal:" + id;
    }


    public String version() {
        return "r" + revision;
    }
}
