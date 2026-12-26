package com.bifos.assistant.memory.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryKindsCursor;
import com.bifos.assistant.memory.application.dto.MemoryKindsPage;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.application.dto.MemorySearchPage;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryQueries;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.infra.MemoryRevisionRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Memory 를 읽고 쓴다.
 *
 * <p>에이전트의 실행이 받는 항목은 요청자의 범위(USER 의 주인, GROUP 의 같은 그룹)가 정한다. 에이전트마다 영역을 나누지 않아 어느 에이전트든 요청자의
 * 기억을 신원까지 모든 영역에서 읽는다(ADR-053). 그 판정은 {@link #accessOf} 하나가 갖는다.
 *
 * <p>제목과 본문은 주인 데이터 key 의 암호문으로 저장한다(ADR-20261103 / memory-encryption). 풀지 못한 줄은 실행에 싣지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemoryService {

    private static final Sort BY_ID = Sort.by("id");
    /** 문서 이름은 소문자나 숫자로 시작하고 소문자, 숫자, 하이픈만 쓴다. 128자까지다(ADR-057). */
    private static final Pattern DOCUMENT_KEY = Pattern.compile("[a-z0-9][a-z0-9-]{0,127}");

    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final AgentService agents;
    private final MemoryCollectionService collections;
    private final MemoryTexts texts;
    private final MemoryRevisionWriter revisionWriter;
    private final MemoryRelevanceSearch relevanceSearch;
    private final MemoryMerges merges;
    private final MemoryCaptureLimit limit;
    private final MemoryExecutionReads executionReads;
    private final DecisionFeedbackRecorder feedback;
    private final Clock clock;


    /** 이 사용자가 볼 수 있는 기억과 개인 지식 문서 제안을 낸다. 받아들인 문서는 문서 API 가 낸다. */
    public List<Memory> readableBy(CurrentUser user) {
        return memories.findAll(MemoryQueries.listedFor(user.id(), user.groupId()), BY_ID);
    }


    /** 요청자가 주인인 USER 범위의 받아들인 문서를 collection 과 이름 순으로 낸다. 제안과 대체된 문서는 빼고 본문은 {@link #contentOf} 로 읽는다. */
    public List<Memory> documentsOf(CurrentUser user) {
        return memories.findByScopeAndOwnerUserIdAndEntryTypeOrderByCollectionAscDocumentKeyAsc(
            MemoryScope.USER, user.id(), MemoryEntryType.DOCUMENT).stream().filter(MemoryService::listedDocument).toList();
    }


    /** 번호로 문서 하나를 읽는다. 없는 문서와 남의 문서와 문서가 아닌 항목은 같은 MEMORY_NOT_FOUND 다. */
    public Memory documentFor(CurrentUser user, Long id) {
        return requireOwnDocument(user, memories.findById(id).orElseThrow(MemoryService::notFound));
    }


    /** 요청자의 그룹이 쓰는 collection 이다. 그룹이 없으면 빈 목록이다. */
    @Transactional(readOnly = true)
    public List<MemoryCollection> collectionsFor(CurrentUser user) {
        return user.groupId() == null ? List.of() : collections.collectionsOf(user.groupId());
    }


    /**
     * 문서를 바로 승인하고 검색 대상으로 둔다(ADR-057). key 는 사용자 안에서 하나라 다른 collection 에 같은 key 의 쓰는 중 주제 문서가 있어도 거절한다. 검사와 저장을
     * 도구 쓰기와 같은 사용자 잠금 안에서 해 동시에 다른 collection 에 같은 key 가 생기지 않게 한다({@code docs/features/memory/memory-topic-thread/design.md}).
     */
    @Transactional
    public Memory createDocument(CurrentUser user, String collection, String documentKey, String title, String content) {
        if (documentKey == null || !DOCUMENT_KEY.matcher(documentKey).matches() || MemoryTopics.reservedKey(documentKey)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "a document key is invalid");
        }
        // 잠금을 어떤 조회보다 먼저 잡는다. REPEATABLE READ 는 첫 조회에서 스냅샷을 정해, 잠금 전에 읽으면 잠금을 기다리는 사이 커밋된 문서를 아래 key 검사가 보지 못한다
        limit.lockWrites(user);
        if (collectionsFor(user).stream().noneMatch(candidate -> candidate.key().equals(collection))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "a collection is not available");
        }
        if (memories.findByScopeAndOwnerUserIdAndCollectionAndDocumentKey(
            MemoryScope.USER, user.id(), collection, documentKey)
            .isPresent()) {
            throw documentExists();
        }
        boolean takenElsewhere = memories.findByScopeAndOwnerUserIdAndDocumentKeyAndCollectionNotOrderByIdAsc(MemoryScope.USER, user.id(), documentKey, collection)
            .stream()
            .anyMatch(found -> MemoryTopics.personal(found) && found.retrieval() != MemoryRetrieval.ARCHIVE);
        if (takenElsewhere && MemoryTopics.topicCollection(collection)) {
            throw documentExists();
        }
        try {
            // key 를 풀지 못하면 넣기 전에 거절돼 평문이 저장되지 않는다
            return texts.insert(Memory.document(
                user.id(), collection, documentKey, title, content, clock.instant()));
        } catch (DataIntegrityViolationException e) {
            // 두 요청이 중복 조회를 함께 지난 경우다. 유일 제약이 막는다
            throw documentExists();
        }
    }


    /** 화면이 읽은 버전과 같을 때 문서를 고친다(ADR-057). */
    @Transactional
    public Memory reviseDocument(CurrentUser user, Long id, String content, int expectedRevision) {
        Memory memory = lockedDocument(user, id, expectedRevision);
        return reviseDocument(user, memory, content);
    }


    public Memory reviseDocument(CurrentUser user, Memory locked, String content) {
        return revisionWriter.reviseOnScreen(user, locked, content, null, locked.retrieval());
    }


    Memory lockedDocument(CurrentUser user, Long id, int expectedRevision) {
        Memory memory = requireOwnDocument(user, memories.findByIdForUpdate(id).orElseThrow(MemoryService::notFound));
        if (memory.revision() != expectedRevision) {
            throw new ApiException(ErrorCode.MEMORY_REVISION_CONFLICT, "the document revision has changed");
        }
        return memory;
    }


    /**
     * 그 사람이 요청한 에이전트 실행이 받는 collection 이다. 조립, 기억 도구, 카드 저장, 하루 정리가 모두 이 판정을 쓴다.
     *
     * <p>에이전트의 주인, 공개 범위, 종류로 나누지 않고 요청자의 모든 영역을 낸다(ADR-053). 그룹 목록에서 빠진 영역도 요청자가 볼 수 있는 항목이 남아 있으면
     * 넣는다. 작업 지식은 전용 도구만 다루므로 넣지 않는다. 찾지 못한 에이전트와 에이전트가 없는 실행은 아무것도 받지 않는다.
     *
     * @param user 실행을 요청한 사용자
     * @param agentId 실행의 에이전트 번호. 없는 실행이면 null 이다
     */
    public MemoryAccess accessOf(CurrentUser user, Long agentId) {
        if (agents.findById(agentId).isEmpty()) {
            return MemoryAccess.none();
        }
        Set<String> areas = new HashSet<>(memories.findReadableCollections(user.id(), user.groupId()));
        collectionsFor(user).forEach(collection -> areas.add(collection.key()));
        return MemoryAccess.of(areas);
    }


    /** 본문까지 항상 싣는 항목. ACCEPTED 이고 꺼내는 방식이 ALWAYS 인 것만이다. */
    public List<Memory> alwaysInjectedFor(CurrentUser user, MemoryAccess access) {
        return injectableFor(user, access, MemoryRetrieval.ALWAYS);
    }


    /** 제목만 싣는 항목. ACCEPTED 이고 꺼내는 방식이 SEARCH 인 것이다. ARCHIVE 와 출처 원문은 싣지 않는다. */
    public List<Memory> indexedFor(CurrentUser user, MemoryAccess access) {
        return injectableFor(user, access, MemoryRetrieval.SEARCH);
    }


    /** 제목과 일반 본문에서 관련도 순으로 찾는다. 외부 트랜잭션과 분리해 검색 statement에만 2초 제한을 적용한다. */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, timeout = 2)
    public MemorySearchPage searchFor(CurrentUser user, MemoryAccess access, String query, int limit, MemorySearchCursor cursor, Optional<float[]> queryVector) {
        return relevanceSearch.searchFor(user, access, query, limit, cursor, queryVector);
    }


    /** 준 종류가 하나라도 붙은 요청자의 개인 기억과 문서를 번호 내림차순으로 낸다. 글로 찾기와 같은 트랜잭션 조건으로 돈다. */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, timeout = 2)
    public MemoryKindsPage findByKinds(CurrentUser user, MemoryAccess access, MemoryKinds kinds, int limit, MemoryKindsCursor cursor) {
        return relevanceSearch.findByKinds(user, access, kinds, limit, cursor);
    }


    /**
     * 제목만 실렸던 ACCEPTED 항목의 본문을 낸다.
     *
     * <p>볼 수 없는 항목, 승인 전인 항목, 보관한 항목, 이 실행이 받지 않는 collection 의 항목은 모두 없는 항목과
     * 같은 MEMORY_NOT_FOUND 다. 다르게 답하면 그 항목이 있다는 사실이 새어 나간다.
     */
    public Memory bodyFor(CurrentUser user, MemoryAccess access, Long id) {
        Memory memory = requireReadable(user, id);
        // 늘 넣는 개인 기억도 종류로 찾아지므로 본문을 읽을 수 있어야 한다. 그룹 기억은 지금처럼 색인에 실리는 것만 읽는다
        if (!readableByTool(memory, access) && !(memory.scope() == MemoryScope.USER && reachable(memory, access))) {
            throw notFound();
        }
        // 가린 기억은 가린 글의 복사본으로 낸다. 실행에서 통째로 빠지는 기억은 없는 항목과 같다
        return executionReads.forExecution(List.of(memory), access.personalOnly()).stream().findFirst().orElseThrow(MemoryService::notFound);
    }


    public boolean readableByTool(Memory memory, MemoryAccess access) {
        return memory.retrieval() == MemoryRetrieval.SEARCH && reachable(memory, access);
    }


    /** 그 실행에 싣거나 찾게 할 수 있는 쓰는 중인 항목인가. 늘 넣는 기억도 든다. 누가 볼 수 있는 범위인지는 부르는 쪽이 따로 본다. */
    static boolean reachable(Memory memory, MemoryAccess access) {
        return MemoryQueries.notTaskKnowledge(memory) && memory.status() == MemoryStatus.ACCEPTED
            && memory.retrieval() != MemoryRetrieval.ARCHIVE
            && memory.entryType() != MemoryEntryType.SOURCE
            && access.allows(memory)
            && !(access.personalOnly() && memory.scope() == MemoryScope.GROUP)
            && memory.supersededByMemoryId() == null;
    }


    /** 지금 화면이 만드는 항목이다. core collection 에 둔다. */
    @Transactional
    public Memory create(CurrentUser user, MemoryScope scope, String title, String content, boolean alwaysInject) {
        return create(
            user,
            scope,
            title,
            content,
            Memory.DEFAULT_COLLECTION,
            MemoryRetrieval.ofAlwaysInject(alwaysInject));
    }


    @Transactional
    public Memory create(
        CurrentUser user,
        MemoryScope scope,
        String title,
        String content,
        String collection,
        MemoryRetrieval retrieval) {
        if (scope == null) {
            throw new ApiException(ErrorCode.MEMORY_SCOPE_REQUIRED, "memory scope is required");
        }
        if (MemoryCollection.KNOWLEDGE.key().equals(collection)) {
            // 개인 지식은 사용자의 문서로만 둔다. 그룹 범위와 일반 기억 항목을 두지 않는다(ADR-20261203 / personal-knowledge)
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the knowledge collection only holds user documents");
        }
        MemoryPlacement placement = placement(collection, retrieval);
        if (scope == MemoryScope.GROUP) {
            requireAdmin(user);
            return texts.insert(Memory.accepted(
                scope, null, user.groupId(), title, content, placement, user.id(), clock.instant()));
        }
        Memory created = Memory.accepted(scope, user.id(), null, title, content, placement, user.id(), clock.instant());
        // 화면에는 요약 칸이 없다(PR2 전). 이관과 같은 규칙으로 짧은 개인 사실은 본문을 요약으로 둔다
        return texts.insert(created.fillSummary(MemorySummaryRule.summaryOf(created, content, retrieval)));
    }


    /** 에이전트가 제안한 개인 항목을 만든다. GROUP 제안은 만들지 않는다. */
    @Transactional
    public Memory proposeUser(CurrentUser user, String title, String content, Long proposedByExecutionId) {
        Instant now = clock.instant();
        Memory proposed = texts.insert(Memory.proposedUser(user.id(), title, content, proposedByExecutionId, now));
        feedback.record(
            MemoryProposalFeedback.of(user, proposed, FeedbackEventType.SURFACED, FeedbackActor.AGENT, now));
        return proposed;
    }


    @Transactional
    public Memory accept(CurrentUser user, Long id) {
        Memory memory = requireDecidableForUpdate(user, id);
        boolean proposal = memory.status() == MemoryStatus.PROPOSED;
        Instant now = clock.instant();
        memory.accept(user.id(), now);
        Memory accepted = MemoryTopicKeys.ensure(memories, memories.save(memory));
        if (proposal) {
            // 합치기 제안이어도 옛 기억을 대신하지 않는다. 남은 합치기 제안은 하루 정리가 replaces 로 처리한다
            feedback.record(
                MemoryProposalFeedback.of(user, accepted, FeedbackEventType.ACCEPTED, FeedbackActor.USER, now));
        }
        return accepted;
    }


    /**
     * 지금 화면의 수정이다. 본문과 항상 실을지만 바꾼다.
     *
     * <p>항상 싣지 않게 바꾸면 색인으로 간다. 이미 보관(ARCHIVE)한 항목은 보관한 채로 둔다. 이 화면이 보관을 모르므로
     * 본문만 고친 것이 그 항목을 색인으로 되살리지 않게 한다.
     *
     * @throws ApiException 풀지 못한 줄일 때. MEMORY_ENCRYPTION_UNAVAILABLE
     */
    @Transactional
    public Memory update(CurrentUser user, Long id, String content, boolean alwaysInject, int expectedRevision) {
        Memory memory = requireMemoryForUpdate(user, id);
        if (memory.revision() != expectedRevision) {
            throw new ApiException(ErrorCode.MEMORY_REVISION_CONFLICT, "the memory revision has changed");
        }
        MemoryRetrieval retrieval = alwaysInject
            ? MemoryRetrieval.ALWAYS
            : memory.retrieval() == MemoryRetrieval.ARCHIVE ? MemoryRetrieval.ARCHIVE : MemoryRetrieval.SEARCH;
        return revisionWriter.reviseOnScreen(user, memory, content, screenSummary(memory, content, retrieval), retrieval);
    }


    /**
     * 이 화면은 요약 칸이 없다(PR2 전). 본문이 바뀌면 요약을 {@link MemorySummaryRule} 로 다시 정한다. 짧은 본문은 새 본문이 요약이고 아니면 비운다. 비서가 쓴 요약도
     * 덮는다. 화면에서 고친 사실이 옛 요약으로 매 실행에 남지 않게 한다(설계 DECISION8). 본문이 그대로면 요약도 그대로다.
     */
    private static String screenSummary(Memory memory, String content, MemoryRetrieval retrieval) {
        if (content.equals(memory.content()) && memory.storedSummary() != null) {
            return memory.summary();
        }
        return MemorySummaryRule.summaryOf(memory, content, retrieval);
    }


    /** 본문과 꺼내는 방식을 고친다. 고치기 전의 값을 판으로 남기고 판 번호를 하나 올린다. */
    @Transactional
    public Memory update(CurrentUser user, Long id, String content, MemoryRetrieval retrieval) {
        return revise(user, requireMemoryForUpdate(user, id), content, retrieval);
    }


    /** 항목을 지운다. 마지막 값을 판으로 남기고 그 벡터를 지운 뒤 줄을 지운다. */
    @Transactional
    public void delete(CurrentUser user, Long id) {
        Memory memory = requireWritableForUpdate(user, id);
        deleteLocked(user, memory);
    }


    /** 화면의 일반 기억 경로에서 작업 지식 번호를 받지 않는다. */
    @Transactional
    public void deleteFromMemoryScreen(CurrentUser user, Long id) {
        Memory memory = requireWritableForUpdate(user, id);
        if (!MemoryQueries.notTaskKnowledge(memory)) {
            throw notFound();
        }
        deleteLocked(user, memory);
    }


    private void deleteLocked(CurrentUser user, Memory memory) {
        revisionWriter.beforeDelete(user, memory);
        // 합친 문서를 지우면 그 합치기의 옛 문서와 이 기능 전의 옛 대체 줄도 함께 지운다. 옛 내용이 다시 쓰이지 않게 한다
        merges.eraseReplacedBy(memory);
        memories.delete(memory);
    }


    /** 항목의 이전 버전을 오래된 것부터 낸다. 지운 항목도 버전에 적힌 권한으로 읽는다. */
    public List<MemoryRevision> revisionsOf(CurrentUser user, Long id) {
        return revisions.findByIdMemoryIdOrderByIdRevisionAsc(id).stream()
            .filter(revision -> revision.scope() == MemoryScope.USER
                ? user.id().equals(revision.ownerUserId())
                : user.groupId() != null && user.groupId().equals(revision.groupId()))
            .toList();
    }


    /** 본문을 평문으로 낸다. 풀지 못하면 MEMORY_ENCRYPTION_UNAVAILABLE 이다. */
    public String contentOf(Memory memory) {
        if (!memory.readable()) {
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "the memory cannot be opened");
        }
        return memory.content();
    }


    private List<Memory> injectableFor(CurrentUser user, MemoryAccess access, MemoryRetrieval retrieval) {
        if (access.isEmpty()) {
            return List.of();
        }
        // 풀지 못한 줄은 싣지 않는다. 제목 자리의 「읽지 못함」 이 실행으로 나가지 않게 한다. 가린 기억은 실행용 읽기가 바꾸거나 뺀다
        return executionReads.forExecution(memories.findAll(
            MemoryQueries.injectable(
                user.id(),
                access.groupScope(user.groupId()),
                retrieval,
                access.unrestricted() ? null : access.collections()),
            BY_ID).stream().filter(memory -> memory.readable() && access.allows(memory)).toList(), access.personalOnly());
    }


    Memory revise(CurrentUser user, Memory memory, String content, MemoryRetrieval retrieval) {
        return revisionWriter.revise(user, memory, content, retrieval);
    }


    /** 본문과 요약, 꺼내는 방식을 고친다. 요약이 빈 글이면 지운다. */
    Memory revise(CurrentUser user, Memory memory, String content, String summary, MemoryRetrieval retrieval) {
        return revisionWriter.revise(user, memory, content, summary, retrieval);
    }


    /**
     * 고치거나 지우거나 승인 상태를 바꿀 항목을 쓰기 잠금으로 읽고 쓸 수 있는지 본다.
     *
     * <p>승인과 거절도 잠근다. 잠그지 않고 읽은 값을 통째로 저장하면 그 사이에 커밋된 수정의 본문과 판 번호를 옛 값으로
     * 되돌린다.
     *
     * <p>잠근 뒤에 읽은 값으로 판을 남겨야 하므로, 이 트랜잭션에서 그 항목을 먼저 읽어 두지 않는다.
     */
    private Memory requireWritableForUpdate(CurrentUser user, Long id) {
        Memory memory = memories.findByIdForUpdate(id).orElseThrow(MemoryService::notFound);
        if (!memory.isReadableBy(user.id(), user.groupId()) || memory.status() == MemoryStatus.FORGOTTEN) {
            throw notFound();
        }
        requireWritable(user, memory);
        return memory;
    }


    /**
     * 종류가 MEMORY 인 항목만 잠가 읽는다. 문서는 이 경로로 승인하거나 고치지 못한다. 문서는 문서 API 가 고치고, 이
     * 경로는 항상 싣기를 켤 수 있다(ADR-057).
     */
    private Memory requireMemoryForUpdate(CurrentUser user, Long id) {
        Memory memory = requireWritableForUpdate(user, id);
        if (memory.entryType() != MemoryEntryType.MEMORY) {
            throw notFound();
        }
        return memory;
    }


    /** 받아들이거나 거절할 항목이다. 기억 항목에 더해 지식 문서의 제안도 받는다(ADR-20261203 / personal-knowledge). */
    private Memory requireDecidableForUpdate(CurrentUser user, Long id) {
        Memory memory = requireWritableForUpdate(user, id);
        boolean knowledgeProposal = memory.status() == MemoryStatus.PROPOSED && MemoryCollection.KNOWLEDGE.key().equals(memory.collection());
        if (!MemoryQueries.notTaskKnowledge(memory) || memory.entryType() != MemoryEntryType.MEMORY && !knowledgeProposal) {
            throw notFound();
        }
        return memory;
    }


    private static Memory requireOwnDocument(CurrentUser user, Memory memory) {
        if (memory.scope() != MemoryScope.USER || !user.id().equals(memory.ownerUserId()) || !listedDocument(memory)) {
            throw notFound();
        }
        return memory;
    }


    /** 문서 API 가 다루는 문서다. 받아들였고 대체되지 않았다. */
    private static boolean listedDocument(Memory memory) {
        return MemoryQueries.notTaskKnowledge(memory) && memory.entryType() == MemoryEntryType.DOCUMENT
            && memory.status() == MemoryStatus.ACCEPTED
            && memory.supersededByMemoryId() == null;
    }


    private Memory requireReadable(CurrentUser user, Long id) {
        Memory memory = memories.findById(id).orElseThrow(MemoryService::notFound);
        if (!memory.isReadableBy(user.id(), user.groupId()) || memory.status() == MemoryStatus.FORGOTTEN) {
            throw notFound();
        }
        return memory;
    }


    private static MemoryPlacement placement(String collection, MemoryRetrieval retrieval) {
        if (!MemoryPlacement.isCollectionKey(collection)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "a collection key is invalid");
        }
        MemoryRevisionWriter.requirePlaceable(retrieval);
        return new MemoryPlacement(collection, retrieval);
    }


    private static void requireAdmin(CurrentUser user) {
        if (!user.isAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "this action is limited to the group admin");
        }
    }


    private static void requireWritable(CurrentUser user, Memory memory) {
        if (memory.scope() == MemoryScope.GROUP && !user.isAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "this action is limited to the group admin");
        }
    }


    private static ApiException documentExists() {
        return new ApiException(ErrorCode.MEMORY_DOCUMENT_EXISTS, "a document with that name already exists");
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.MEMORY_NOT_FOUND, "no such memory");
    }

}
