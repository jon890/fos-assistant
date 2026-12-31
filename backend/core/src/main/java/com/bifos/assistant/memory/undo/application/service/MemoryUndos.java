package com.bifos.assistant.memory.undo.application.service;

import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.undo.application.dto.MemoryUndoResult;
import com.bifos.assistant.memory.undo.application.dto.MemoryUndoResult.Outcome;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 비서가 문서 번호로 합치기나 지우기를 되돌린다. 되돌리기 자체는 답 아래 단추와 같은 {@link MemoryCaptureService#undo} 가 하고, 여기서는 그 문서의 마지막 기록을 고르고
 * 되돌리지 못한 까닭을 나눈다(docs/features/memory/memory-capture-rules/design.md 의 「되돌리기 도구」).
 */
@Service
@RequiredArgsConstructor
public class MemoryUndos {
    private static final Set<MemoryCaptureKind> KINDS = Set.of(MemoryCaptureKind.CREATED, MemoryCaptureKind.FORGOTTEN, MemoryCaptureKind.FORGOTTEN_PART);

    private final MemoryCaptureService captureService;
    private final MemoryMerges merges;
    private final MemoryForgetting forgetting;
    private final MemoryCaptureRepository captures;
    private final MemoryRepository memories;
    private final Clock clock;


    /**
     * 그 문서를 만든 합치기나 그 문서의 지우기를 되돌린다. 트랜잭션은 {@link MemoryCaptureService#undo} 가 연다. 여기서 열면 거절된 되돌리기가 바깥 트랜잭션까지 취소로 표시한다.
     *
     * @param personStarted 사람이 시작한 실행인가. 지우기는 이때만 되돌린다. 합치기에는 보지 않는다
     * @param access 그 실행이 받는 collection. 합친 문서나 돌아올 옛 문서를 받지 않으면 찾지 못한 것으로 답한다
     */
    public MemoryUndoResult undo(CurrentUser user, MemoryAccess access, Long memoryId, boolean personStarted) {
        Optional<MemoryCapture> found = captures.findFirstByMemoryIdAndUserIdAndKindInOrderByIdDesc(memoryId, user.id(), KINDS)
            .filter(capture -> MemoryMerges.isMerge(capture) || MemoryCaptureKind.forgetting(capture.kind()));
        Optional<Memory> row = memories.findById(memoryId);
        if (found.isEmpty() || row.filter(memory -> !writable(access, memory)).isPresent()) {
            return MemoryUndoResult.of(Outcome.NOT_FOUND);
        }
        MemoryCapture capture = found.get();
        boolean merge = MemoryMerges.isMerge(capture);
        if (!merge && !personStarted) {
            return MemoryUndoResult.of(Outcome.PERSON_ONLY);
        }
        if (capture.undone()) {
            return MemoryUndoResult.of(Outcome.ALREADY_UNDONE);
        }
        MemoryUndoResult result = undo(user, access, capture, row);
        // 살핀 뒤 다른 호출이 먼저 되돌렸으면 바뀌었거나 지워진 문서로 보인다. 기록을 다시 읽어 가린다
        boolean overtaken = (result.outcome() == Outcome.CHANGED || result.outcome() == Outcome.ERASED)
            && captures.findById(capture.id()).filter(MemoryCapture::undone).isPresent();
        return overtaken ? MemoryUndoResult.of(Outcome.ALREADY_UNDONE) : result;
    }


    private MemoryUndoResult undo(CurrentUser user, MemoryAccess access, MemoryCapture capture, Optional<Memory> row) {
        boolean merge = MemoryMerges.isMerge(capture);
        if (merge && !merges.undoable(capture, clock.instant())) {
            return MemoryUndoResult.of(Outcome.EXPIRED);
        }
        if (row.isEmpty()) {
            return MemoryUndoResult.of(Outcome.ERASED);
        }
        if (!merge && forgetting.expired(capture, clock.instant())) {
            return MemoryUndoResult.of(Outcome.FORGET_EXPIRED);
        }
        if (!merge && !forgetting.undoable(capture, clock.instant())) {
            return MemoryUndoResult.of(Outcome.ERASED);
        }
        List<Memory> olds = merge ? merges.pendingOf(capture) : List.of();
        if (olds.stream().anyMatch(old -> !writable(access, old))) {
            return MemoryUndoResult.of(Outcome.NOT_FOUND);
        }
        try {
            if (!captureService.undo(user, capture.id())) {
                return MemoryUndoResult.of(Outcome.ALREADY_UNDONE);
            }
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.MEMORY_REVISION_CONFLICT) {
                throw ex;
            }
            if (!merge && forgetting.expired(capture, clock.instant())) {
                return MemoryUndoResult.of(Outcome.FORGET_EXPIRED);
            }
            return new MemoryUndoResult(Outcome.CHANGED, List.of(), currentIdOf(access, row.get()), merge && merges.undoableAfterLater(capture, row.get()));
        }
        return merge ? new MemoryUndoResult(Outcome.MERGE_UNDONE, olds.stream().map(Memory::id).sorted().toList(), null, false)
            : new MemoryUndoResult(Outcome.FORGET_UNDONE, List.of(capture.memoryId()), null, false);
    }


    /** 그 실행이 고칠 수 있는 문서인가. 하루 정리는 예매와 딸린 기록의 묶음을 읽고 보관만 한다. */
    private static boolean writable(MemoryAccess access, Memory memory) {
        return access.allows(memory) && !(access.organizing() && MemoryTopics.linkedRecord(memory.documentKey()));
    }


    /** 그 내용이 지금 든 문서의 번호다. 합친 문서를 또 합쳤으면 마지막 문서다. */
    private Long currentIdOf(MemoryAccess access, Memory memory) {
        return Optional.of(memory).filter(MemoryTopics::personal).or(() -> merges.liveTargetOf(memory))
            .filter(access::allows)
            .map(Memory::id)
            .orElse(null);
    }
}
