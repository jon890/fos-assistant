package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.application.MemoryRevisionWriter;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalTaskKnowledgeReview;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalTaskKnowledgeReview.Action;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사용자가 확인한 개인 요령을 그대로 두거나 보관한다. */
@Service
@RequiredArgsConstructor
public class PersonalTaskKnowledgeReviews {

    private final TaskKnowledge knowledge;
    private final MemoryRevisionWriter revisions;
    private final TaskKnowledgeCleanup cleanup;


    @Transactional
    public void review(CurrentUser user, Long id, PersonalTaskKnowledgeReview request) {
        Memory item = lockActive(user, id, request.expectedRevision());
        if (request.action() == Action.ARCHIVE) {
            revisions.archiveLockedDocument(user, item);
        } else {
            cleanup.keep(item);
        }
    }


    private Memory lockActive(CurrentUser user, Long id, int expectedRevision) {
        Memory memory = knowledge.lockPersonal(user, id);
        TaskKnowledge.requireRevision(memory, expectedRevision);
        if (memory.retrieval() == MemoryRetrieval.ARCHIVE) {
            throw invalidReview();
        }
        return memory;
    }


    private static ApiException invalidReview() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "개인 요령의 정리 요청을 확인해 주세요.");
    }
}
