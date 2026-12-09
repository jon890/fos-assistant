package com.bifos.assistant.memory.taskknowledge.application.dto;

import com.bifos.assistant.shared.contract.memory.TaskKnowledgeCleanupReason;
import java.util.List;

/** 관리자가 편집 화면에서 열 수 있는 공용 파일 후보와 까닭이다. {@code overlapLines} 는 브라우저 공통 요령과 같은 채 남은 줄이고 없으면 빈 목록이다. */
public record PlaybookCleanupCandidate(String path, List<TaskKnowledgeCleanupReason> reasons, List<String> overlapLines) {
}
