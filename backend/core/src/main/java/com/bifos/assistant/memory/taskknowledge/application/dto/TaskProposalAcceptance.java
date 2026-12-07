package com.bifos.assistant.memory.taskknowledge.application.dto;

import java.util.Map;

/** 기존 파일 한 개의 편집, 새 사이트 원문, 또는 막힘 확인에 필요한 값이다. */
public record TaskProposalAcceptance(int expectedProposalRevision, String path, Integer expectedRevision, String content,
    Map<String, String> files) {

    public boolean confirmationOnly() {
        return path == null && expectedRevision == null && content == null && files == null;
    }
}
