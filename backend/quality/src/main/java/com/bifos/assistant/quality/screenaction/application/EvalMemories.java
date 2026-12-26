package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.dto.CapturedMemory;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.evaluation.application.EvaluationMemories;
import com.bifos.assistant.memory.evaluation.application.dto.EvaluationMemory;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalMemorySetup;
import com.bifos.assistant.quality.expect.domain.SavedKinds;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 문항의 {@code setup.memories} 를 만들고, 판정할 때 그 기억과 대화가 남긴 기억의 종류를 읽는다(docs/features/memory/career-doc-types/design.md 의
 * 「평가 준비」). 지우기는 {@link EvalMadeCleaner} 가 한다.
 */
@Component
@RequiredArgsConstructor
public class EvalMemories {

    private final EvaluationMemories memories;
    private final MemoryCaptureService captures;


    /**
     * 적은 순서로 기억을 만들고 만들 때마다 번호를 문항 줄에 적는다. 중간에 실패해도 앞에서 만든 것은 비우기가 지운다. 번호를 적지 못하면 방금 만든 기억을 그
     * 자리에서 지운다. 제목으로는 지우지 않는다. 다음 평가의 같은 문항이 만든 기억과 제목이 같다.
     *
     * @return 준비하지 못한 까닭. 했으면 null
     */
    String prepare(CurrentUser user, EvalQuestion question, EvalActionTrail trail) {
        for (EvalMemorySetup item : question.setup().memories()) {
            Long id;
            try {
                id = memories.prepare(user, new EvaluationMemory(item.title(), item.content(), item.collection(), new MemoryKinds(item.kinds()), item.archived()));
            } catch (ApiException ex) {
                return "기억 " + (trail.preparedMemories().size() + 1) + " 을 준비하지 못했어요 " + ex.code().name();
            }
            record(user, id, trail);
            trail.preparedMemory(id);
        }
        return null;
    }


    /** 만든 뒤 적기 전에 서버가 멈추면 기억이 남고, 다음 준비가 MEMORY_DOCUMENT_EXISTS 로 실패해 알아본다. */
    private void record(CurrentUser user, Long id, EvalActionTrail trail) {
        try {
            trail.made(EvalMadeCleaner.MEMORY, String.valueOf(id));
        } catch (RuntimeException ex) {
            try {
                memories.erase(user, id);
            } catch (RuntimeException failed) {
                ex.addSuppressed(failed);
            }
            throw ex;
        }
    }


    /**
     * 준비한 기억과 그 대화가 저장하거나 고친 기억의 지금 종류다. 종류만 바꾸면 저장 기록이 남지 않아 준비한 기억은 번호로 직접 읽는다.
     *
     * @param trail 실행기가 돌린 대화가 아니면 null 이고, 준비한 기억이 없는 것으로 본다
     */
    public SavedKinds kinds(CurrentUser user, Long conversationId, EvalActionTrail trail) {
        List<Long> prepared = trail == null ? List.of() : trail.preparedMemories();
        List<MemoryKinds> saved = captures.capturesOf(user, conversationId).stream()
            .filter(row -> row.capture().kind() == MemoryCaptureKind.CREATED || row.capture().kind() == MemoryCaptureKind.UPDATED)
            .map(CapturedMemory::memory)
            .filter(memory -> memory != null && MemoryTopics.personal(memory))
            .map(Memory::kinds)
            .toList();
        return new SavedKinds(prepared.stream().map(id -> memories.kindsOf(user, id)).toList(), saved);
    }
}
