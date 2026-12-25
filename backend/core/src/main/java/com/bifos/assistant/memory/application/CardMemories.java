package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.CardMemory;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryRememberOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자가 질문 카드에서 고른 저장을 카드에 보인 그대로 기억에 남긴다(docs/features/agent/delegated-ask/design.md 의 「카드에서 고른 저장」). 모델은 이 길을
 * 부르지 못한다. 새 기억만 만들고 있던 기억을 고치거나 대신하지 않는다.
 */
@Service
@RequiredArgsConstructor
public class CardMemories {

    private final MemoryService memories;
    private final MemoryCaptureService captures;
    private final MemoryCollectionService collections;
    private final AppUserRepository users;
    private final Clock clock;


    /**
     * 카드에 보일 영역 이름이다. 그 에이전트가 기억을 남길 수 없는 영역이면 비어 있다.
     *
     * @param collection 영역의 key. null 이면 기본 영역이다
     */
    @Transactional(readOnly = true)
    public Optional<String> areaOf(CurrentUser user, Long agentId, String collection) {
        String key = collection == null ? Memory.DEFAULT_COLLECTION : collection;
        // 개인 지식은 기억 항목을 두는 영역이 아니다
        if (MemoryCollection.KNOWLEDGE.key().equals(key) || !memories.accessOf(agentId).collections().contains(key)) {
            return Optional.empty();
        }
        return collections.collectionsOf(user.groupId()).stream().filter(each -> each.key().equals(key))
            .map(MemoryCollection::displayName).findFirst();
    }


    /** 답을 적는 트랜잭션에서 저장한다. 답이 적히지 않으면 저장도 함께 되돌아가 한 번만 남는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public MemoryRememberOutcome save(CardMemory card) {
        AppUser owner = users.findById(card.userId()).orElseThrow();
        CurrentUser user = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
        MemoryAccess access = memories.accessOf(card.agentId()).startedBy(true);
        return captures.remember(user, access, new MemoryRememberRequest(card.title(), card.content(), card.content(), card.collection(),
            null, card.executionId(), card.conversationId(), card.external(), List.of(), marks(card))).outcome();
    }


    /** 카드의 글은 맡은 에이전트가 썼으므로, 사용자가 골랐어도 출처 표시를 남긴다. */
    private List<Mark> marks(CardMemory card) {
        Instant now = clock.instant();
        List<Mark> marks = new ArrayList<>(List.of(new Mark(Kind.UNATTENDED, card.conversationId(), card.executionId(), now)));
        if (card.external()) {
            marks.add(new Mark(Kind.EXTERNAL, card.conversationId(), card.executionId(), now));
        }
        return marks;
    }
}
