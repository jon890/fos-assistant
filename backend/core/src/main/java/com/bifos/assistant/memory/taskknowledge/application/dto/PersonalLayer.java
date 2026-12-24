package com.bifos.assistant.memory.taskknowledge.application.dto;

import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import java.util.List;
import java.util.Optional;

/**
 * 한 사람이 한 사이트의 공용 원문에 덧대는 것이다. 그 실행에 보이지 않는 공용 절의 것은 담지 않는다.
 *
 * @param unavailable overlay 를 풀지 못했거나 제안을 읽지 못했다. 하지 말라고 한 것이 빠졌을 수 있다
 */
public record PersonalLayer(List<PersonalOverlay> overlays, List<PendingProposal> pendings, boolean unavailable) {


    public static final PersonalLayer EMPTY = new PersonalLayer(List.of(), List.of(), false);

    public boolean isEmpty() {
        return overlays.isEmpty() && pendings.isEmpty();
    }


    /** 접수 방식만 다른 절에도 같은 overlay 가 붙는다. */
    public Optional<PersonalOverlay> overlay(String section) {
        String key = TaskOverlay.sectionKey(section);
        return overlays.stream().filter(item -> item.section().equals(key)).findFirst();
    }


    public Optional<PendingProposal> pending(String section) {
        return pendings.stream().filter(item -> item.section().equals(section)).findFirst();
    }
}
