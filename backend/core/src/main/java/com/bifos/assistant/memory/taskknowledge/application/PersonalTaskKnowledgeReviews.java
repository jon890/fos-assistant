package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.application.MemoryRevisionWriter;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalTaskKnowledgeReview;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalTaskKnowledgeReview.Action;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사용자가 확인한 개인 요령을 보관하거나, 같은 사이트의 다른 요령에 합친다. */
@Service
@RequiredArgsConstructor
public class PersonalTaskKnowledgeReviews {

    private final TaskKnowledge knowledge;
    private final MemoryRevisionWriter revisions;
    private final TaskKnowledgeCleanup cleanup;
    private final TaskKnowledgeRepository entries;


    @Transactional
    public void review(CurrentUser user, Long id, PersonalTaskKnowledgeReview request) {
        if (request.action() == Action.MERGE) {
            merge(user, id, request);
            return;
        }
        if (request.targetId() != null || request.targetRevision() != null || request.content() != null) {
            throw invalidReview();
        }
        Memory item = lockActive(user, id, request.expectedRevision());
        if (request.action() == Action.ARCHIVE) {
            revisions.archiveLockedDocument(user, item);
        } else {
            cleanup.keep(item);
        }
    }


    private void merge(CurrentUser user, Long id, PersonalTaskKnowledgeReview request) {
        Long targetId = request.targetId();
        String content = request.content();
        if (targetId == null || targetId.equals(id) || request.targetRevision() == null || content == null || content.isBlank()
            || MemorySecrets.present(content)) {
            throw invalidReview();
        }
        // 서로 반대 방향으로 합치는 요청도 같은 번호 순으로 잠근다.
        boolean sourceFirst = id < targetId;
        Memory first = lockActive(user, sourceFirst ? id : targetId, sourceFirst ? request.expectedRevision() : request.targetRevision());
        Memory second = lockActive(user, sourceFirst ? targetId : id, sourceFirst ? request.targetRevision() : request.expectedRevision());
        Memory source = sourceFirst ? first : second;
        Memory target = sourceFirst ? second : first;
        String site = TaskKnowledge.siteOf(source);
        if (site == null || !site.equals(TaskKnowledge.siteOf(target))) {
            throw invalidReview();
        }
        entries.clearFailures(target.id(), target.revision());
        revisions.reviseLockedDocument(user, target, content.strip(), target.retrieval());
        target.provenance(target.provenance().with(source.provenance().marks()));
        revisions.archiveLockedDocument(user, source);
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
