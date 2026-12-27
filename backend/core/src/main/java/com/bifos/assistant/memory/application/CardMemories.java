package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.CardMemory;
import com.bifos.assistant.memory.application.dto.CardMemoryPlace;
import com.bifos.assistant.memory.application.dto.CardMemoryPlace.Refusal;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryRememberOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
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
 * 부르지 못한다. 제목이 같은 기억이 있으면 새로 만들지 않고 그 기억을 고친다. 카드를 올린 뒤 그 기억이 바뀌었으면 손대지 않는다.
 */
@Service
@RequiredArgsConstructor
public class CardMemories {

    /** 긴 내용을 줄인 요약의 글자 수다. 글자 하나가 두 자리를 차지해도 요약 상한 안이다. */
    private static final int SUMMARY_CODE_POINTS = Memory.SUMMARY_MAX / 2 - 1;

    private final MemoryService memories;
    private final MemoryCaptureService captures;
    private final MemoryCollectionService collections;
    private final MemoryRepository rows;
    private final MemoryProfileHolds holds;
    private final AppUserRepository users;
    private final Clock clock;


    /**
     * 카드의 저장 선택지가 남길 자리다. 그 에이전트가 고칠 수 있는 기억 가운데 제목이 같은 것이 있으면 그 기억의 자리이고, 준 영역은 쓰지 않는다.
     *
     * @param collection 새로 남길 영역의 key. null 이면 기본 영역이다
     */
    @Transactional(readOnly = true)
    public CardMemoryPlace placeOf(CurrentUser user, Long agentId, String title, String collection) {
        MemoryAccess access = accessOf(user, agentId);
        List<Memory> same = captures.updatableTitled(user, access, title);
        if (same.size() > 1) {
            return CardMemoryPlace.refused(Refusal.SAME_TITLES);
        }
        Memory old = same.isEmpty() ? null : same.getFirst();
        if (old != null && holds.holdOf(old).isPresent()) {
            return CardMemoryPlace.refused(Refusal.HELD);
        }
        String key = old != null ? old.collection() : collection == null ? Memory.DEFAULT_COLLECTION : collection;
        // 개인 지식은 기억 항목을 두는 영역이 아니다
        if (MemoryCollection.KNOWLEDGE.key().equals(key) || !access.collections().contains(key)) {
            return CardMemoryPlace.refused(Refusal.COLLECTION_NOT_ALLOWED);
        }
        return collections.collectionsOf(user.groupId()).stream().filter(each -> each.key().equals(key)).findFirst()
            .map(area -> new CardMemoryPlace(null, area.displayName(), old == null ? null : old.id(), old == null ? null : old.revision()))
            .orElseGet(() -> CardMemoryPlace.refused(Refusal.COLLECTION_NOT_ALLOWED));
    }


    /**
     * 답을 적는 트랜잭션의 첫 조회로 부른다. MySQL 의 REPEATABLE READ 는 첫 일반 조회에서 스냅샷을 정하므로, 잠그기 전에 읽으면 기다리는 사이 다른 대화가 저장한 같은
     * 제목의 기억을 {@link #save} 가 보지 못한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockWrites(Long userId) {
        users.findByIdForUpdate(userId);
    }


    /**
     * 답을 적는 트랜잭션에서 저장한다. 부르는 쪽이 {@link #lockWrites} 로 트랜잭션을 시작했다. 답이 적히지 않으면 저장도 함께 되돌아가 한 번만 남는다.
     *
     * @return 저장 결과. 카드를 올린 뒤 제목이 같은 기억이 바뀌거나 없어지거나 새로 생겨 저장하지 않았으면 비어 있다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<MemoryRememberOutcome> save(CardMemory card) {
        AppUser owner = users.findByIdForUpdate(card.userId()).orElseThrow();
        CurrentUser user = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
        MemoryAccess access = accessOf(user, card.agentId());
        if (!asShown(user, access, card)) {
            return Optional.empty();
        }
        return Optional.of(captures.remember(user, access, new MemoryRememberRequest(card.title(), card.content(), summaryOf(card.content()),
            card.collection(), card.replacesId(), card.executionId(), card.conversationId(), card.external(), List.of(), marks(card))).outcome());
    }


    /** 카드를 올릴 때 본 기억이 그대로인가. 이미 같은 내용이면 저장이 새로 남기지 않으므로 참이다. */
    private boolean asShown(CurrentUser user, MemoryAccess access, CardMemory card) {
        if (card.replacesId() == null) {
            return captures.updatableTitled(user, access, card.title()).stream().allMatch(memory -> card.content().equals(memory.content()));
        }
        // 먼저 읽으면 뒤에 잠가도 옛 값이 남으므로 처음 읽을 때 잠근다
        return rows.findByIdForUpdate(card.replacesId())
            .filter(memory -> memory.revision() == card.replacesRevision() || card.content().equals(memory.content()))
            .filter(memory -> memory.status() == MemoryStatus.ACCEPTED && holds.holdOf(memory).isEmpty())
            .isPresent();
    }


    /** 요약은 카드에 보인 내용의 앞부분이다. 보이지 않은 말을 더하지 않는다. */
    private static String summaryOf(String content) {
        String line = content.replaceAll("\\s+", " ");
        return line.length() <= Memory.SUMMARY_MAX ? line : line.substring(0, line.offsetByCodePoints(0, SUMMARY_CODE_POINTS)) + "…";
    }


    private MemoryAccess accessOf(CurrentUser user, Long agentId) {
        return memories.accessOf(user, agentId).startedBy(true);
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
