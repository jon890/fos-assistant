package com.bifos.assistant.instruction.application;

import com.bifos.assistant.instruction.application.dto.InstructionVersion;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionDocument;
import com.bifos.assistant.instruction.domain.InstructionEdition;
import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.domain.InstructionReason;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.entity.MemoryRevisionId;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관리자가 지시문 하나를 읽고 저장하고 되돌린다. 권한은 부르는 쪽이 확인한다. 저장 로그에는 본문을 남기지 않는다.
 *
 * <p>글과 이력, 판 목록을 한 트랜잭션에서 쓴다. 저장한 글은 다음에 시작하는 실행부터 쓰인다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InstructionDocuments {

    private final InstructionRepository instructions;
    private final MemoryRevisionRepository revisions;
    private final InstructionStore store;


    /**
     * 모든 버전을 새것부터 읽는다. 첫 항목이 지금 글이다.
     *
     * <p>이력 표는 바뀌기 직전의 글과 그것을 바꾼 사람을 적는다. 그래서 어떤 버전을 누가 저장했는지는 그 앞 버전의 줄에서 읽는다.
     *
     * @throws ApiException 글이 없거나 머리를 읽지 못하면 {@code SHARED_INSTRUCTION_UNREADABLE}
     */
    @Transactional(readOnly = true)
    public List<InstructionVersion> versions(InstructionDeclaration declaration) {
        Memory row = instructions.document(declaration.id().documentKey()).orElseThrow(() -> unreadable(declaration.id()));
        List<InstructionVersion> versions = new ArrayList<>();
        MemoryRevision previous = null;
        for (MemoryRevision replaced : revisions.findByIdMemoryIdOrderByIdRevisionAsc(row.id())) {
            versions.addFirst(version(declaration.id(), replaced.id().revision(), replaced.content(), row, previous));
            previous = replaced;
        }
        versions.addFirst(version(declaration.id(), row.revision(), row.content(), row, previous));
        return List.copyOf(versions);
    }


    /**
     * 본문을 새 버전으로 저장한다. 지금 글과 같으면 쓰지 않는다.
     *
     * @param expectedRevision 화면이 읽은 버전
     * @throws ApiException 버전이 다르면 {@code SHARED_INSTRUCTION_CONFLICT}, 선언에 맞지 않는 글이면 {@code VALIDATION_FAILED}
     */
    @Transactional
    public void save(InstructionDeclaration declaration, String body, long expectedRevision, Long userId) {
        write(declaration, expectedRevision, userId, InstructionReason.EDIT, document -> body.equals(document.body()) ? document : document.withBody(body));
    }


    /**
     * 그 버전의 본문을 새 버전으로 저장한다. 지금 글과 같아도 새 버전을 남긴다. 저장할 때와 같은 확인을 거친다.
     *
     * @throws ApiException 이력에 없는 버전이면 {@code SHARED_INSTRUCTION_VERSION_NOT_FOUND}
     */
    @Transactional
    public void restore(InstructionDeclaration declaration, long toRevision, long expectedRevision, Long userId) {
        write(declaration, expectedRevision, userId, InstructionReason.restore(Math.toIntExact(toRevision)),
            document -> document.withBody(bodyAt(declaration, toRevision)));
    }


    private void write(
        InstructionDeclaration declaration, long expectedRevision, Long userId, String reason, UnaryOperator<InstructionDocument> change) {
        InstructionId id = declaration.id();
        Memory edition = store.lockEdition().orElseThrow(() -> unreadable(id));
        Memory row = instructions.lockDocument(id.documentKey()).orElseThrow(() -> unreadable(id));
        if (row.revision() != expectedRevision) {
            throw new ApiException(ErrorCode.SHARED_INSTRUCTION_CONFLICT, "instruction changed since it was read");
        }
        InstructionDocument current = parse(id, row.content());
        InstructionDocument next = change.apply(current);
        if (next == current) {
            return;
        }
        List<String> problems = declaration.problems(next.body());
        if (!problems.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "저장할 수 없는 지시문이다. " + String.join(", ", problems));
        }
        store.revise(row, next.render(), userId, reason);
        store.revise(edition, InstructionEdition.parse(edition.content()).with(id, row.revision()).render(), userId, reason);
        log.info("instruction written instruction={} revision={} edition={}", id, row.revision(), edition.revision());
    }


    private String bodyAt(InstructionDeclaration declaration, long revision) {
        Memory row = instructions.document(declaration.id().documentKey()).orElseThrow(() -> unreadable(declaration.id()));
        String content = row.revision() == revision
            ? row.content()
            : revisions.findById(new MemoryRevisionId(row.id(), Math.toIntExact(revision)))
                .map(MemoryRevision::content)
                .orElseThrow(() -> new ApiException(ErrorCode.SHARED_INSTRUCTION_VERSION_NOT_FOUND, "no such version"));
        return parse(declaration.id(), content).body();
    }


    private static InstructionVersion version(InstructionId id, int revision, String content, Memory row, MemoryRevision previous) {
        InstructionDocument document = parse(id, content);
        if (previous == null) {
            String reason = document.made() != null ? InstructionReason.CHANGE : InstructionReason.SEED;
            return new InstructionVersion(revision, document.body(), null, row.acceptedAt(), reason, null);
        }
        return new InstructionVersion(revision, document.body(), previous.changedByUserId(), previous.changedAt(), previous.reason(),
            InstructionReason.restoredFrom(previous.reason()));
    }


    private static InstructionDocument parse(InstructionId id, String content) {
        try {
            return InstructionDocument.parse(content);
        } catch (IllegalArgumentException ex) {
            throw unreadable(id);
        }
    }


    private static ApiException unreadable(InstructionId id) {
        log.warn("instruction unreadable instruction={}", id);
        return new ApiException(ErrorCode.SHARED_INSTRUCTION_UNREADABLE, "instruction row is unreadable");
    }
}
