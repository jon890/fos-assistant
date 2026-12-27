package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.OrganizeScope;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 하루 정리의 쓰기가 출처로 삼는 줄을 판정하고, 옮기거나 버린 제안을 지운다. 규칙은 {@code docs/features/memory/memory-capture-rules/design.md} 의
 * 「하루 정리(PR2)」 가 갖는다. 옛 문서를 새 문서로 바꾸고 되돌리는 일은 {@link MemoryMerges} 가 한다.
 */
@Service
@RequiredArgsConstructor
public class MemoryOrganizeProposals {

    private final MemoryRepository memories;
    private final MemoryRevisionWriter revisionWriter;
    private final MemoryMerges merges;
    private final Clock clock;


    /**
     * 하루 정리 쓰기의 출처 판정이다. {@code replaces} 의 줄을 처음 읽을 때 번호 순으로 잠가, 뒤의 합치기와 제안 지우기가 화면 고치기나 출처별 지우기가 커밋한 지금
     * 상태를 보게 한다(rule-68). 부르는 쪽의 트랜잭션 안에서 주인을 잠근 뒤 부른다. 하루 정리는 묶음을 합치지 못하므로 새 문서의 key 없이 물어 묶음을 출처에서 뺀다.
     *
     * @return 남은 제안 번호와 지금 합칠 수 있는 옛 문서 번호. 각각 번호 순이다
     */
    public OrganizeScope.Sources lockedSourcesAmong(CurrentUser user, Set<String> collections, Collection<Long> ids) {
        MemoryAccess access = MemoryAccess.organize(collections);
        List<Long> proposals = new ArrayList<>();
        List<Long> olds = new ArrayList<>();
        for (Long id : ids.stream().distinct().sorted().toList()) {
            memories.findByIdForUpdate(id).ifPresent(memory -> {
                if (MemoryTopics.proposal(memory, user.id(), collections)) {
                    proposals.add(id);
                } else if (merges.replaceable(user, access, memory, null, null)) {
                    olds.add(id);
                }
            });
        }
        return new OrganizeScope.Sources(proposals, olds);
    }


    /** 번호들 가운데 요청자의 그 collection 들에 있는 예매와 딸린 기록의 묶음이 있는가. 하루 정리의 거절 까닭을 고를 때 쓴다. */
    boolean linkedRecordAmong(CurrentUser user, Set<String> collections, Collection<Long> ids) {
        return memories.findAllById(ids).stream()
            .anyMatch(memory -> memory.scope() == MemoryScope.USER && Objects.equals(memory.ownerUserId(), user.id())
                && collections.contains(memory.collection()) && MemoryTopics.linkedRecord(memory.documentKey()));
    }


    /**
     * 하루 정리가 옮기거나 버린 제안 줄을 바로 지운다. 지우기 대기를 거치지 않고 값 없는 버전만 남긴다. 아직 제안인 줄만 지운다. 부르는 쪽의 트랜잭션 안에서
     * 돈다(설계 「하루 정리(PR2)」 의 쓰기). 지운 수를 낸다. 번호는 엔티티를 읽지 않고 받아 여기서 처음 잠가 읽는다(rule-68).
     */
    int eraseProposals(Collection<Long> proposalIds, String reason) {
        Instant at = now();
        int erased = 0;
        for (Long id : proposalIds) {
            // 풀지 못한 제안은 모델이 보지 못했으므로 지우지 않고 다음 정리에 남긴다
            Optional<Memory> row = memories.findByIdForUpdate(id).filter(found -> found.status() == MemoryStatus.PROPOSED && found.readable());
            if (row.isPresent()) {
                revisionWriter.erase(row.get(), at, reason);
                erased++;
            }
        }
        return erased;
    }


    /** 버전 기록의 시각 칸(DATETIME(6))과 같은 정밀도다. 지운 때 표시를 시각으로 다시 찾으므로 저장 전후 값이 같아야 한다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
