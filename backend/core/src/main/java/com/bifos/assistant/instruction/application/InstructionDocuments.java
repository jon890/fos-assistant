package com.bifos.assistant.instruction.application;

import com.bifos.assistant.instruction.application.dto.InstructionConfirmation;
import com.bifos.assistant.instruction.application.dto.InstructionHistory;
import com.bifos.assistant.instruction.application.dto.InstructionShelf;
import com.bifos.assistant.instruction.application.dto.InstructionVersion;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionConfirmRequired;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionDocument;
import com.bifos.assistant.instruction.domain.InstructionEdition;
import com.bifos.assistant.instruction.domain.InstructionGuard;
import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.domain.InstructionReason;
import com.bifos.assistant.instruction.infra.projection.InstructionLine;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.entity.MemoryRevisionId;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관리자가 지시문을 읽고 저장하고 되돌린다. 권한은 부르는 쪽이 확인한다. 저장 로그에는 본문을 남기지 않는다.
 *
 * <p>글과 이력, 판 목록을 한 트랜잭션에서 쓴다. 저장한 글은 다음에 시작하는 실행부터 쓰인다. 저장하기 전의 확인은
 * {@code docs/features/admin/shared-instructions/design.md} 의 「저장할 때 확인하는 것」 이 갖는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InstructionDocuments {

    private final InstructionCatalog catalog;
    private final InstructionRepository instructions;
    private final MemoryRevisionRepository revisions;
    private final InstructionStore store;


    /**
     * 선언에 있는 모든 지시문의 지금 글이다. 이력은 지금 버전 하나만 든다.
     *
     * @throws ApiException 글이 없거나 머리를 읽지 못한 지시문이 하나라도 있으면 {@code SHARED_INSTRUCTION_UNREADABLE}
     */
    @Transactional(readOnly = true)
    public InstructionShelf all() {
        List<String> keys = Stream.concat(Stream.of(InstructionId.EDITION_DOCUMENT), catalog.declarations().stream().map(each -> each.id().documentKey())).toList();
        Map<String, InstructionLine> lines = instructions.linesWithKeys(keys).stream().collect(Collectors.toMap(InstructionLine::documentKey, Function.identity()));
        List<InstructionHistory> found = new ArrayList<>();
        for (InstructionDeclaration declaration : catalog.declarations()) {
            InstructionLine line = lines.get(declaration.id().documentKey());
            if (line == null || !lines.containsKey(InstructionId.EDITION_DOCUMENT)) {
                throw unreadable(declaration.id());
            }
            InstructionDocument document = parse(declaration.id(), line.content());
            found.add(new InstructionHistory(declaration, document,
                List.of(version(document, line.revision(), line.acceptedAt(), line.savedBy(), line.savedAt(), line.reason()))));
        }
        return new InstructionShelf(lines.get(InstructionId.EDITION_DOCUMENT).revision(), List.copyOf(found));
    }


    /** @throws ApiException 선언에 없는 열쇠면 {@code SHARED_INSTRUCTION_UNKNOWN} */
    public InstructionDeclaration declaration(String key) {
        return catalog.declarations().stream().filter(each -> each.id().key().equals(key)).findFirst()
            .orElseThrow(() -> new ApiException(ErrorCode.SHARED_INSTRUCTION_UNKNOWN, "unknown instruction"));
    }


    /**
     * 지금 글과 모든 버전을 읽는다. 버전은 새것부터이고 첫 항목이 지금 글이다.
     *
     * <p>이력 표는 바뀌기 직전의 글과 그것을 바꾼 사람을 적는다. 그래서 어떤 버전을 누가 저장했는지는 그 앞 버전의 줄에서 읽는다.
     *
     * @throws ApiException 글이 없거나 머리를 읽지 못하면 {@code SHARED_INSTRUCTION_UNREADABLE}
     */
    @Transactional(readOnly = true)
    public InstructionHistory history(InstructionDeclaration declaration) {
        Memory row = instructions.document(declaration.id().documentKey()).orElseThrow(() -> unreadable(declaration.id()));
        List<InstructionVersion> versions = new ArrayList<>();
        MemoryRevision previous = null;
        for (MemoryRevision replaced : revisions.findByIdMemoryIdOrderByIdRevisionAsc(row.id())) {
            versions.addFirst(version(parse(declaration.id(), replaced.content()), replaced.id().revision(), row, previous));
            previous = replaced;
        }
        InstructionDocument document = parse(declaration.id(), row.content());
        versions.addFirst(version(document, row.revision(), row, previous));
        return new InstructionHistory(declaration, document, List.copyOf(versions));
    }


    /**
     * 본문을 새 버전으로 저장한다. 줄바꿈을 {@code \n} 으로 맞추고 끝의 공백을 지운다. 지금 글과 같으면 쓰지 않는다.
     *
     * @param expectedRevision 화면이 읽은 버전
     * @throws ApiException 빈 글이면 {@code SHARED_INSTRUCTION_BLANK}, 버전이 다르면 {@code SHARED_INSTRUCTION_CONFLICT}, 선언에 맞지 않는 글이면
     * {@code VALIDATION_FAILED}, 확인하지 않은 보호 문장이 있으면 {@code INSTRUCTION_CONFIRM_REQUIRED}
     */
    @Transactional
    public void save(InstructionDeclaration declaration, String body, long expectedRevision, Long userId, InstructionConfirmation confirmation) {
        String next = body == null ? "" : body.replace("\r\n", "\n").replace('\r', '\n').stripTrailing();
        if (next.isBlank()) {
            throw new ApiException(ErrorCode.SHARED_INSTRUCTION_BLANK, "instruction body is blank");
        }
        write(declaration, expectedRevision, userId, InstructionReason.EDIT, confirmation, document -> next.equals(document.body()) ? document : document.withBody(next));
    }


    /**
     * 그 버전의 본문을 새 버전으로 저장한다. 지금 글과 같아도 새 버전을 남긴다. 저장할 때와 같은 확인을 거친다.
     *
     * @throws ApiException 이력에 없는 버전이면 {@code SHARED_INSTRUCTION_VERSION_NOT_FOUND}
     */
    @Transactional
    public void restore(InstructionDeclaration declaration, long toRevision, long expectedRevision, Long userId, InstructionConfirmation confirmation) {
        write(declaration, expectedRevision, userId, InstructionReason.restore(Math.toIntExact(toRevision)), confirmation,
            document -> document.restoredTo(documentAt(declaration, toRevision)));
    }


    private void write(
        InstructionDeclaration declaration, long expectedRevision, Long userId, String reason, InstructionConfirmation confirmation,
        UnaryOperator<InstructionDocument> change) {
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
            throw invalid(String.join(", ", problems));
        }
        store.revise(row, confirmed(next, confirmation).render(), userId, reason);
        store.revise(edition, InstructionEdition.parse(edition.content()).with(id, row.revision()).render(), userId, reason);
        log.info("instruction written instruction={} revision={} edition={}", id, row.revision(), edition.revision());
    }


    /**
     * 관리자가 확인한 것을 머리에 적은 글이다. 앞서 확인하고 뺀 보호 문장은 다시 묻지 않는다.
     *
     * @throws InstructionConfirmRequired 확인하지 않은 보호 문장이 하나라도 있을 때. 확인하지 않은 것을 모두 담는다
     */
    private static InstructionDocument confirmed(InstructionDocument next, InstructionConfirmation confirmation) {
        List<InstructionGuard> changed = next.changedGuards().stream().filter(guard -> !next.acceptedGuards().contains(guard.text())).toList();
        List<InstructionGuard> unread = changed.stream().filter(guard -> confirmation.of(guard.text()).isEmpty()).toList();
        if (!unread.isEmpty()) {
            throw new InstructionConfirmRequired(unread);
        }
        InstructionDocument confirmed = next;
        try {
            for (InstructionGuard guard : changed) {
                confirmed = confirmed.confirmed(guard, confirmation.of(guard.text()).map(InstructionConfirmation.Guard::newText).orElse(null));
            }
        } catch (IllegalArgumentException ex) {
            throw invalid(ex.getMessage());
        }
        return confirmed;
    }


    private InstructionDocument documentAt(InstructionDeclaration declaration, long revision) {
        Memory row = instructions.document(declaration.id().documentKey()).orElseThrow(() -> unreadable(declaration.id()));
        String content = row.revision() == revision
            ? row.content()
            : revisions.findById(new MemoryRevisionId(row.id(), Math.toIntExact(revision)))
                .map(MemoryRevision::content)
                .orElseThrow(() -> new ApiException(ErrorCode.SHARED_INSTRUCTION_VERSION_NOT_FOUND, "no such version"));
        return parse(declaration.id(), content);
    }


    private static InstructionVersion version(InstructionDocument document, int revision, Memory row, MemoryRevision previous) {
        return previous == null
            ? version(document, revision, row.acceptedAt(), null, null, null)
            : version(document, revision, row.acceptedAt(), previous.changedByUserId(), previous.changedAt(), previous.reason());
    }


    /** @param reason 앞 버전의 이력 줄에 적힌 까닭. 첫 버전이면 null 이다 */
    private static InstructionVersion version(InstructionDocument document, int revision, Instant createdAt, Long savedBy, Instant savedAt, String reason) {
        if (reason == null) {
            String made = document.made() != null ? InstructionReason.CHANGE : InstructionReason.SEED;
            return new InstructionVersion(revision, document.body(), null, createdAt, made, null);
        }
        return new InstructionVersion(revision, document.body(), savedBy, savedAt, reason, InstructionReason.restoredFrom(reason));
    }


    private static InstructionDocument parse(InstructionId id, String content) {
        try {
            return InstructionDocument.parse(content);
        } catch (IllegalArgumentException ex) {
            throw unreadable(id);
        }
    }


    private static ApiException invalid(String why) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "저장할 수 없는 지시문이다. " + why);
    }


    private static ApiException unreadable(InstructionId id) {
        log.warn("instruction unreadable instruction={}", id);
        return new ApiException(ErrorCode.SHARED_INSTRUCTION_UNREADABLE, "instruction row is unreadable");
    }
}
