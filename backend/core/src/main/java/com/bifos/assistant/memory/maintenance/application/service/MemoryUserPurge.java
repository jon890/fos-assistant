package com.bifos.assistant.memory.maintenance.application.service;

import com.bifos.assistant.memory.application.MemoryVectorCache;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.user.application.port.UserPurgeParticipant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 정리 때 그 사용자의 개인 기억을 지운다(ADR-20261101 / user-purge).
 *
 * <p>개인 기억({@code scope = 'USER'})과 그 벡터, 그 사용자가 주인이던 변경 이력을 지운다. 주인이 없는 공용 작업 지식은
 * 건드리지 않는다. 벡터는 항목 줄의 칸이라 줄과 함께 지워진다. 기억한 기록({@code memory_capture})은 바뀐 점 한 줄을 비우고 본문 없이 남긴다. 부르는 쪽의 정리 트랜잭션 안에서만 돈다.
 */
@Component
@Order(10)
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MemoryUserPurge implements UserPurgeParticipant {

    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final MemoryCaptureRepository captures;
    private final MemoryVectorCache vectorCache;


    /** 그 사용자의 개인 기억을 지운다. 지울 것이 없으면 아무것도 하지 않으므로 다시 불러도 같다. */
    @Override
    public void purgeUser(Long userId) {
        List<Long> ids = memories.findIdsByOwnerAndScope(userId, MemoryScope.USER);
        revisions.deleteAllOfOwner(userId);
        captures.clearChangeNotesOfUser(userId);
        if (ids.isEmpty()) {
            return;
        }
        memories.deleteAllByIds(ids);
        ids.forEach(vectorCache::evict);
    }
}
