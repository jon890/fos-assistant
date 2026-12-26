package com.bifos.assistant.memory.evaluation.application;

import com.bifos.assistant.memory.application.MemoryCaptureLimit;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemoryTexts;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.evaluation.application.dto.EvaluationMemory;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 평가 문항의 준비({@code setup.memories})로 평가 사용자의 기억을 만들고, 문항이 끝나면 지운다. 평가 실행기만 부른다
 * (docs/features/memory/career-doc-types/design.md 의 「평가 준비」).
 *
 * <p>만들기와 지우기는 되돌리기 기록({@code memory_capture})을 남기지 않는다. 그래서 두 길 모두 평가 사용자가 아니면 {@code FORBIDDEN} 으로 거절한다.
 */
@Service
@RequiredArgsConstructor
public class EvaluationMemories {

    private final AppUserRepository users;
    private final MemoryRepository memories;
    private final MemoryService memoryService;
    private final MemoryForgetting forgetting;
    private final MemoryTexts texts;
    private final MemoryCaptureLimit limit;
    private final Clock clock;


    /**
     * 기억 하나를 만든다. 요약은 비워 둔다. 요약에 본문을 넣으면 모든 실행의 지시문에 들어, 비서가 종류로 찾아 읽었는지 볼 수 없다.
     *
     * <p>같은 제목의 기억이 이미 있으면 만들지 않는다. 앞 평가가 지우지 못한 기억이 섞이면 문항이 다른 조건으로 돈다.
     *
     * @return 만든 기억의 번호
     * @throws ApiException 평가 사용자가 아니면 FORBIDDEN. 비밀값이 있거나 그룹에 없는 영역이거나 개인 지식 영역이면 VALIDATION_FAILED. 같은 제목이 있으면
     * MEMORY_DOCUMENT_EXISTS
     */
    @Transactional
    public Long prepare(CurrentUser user, EvaluationMemory memory) {
        requireEvaluation(user);
        if (MemorySecrets.present(memory.title(), memory.content())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "an evaluation memory has a secret");
        }
        limit.lockWrites(user);
        boolean available = memoryService.collectionsFor(user).stream().map(MemoryCollection::key).anyMatch(memory.collection()::equals);
        if (!available || MemoryCollection.KNOWLEDGE.key().equals(memory.collection())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "a collection is not available");
        }
        if (exists(user, memory.title())) {
            throw new ApiException(ErrorCode.MEMORY_DOCUMENT_EXISTS, "a memory with that title already exists");
        }
        MemoryPlacement placement = new MemoryPlacement(memory.collection(), memory.archived() ? MemoryRetrieval.ARCHIVE : MemoryRetrieval.SEARCH);
        return texts.insert(Memory.remembered(user.id(), memory.title(), memory.content(), placement, null, clock.instant()).kinds(memory.kinds())).id();
    }


    /** 같은 제목의 살아 있는 기억이 있는지다. 있으면 {@link #prepare} 가 만들지 않는다. */
    @Transactional(readOnly = true)
    public boolean exists(CurrentUser user, String title) {
        return !titled(user, title).isEmpty();
    }


    /**
     * 준비하다 번호를 적기 전에 멈춰 남은 기억을 제목으로 지운다. 부르는 쪽은 만들기 전에 {@link #exists} 로 원래 있던 기억이 없는 것을 본 제목만 준다.
     */
    @Transactional
    public void eraseTitled(CurrentUser user, String title) {
        requireEvaluation(user);
        titled(user, title).forEach(memory -> erase(user, memory.id()));
    }


    /**
     * 준비한 기억을 지운다. 문항의 대화가 지웠거나 다른 기억에 합쳐 지우기 대기로 남은 줄은 지우기를 확정한다. 이미 없거나 이 사용자의 것이 아니면 아무것도 하지 않아
     * 다시 불러도 결과가 같다.
     */
    @Transactional
    public void erase(CurrentUser user, Long id) {
        requireEvaluation(user);
        Optional<Memory> found = memories.findByIdForUpdate(id).filter(memory -> own(user, memory));
        if (found.isEmpty()) {
            return;
        }
        if (found.get().status() == MemoryStatus.FORGOTTEN) {
            forgetting.settle(id);
        } else {
            memoryService.delete(user, id);
        }
    }


    /** 준비한 기억의 지금 종류다. 지워졌거나 다른 기억에 합쳐졌으면 비어 있다. */
    @Transactional(readOnly = true)
    public MemoryKinds kindsOf(CurrentUser user, Long id) {
        return memories.findById(id).filter(memory -> own(user, memory) && MemoryTopics.personal(memory)).map(Memory::kinds).orElse(MemoryKinds.NONE);
    }


    private List<Memory> titled(CurrentUser user, String title) {
        return memories.findByScopeAndOwnerUserIdAndStatusOrderByIdAsc(MemoryScope.USER, user.id(), MemoryStatus.ACCEPTED).stream()
            .filter(found -> MemoryTopics.personal(found) && found.readable() && found.title().equals(title))
            .toList();
    }


    private void requireEvaluation(CurrentUser user) {
        if (users.findById(user.id()).filter(AppUser::evaluation).isEmpty()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "only evaluation users prepare memories");
        }
    }


    private static boolean own(CurrentUser user, Memory memory) {
        return memory.scope() == MemoryScope.USER && Objects.equals(memory.ownerUserId(), user.id());
    }
}
