package com.bifos.assistant.memory.taskknowledge.application.dto;

import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 비서가 한 절에 남길 overlay 전체다.
 *
 * @param visible 그 실행에 보이는 공용 원문. 공용 원문이 없는 사이트면 비어 있다
 * @param overlay 그 절의 줄 전체. 비어 있으면 보관한다
 * @param expectedRevision 이미 있는 overlay 를 고칠 때 읽은 버전. 없으면 null 이다
 * @param readRefs 같은 실행 트리가 읽은 작업 지식의 참조
 */
public record OverlayWriteRequest(String site, String section, Optional<PlaybookSite> visible, TaskOverlay overlay, Integer expectedRevision,
    Set<String> readRefs, Long executionId, Long conversationId, boolean externalRead, List<Mark> provenance) {
}
