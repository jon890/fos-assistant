package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.OrganizeScope;
import com.bifos.assistant.memory.application.dto.OrganizeScope.Gate;
import com.bifos.assistant.memory.application.dto.OrganizeScope.Refusal;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 같은 실행에서 동시에 남기더라도 기억, 지식 문서, 작업 지식의 합계로 상한을 지킨다. */
@Component
@RequiredArgsConstructor
public class MemoryCaptureLimit {
    /** 하루 정리가 그날 한 사용자에게 하는 합치기와 보관의 상한이다(스펙 DECISION31). 제안만 옮긴 쓰기와 코드 단계는 세지 않는다. */
    public static final int ORGANIZE_DAILY_MAX = 10;

    private final MemoryCaptureRepository captures;
    private final AppUserRepository users;
    private final MemoryMerges merges;


    /** 저장이 끝날 때까지 주인을 잠근다. 새 개인 문서의 같은 key 도 이 잠금 아래 확인한다. */
    public boolean reached(CurrentUser user, Long executionId) {
        users.findByIdForUpdate(user.id());
        return captures.countByExecutionIdAndKindNotIn(executionId, MemoryForgetting.KINDS) >= MemoryCaptureService.PER_EXECUTION_MAX;
    }


    /**
     * 하루 정리 쓰기 하나를 받을지 정한다. 주인을 잠근 뒤 본다. 새로 만드는 쓰기는 {@code replaces} 안에 지금 합칠 수 있는 옛 문서나 남은 제안이, 고치는 쓰기는 남은 제안이
     * 하나 이상 있어야 한다. 이미 지운 제안이나 합칠 수 없는 번호만 주면 출처 없는 쓰기로 거절한다. 옛 주제 문서를 합치는
     * 쓰기와 보관만 하루 상한에 센다.
     *
     * @param memoryId 고칠 문서 번호. 새로 만들면 null 이다
     * @param archive 보관이면 참이다
     */
    public Gate organizeGate(CurrentUser user, OrganizeScope organize, Long memoryId, Collection<Long> replaces, boolean archive) {
        users.findByIdForUpdate(user.id());
        OrganizeScope.Sources sources = merges.lockedSourcesAmong(user, organize.collection(), replaces);
        List<Long> proposals = sources.proposals();
        List<Long> olds = memoryId == null ? sources.olds() : List.of();
        if (!archive && proposals.isEmpty() && olds.isEmpty()) {
            return new Gate(Refusal.NO_SOURCE, List.of());
        }
        boolean counts = archive || !olds.isEmpty();
        if (counts && organizeCount(organize) >= ORGANIZE_DAILY_MAX) {
            return new Gate(Refusal.DAILY_LIMIT, List.of());
        }
        return new Gate(null, proposals);
    }


    /** 그날(자정 뒤) 하루 정리 실행들이 남긴 합치기와 보관 기록 수다. 자정을 넘긴 실행의 자정 뒤 기록도 센다. 제안만 옮긴 기록({@code previous_status = PROPOSED})은 세지 않는다. */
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
                && capture.previousStatus() != MemoryStatus.PROPOSED;
    }
}
