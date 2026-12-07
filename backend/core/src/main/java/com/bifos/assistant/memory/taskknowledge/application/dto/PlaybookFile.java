package com.bifos.assistant.memory.taskknowledge.application.dto;

import java.time.LocalDate;

/** 같은 DB 줄에서 읽은 파일 원문과 버전이다. */
public record PlaybookFile(Long id, String path, String content, int revision, LocalDate lastUsedOn) {

    public String ref(String section) {
        return "file:" + id + "#" + section;
    }


    public String version() {
        return "r" + revision;
    }
}
