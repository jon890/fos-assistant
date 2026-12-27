package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.OrganizeScope;
import com.bifos.assistant.memory.application.dto.OrganizeScope.Gate;
import com.bifos.assistant.memory.application.dto.OrganizeScope.Refusal;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 같은 사용자의 대화 중 기억 쓰기를 직렬화하고 하루 정리의 합치기와 보관 수를 제한한다. */
@Component
@RequiredArgsConstructor
public class MemoryCaptureLimit {
    /** 하루 정리가 그날 한 사용자에게 하는 합치기와 보관의 상한이다(스펙 DECISION31). 제안만 옮긴 쓰기와 코드 단계는 세지 않는다. */
    public static final int ORGANIZE_DAILY_MAX = 10;

    private final MemoryCaptureRepository captures;
    private final AppUserRepository users;
    private final MemoryOrganizeProposals organizeProposals;
    private final MemoryLinks links;


    /** 같은 기억이나 문서 key 가 동시에 생기지 않게 저장이 끝날 때까지 주인을 잠근다. */
    public void lockWrites(CurrentUser user) {
        users.findByIdForUpdate(user.id());
    }


    /**
     * 하루 정리 쓰기 하나를 받을지 정한다. 주인을 잠근 뒤 본다. 새로 만드는 쓰기는 {@code replaces} 안에 지금 합칠 수 있는 옛 문서나 남은 제안이, 고치는 쓰기는 남은 제안이
     * 하나 이상 있어야 한다. 이미 지운 제안이나 합칠 수 없는 번호만 주면 출처 없는 쓰기로 거절한다. 예외로 깨진 연결이 있는 문서의 고치기는 제안 없이 받는다(설계
     * 「깨진 연결 고치기」). 옛 주제 문서를 합치는 쓰기, 연결 고치기, 보관만 하루 상한에 센다.
     *
     * @param memoryId 고칠 문서 번호. 새로 만들면 null 이다
     * @param archive 보관이면 참이다
     */
    public Gate organizeGate(CurrentUser user, OrganizeScope organize, Long memoryId, Collection<Long> replaces, boolean archive) {
        lockWrites(user);
        // 범위를 모르는 정리 실행은 넓게 열지 않는다. 읽고 쓰는 영역이 없으므로 모든 쓰기를 거절한다
        if (organize.collections().isEmpty()) {
            return new Gate(Refusal.NO_SOURCE, List.of());
        }
        OrganizeScope.Sources sources = organizeProposals.lockedSourcesAmong(user, organize.collections(), replaces);
        List<Long> proposals = sources.proposals();
        List<Long> olds = memoryId == null ? sources.olds() : List.of();
        boolean linkFix = !archive && memoryId != null && proposals.isEmpty() && links.fixable(user.id(), organize.collections(), memoryId);
        if (!archive && proposals.isEmpty() && olds.isEmpty() && !linkFix) {
            // 묶음을 가리켜 거절했으면 까닭을 따로 알린다. 출처를 바꿔 같은 문서를 다시 부르지 않게 한다
            boolean linkedRecord = organizeProposals.linkedRecordAmong(user, organize.collections(), replaces)
                || memoryId != null && organizeProposals.linkedRecordAmong(user, organize.collections(), List.of(memoryId));
            return new Gate(linkedRecord ? Refusal.LINKED_RECORD : Refusal.NO_SOURCE, List.of());
        }
        boolean counts = archive || !olds.isEmpty() || linkFix;
        if (counts && organizeCount(organize) >= ORGANIZE_DAILY_MAX) {
            return new Gate(Refusal.DAILY_LIMIT, List.of());
        }
        return new Gate(null, proposals);
    }


    /**
     * 그날(자정 뒤) 하루 정리 실행들이 남긴 합치기, 연결 고치기, 보관 기록 수다. 자정을 넘긴 실행의 자정 뒤 기록도 센다. 제안만 옮긴 기록({@code previous_status = PROPOSED})은
     * 세지 않는다. 하루 정리의 고치기는 제안을 옮기거나 깨진 연결을 고칠 때만 받으므로, 옮긴 제안이 없는 고치기 기록이 연결 고치기다.
     */
    public long organizeCount(OrganizeScope organize) {
        if (organize.executionIds().isEmpty()) {
            return 0;
        }
        return captures.findByExecutionIdIn(organize.executionIds()).stream()
            .filter(capture -> !capture.undone() && !capture.createdAt().isBefore(organize.since()))
            .filter(MemoryCaptureLimit::counted)
            .count();
    }


    private static boolean counted(MemoryCapture capture) {
        return capture.kind() == MemoryCaptureKind.ARCHIVED
            || capture.kind() == MemoryCaptureKind.CREATED && !capture.replacedMemoryIds().isEmpty()
                && capture.previousStatus() != MemoryStatus.PROPOSED
            || capture.kind() == MemoryCaptureKind.UPDATED && capture.replacedMemoryIds().isEmpty()
                && capture.previousStatus() != MemoryStatus.PROPOSED;
    }
}
