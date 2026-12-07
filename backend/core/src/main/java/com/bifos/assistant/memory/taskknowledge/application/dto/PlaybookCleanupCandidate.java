package com.bifos.assistant.memory.taskknowledge.application.dto;

import java.util.List;

/** 관리자가 편집 화면에서 열 수 있는 공용 파일 후보와 까닭이다. */
public record PlaybookCleanupCandidate(String path, List<TaskKnowledgeCleanupReason> reasons) {
}
