package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.KnowledgeArchiveRequest;
import com.bifos.assistant.memory.application.dto.KnowledgeProposal;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.OrganizeScope;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemorySaveFit;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.memory.profilehold.application.MemoryHeldRevisions;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 모델이 개인 문서를 쓰고 고치고 보관하는 길이다(ADR-20261203 / personal-knowledge). 계약은
 * {@code docs/features/memory/memory/flow.md} 의 「지식 문서」 가 갖는다. 새 문서의 collection 은 모델이 고르고 주지 않으면 개인 지식이다. 고치기는 사람이
 * 화면에서 쓴 문서와 가져온 문서를 포함해 그 실행이 받는 collection 의 개인 문서에 닿는다(작업 지식 밖).
 *
 * <p>출처와 상관없이 바로 쓰고 부르는 쪽이 정한 출처 표시를 더한다(ADR-20261204 / memory-auto-save). {@code replaces} 로 옛 문서를 합치면
 * {@link MemoryMerges} 가 옛 문서를 지우기 대기로 두고 key 를 넘겨받는다. {@code memory_read} 가 덧붙이는 링크 풀이도 갖는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class KnowledgeDocuments {

    private static final String COLLECTION = MemoryCollection.KNOWLEDGE.key();
    /** 본문에서 찾는 링크의 모양이다. key 는 문서 API 의 key 와 같은 모양이다. */
    static final Pattern LINK = Pattern.compile("\\[\\[([a-z0-9][a-z0-9-]{0,127})]]");
    /** 한 문서에서 푸는 링크 수의 상한이다. 넘는 링크는 줄을 붙이지 않는다. */
    static final int MAX_LINKS = 20;

    private final MemoryService memoryService;
    private final MemoryTexts texts;
    private final MemoryRepository memories;
    private final MemoryCaptureRepository captures;
    private final MemoryCaptureLimit limit;
    private final MemoryForgetting forgetting;
    private final MemoryArchiving archiving;
    private final MemoryMerges merges;
    private final MemoryOrganizeProposals organizeProposals;
    private final MemorySaveTargets targets;
    private final MemoryExecutionReads executionReads;
    private final MemoryHeldRevisions heldRevisions;
    private final Clock clock;


    /** 그 번호가 요청자의 예매와 딸린 기록의 묶음인가. 없는 번호와 남의 묶음은 거짓이다. 고칠 수 있는 상태인지는 {@link #write} 가 본다. */
    @Transactional(readOnly = true)
    public boolean ownsLinkedRecord(CurrentUser user, Long id) {
        return memories.findById(id)
            .filter(memory -> memory.scope() == MemoryScope.USER && Objects.equals(memory.ownerUserId(), user.id()))
            .filter(memory -> MemoryTopics.linkedRecord(memory.documentKey()))
            .isPresent();
    }


    /** 새 문서를 만들거나 {@code memoryId} 의 문서를 고친다. 합칠 옛 문서는 지식 collection 에서 고른다. 요청이 고른 collection 도 지식이어야 한다. */
    @Transactional
    public KnowledgeResult write(CurrentUser user, KnowledgeWriteRequest request) {
        return write(user, MemoryAccess.of(Set.of(COLLECTION)), request, null);
    }


    /**
     * 하루 정리 트리의 쓰기다. {@code organize} 가 null 이면 보통 쓰기와 같다. 하루 정리면 새 문서의 collection 을 요청이 그 실행의 영역 집합 안에서 골라야 하고,
     * 하루 상한을 보며, 출처 없는 쓰기를 거절하고, {@code replaces} 의 남은 제안을 옮긴 뒤 지운다({@code docs/features/memory/memory-topic-thread/design.md} 의
     * 「하루 정리(PR2)」). 정리의 새 문서는 늘 합치기라 비운 collection 을 채우지 않고 거절한다.
     *
     * <p>새 문서의 collection 은 요청이 고른 것이다. 서버는 그 값을 바꾸지 않고, 그 실행이 받지 않거나 문서를 둘 수 없는 collection 이면 거절한다.
     *
     * @param access 부른 에이전트가 읽는 범위. 그 범위 밖의 옛 문서는 합치지 않는다
     */
    @Transactional
    public KnowledgeResult write(CurrentUser user, MemoryAccess access, KnowledgeWriteRequest request, OrganizeScope organize) {
        if (MemorySecrets.present(request.title(), request.content(), request.summary())) {
            return KnowledgeResult.of(Outcome.SECRET_REFUSED);
        }
        String collection = request.collection() != null ? request.collection() : organize != null ? null : COLLECTION;
        if (request.memoryId() == null && (collection == null || !MemoryTopics.topicCollection(collection) || !access.allows(collection))) {
            return KnowledgeResult.of(Outcome.COLLECTION_NOT_ALLOWED);
        }
        // 사람이 시작하지 않은 일은 습관 문서와 묶음을 새로 쓰지도 못한다. 있는 문서를 고치는 길은 MemorySaveTargets 가 막는다
        if (request.memoryId() == null && !access.allowsKey(request.documentKey())) {
            return KnowledgeResult.of(Outcome.COLLECTION_NOT_ALLOWED);
        }
        if (organize == null) {
            limit.lockWrites(user);
            return encrypted(() -> request.memoryId() == null ? create(user, access, collection, request, List.of())
                : revise(user, access, request, List.of(), false));
        }
        if (request.memoryId() == null && !organize.collections().contains(collection)) {
            return KnowledgeResult.of(Outcome.COLLECTION_NOT_ALLOWED);
        }
        // 하루 정리는 묶음을 읽고 보관만 한다. 고치거나 합치면 기록을 다시 찾을 값이 사라질 수 있다. 있는 묶음을 고치는 길은 revise 가 막는다
        if (request.memoryId() == null && MemoryTopics.linkedRecord(request.documentKey())) {
            return KnowledgeResult.of(Outcome.LINKED_RECORD);
        }
        OrganizeScope.Gate gate = limit.organizeGate(user, organize, request.memoryId(), request.replaces(), false);
        if (gate.refused()) {
            return KnowledgeResult.of(switch (gate.refusal()) {
                case NO_SOURCE -> Outcome.NO_SOURCE;
                case LINKED_RECORD -> Outcome.LINKED_RECORD;
                case DAILY_LIMIT -> Outcome.DAILY_LIMIT;
            });
        }
        return encrypted(() -> request.memoryId() == null
            ? create(user, access, collection, request, gate.proposals())
            : revise(user, access, request, gate.proposals(), true));
    }


    /**
     * 개인 맥락 주제 문서(기억과 지식 문서)를 보관한다. 그 실행이 받는 collection 의 문서만 다룬다. 본문이 바뀌지 않으므로 출처 표시를 더하지 않고 요약도 그대로
     * 둔다.
     */
    @Transactional
    public KnowledgeResult archive(CurrentUser user, MemoryAccess access, KnowledgeArchiveRequest request) {
        return archive(user, access, request, null);
    }


    /** 하루 정리 트리의 보관이다. {@code organize} 가 null 이면 보통 보관과 같다. 하루 정리의 보관은 하루 상한에 센다. */
    @Transactional
    public KnowledgeResult archive(CurrentUser user, MemoryAccess access, KnowledgeArchiveRequest request, OrganizeScope organize) {
        if (organize == null) {
            limit.lockWrites(user);
        } else if (limit.organizeGate(user, organize, request.memoryId(), List.of(), true).refused()) {
            return KnowledgeResult.of(Outcome.DAILY_LIMIT);
        }
        return encrypted(() -> {
            Optional<Memory> found = archiving.lockedTopic(user, access, request.memoryId());
            if (found.isEmpty()) {
                return KnowledgeResult.of(Outcome.TARGET_NOT_FOUND);
            }
            Memory target = found.get();
            if (target.retrieval() == MemoryRetrieval.ARCHIVE) {
                return new KnowledgeResult(Outcome.ALREADY_ARCHIVED, target.id());
            }
            // 사람이 되살린 그대로인 문서를 다음 날 하루 정리가 다시 보관하지 않는다. 되살린 뒤 고쳤으면 다시 본다(설계 「자동 보관(PR3)」)
            if (organize != null && archiving.restoredUnchanged(target)) {
                return new KnowledgeResult(Outcome.RESTORED_KEPT, target.id());
            }
            int base = target.revision();
            archiving.place(user, target, true);
            record(target.id(), user, request.conversationId(), request.executionId(), MemoryCaptureKind.ARCHIVED, base, request.externalRead());
            return new KnowledgeResult(Outcome.ARCHIVED, target.id());
        });
    }


    /** 개인 지식 문서를 잠가 읽고 판이 같을 때 보관 상태를 바꾼다. 문서 API 가 쓰고, 보관과 되살리기는 {@link MemoryArchiving} 과 같다. */
    @Transactional
    public Memory placeKnowledgeDocument(CurrentUser user, Long id, int expectedRevision, boolean archived) {
        Memory memory = memoryService.lockedDocument(user, id, expectedRevision);
        if (!COLLECTION.equals(memory.collection())) {
            throw new ApiException(ErrorCode.MEMORY_NOT_FOUND, "memory not found");
        }
        return archiving.place(user, memory, archived);
    }


    /** 제안이 만들어진 때 대상이 이미 보관돼 있었다면 보관 상태를 유지하는 수정 제안이다. */
    public KnowledgeProposal proposalOf(Memory proposal) {
        if (proposal.entryType() != MemoryEntryType.DOCUMENT || proposal.status() != MemoryStatus.PROPOSED) {
            return null;
        }
        Optional<MemoryCapture> capture = captures.findFirstByMemoryIdAndKindOrderByIdDesc(proposal.id(), MemoryCaptureKind.PROPOSED)
            .filter(row -> !row.replacedMemoryIds().isEmpty());
        if (capture.isEmpty()) {
            return new KnowledgeProposal(KnowledgeProposal.Kind.NEW, null);
        }
        MemoryCapture row = capture.get();
        Long targetId = row.replacedMemoryIds().getFirst();
        boolean archive = isArchiveProposal(proposal, targetId, row.baseRevision());
        return new KnowledgeProposal(archive ? KnowledgeProposal.Kind.ARCHIVE : KnowledgeProposal.Kind.UPDATE, targetId);
    }


    private boolean isArchiveProposal(Memory proposal, Long targetId, Integer baseRevision) {
        if (proposal.retrieval() != MemoryRetrieval.ARCHIVE || baseRevision == null) {
            return false;
        }
        // 대상이 사라졌거나 버전이 바뀌면 화면에는 공통 동작인 문서 대체를 안내한다.
        return memories.findById(targetId)
            .filter(target -> Objects.equals(target.ownerUserId(), proposal.ownerUserId()))
            .filter(target -> target.supersededByMemoryId() == null && target.revision() == baseRevision)
            .filter(target -> target.retrieval() != MemoryRetrieval.ARCHIVE)
            .isPresent();
    }


    /**
     * 새 문서를 쓴다. 같은 글이 있으면 새 줄을 만들지 않는다. 같은 key 의 받아들인 문서가 있으면 그 번호를 알리고, 보관한 문서면 번호는 null 이다. 같은 key 의 남은 제안은 본문이 같으면 받아들이고, 다르면 지우고 이번 본문으로
     * 새로 만든다(설계 DECISION17). 고쳐 받아들이면 되돌릴 때 제안의 본문을 되살릴 길이 없어서다. 거절한 제안은 key 를 비우므로 같은 key 로 걸리지 않는다.
     * 같은 key 의 줄은 번호만 찾고 처음 읽을 때 잠근다(rule-68).
     *
     * <p>key 는 사용자 안에서 하나다. 다른 collection 에 같은 key 의 쓰는 중 주제 문서가 있으면 만들지 않는다. 그 문서가 이 실행이 받지 않는 collection 에 있으면
     * 번호를 알리지 않는다. 막지 않으면 {@code [[key]]} 가 번호 작은 쪽으로 풀려 엉뚱한 문서가 열린다. 이번에 합쳐 대신할 옛 문서는 그 검사에서 뺀다.
     *
     * <p>새 문서는 대신할 옛 문서의 key 를 어느 collection 에서든 넘겨받는다. 다른 collection 의 다른 쓰는 중 주제 문서도 그 key 를 쓰면(배포 전부터 겹친 key)
     * 넘겨받지 않고 그 key 에 짧은 꼬리를 붙인 key 를 받는다({@code docs/features/memory/memory-topic-thread/design.md} 의 「영역을 넘는 합치기(PR2)」).
     */
    private KnowledgeResult create(CurrentUser user, MemoryAccess access, String collection, KnowledgeWriteRequest request, List<Long> proposals) {
        // key 가 겹치는지보다 먼저 본다. 같은 글을 다시 저장한 것이면 key 를 바꿔 다시 부르게 하지 않는다
        Optional<Memory> same = targets.sameText(user, access, request.documentKey(), request.title(), request.content(), request.replaces());
        if (same.isPresent()) {
            MemorySaveFit fit = MemorySaveTargets.fit(user, access, same.get());
            if (fit != MemorySaveFit.WRITABLE) {
                return refused(fit, same.get(), request, Outcome.NOT_ALLOWED);
            }
            organizeProposals.eraseProposals(proposals, MemoryCaptureService.ORGANIZE_PROPOSAL);
            addKinds(same.get(), request.kinds());
            return new KnowledgeResult(Outcome.ALREADY_KNOWN, same.get().id(), List.of(), request.replaces().stream().distinct().toList(), null,
                same.get().kinds());
        }
        String key = request.documentKey();
        boolean inherits = merges.holdsKey(user, access, request.replaces(), key);
        Optional<Memory> elsewhere = activeTopicWithKeyElsewhere(user, access, collection, key, request.replaces());
        if (elsewhere.isPresent() && !inherits) {
            return new KnowledgeResult(Outcome.KEY_EXISTS, access.allows(elsewhere.get()) ? elsewhere.get().id() : null);
        }
        if (elsewhere.isPresent()) {
            key = MemoryTopicKeys.withTail(key);
            inherits = false;
        }
        Optional<Memory> sameKey = memories.findUserDocumentId(user.id(), collection, key).flatMap(memories::findByIdForUpdate);
        // 다른 영역의 합치기 대기 문서가 가진 key 도 새로 쓰지 않는다. 쓰면 합치기를 되돌렸을 때 두 문서가 같은 key 를 갖는다
        if (!inherits && sameKey.filter(row -> row.status() == MemoryStatus.ACCEPTED).isEmpty() && mergedKeyElsewhere(user, collection, key)) {
            return KnowledgeResult.of(Outcome.KEY_FORGOTTEN);
        }
        if (sameKey.isPresent() && sameKey.get().status() == MemoryStatus.FORGOTTEN) {
            // 대화에서 지운 같은 key 의 문서는 지우기를 먼저 확정하고 새로 쓴다. 남겨 두면 key 의 유일 제약에 걸린다.
            // 출처별 지우기와 합치기의 대기는 24시간 되돌리기를 지키려고 확정하지 않고 다른 key 를 쓰게 한다
            if (!forgetting.settleIfCaptured(sameKey.get().id())) {
                return KnowledgeResult.of(Outcome.KEY_FORGOTTEN);
            }
            memories.flush();
            sameKey = Optional.empty();
        }
        // 같은 collection 의 같은 key 문서는 이번에 합쳐 대신할 때만 key 를 넘겨준다
        if (sameKey.isPresent() && sameKey.get().status() == MemoryStatus.ACCEPTED
            && !(request.replaces().contains(sameKey.get().id()) && merges.replaceable(user, access, sameKey.get(), null, key))) {
            // 보관한 문서의 번호를 주면 모델이 고치는데, 고쳐도 보관 상태라 다음 실행에 보이지 않는다. 번호 없이 알려 다른 key 로 새로 쓰게 한다
            return new KnowledgeResult(Outcome.KEY_EXISTS,
                sameKey.get().retrieval() == MemoryRetrieval.ARCHIVE ? null : sameKey.get().id());
        }
        if (sameKey.isPresent() && sameKey.get().status() == MemoryStatus.PROPOSED) {
            // 풀지 못한 제안은 본문을 비교할 수 없고, 지운 뒤 새 문서의 암호화가 막히면 제안만 잃는다. 지우기 전에 멈춘다
            if (!sameKey.get().readable()) {
                return KnowledgeResult.of(Outcome.ENCRYPTION_UNAVAILABLE);
            }
            if (request.content().equals(sameKey.get().content())) {
                // 받아들이면 요청의 제목이 아니라 제안의 제목이 남는다. 그 제목과 본문으로 다시 보고 비밀값이면 제안으로 둔다
                if (MemorySecrets.present(sameKey.get().title(), sameKey.get().content())) {
                    return KnowledgeResult.of(Outcome.SECRET_REFUSED);
                }
                Long accepted = sameKey.get().id();
                KnowledgeResult result = acceptProposal(user, request, accepted);
                // 하루 정리가 같은 글의 제안을 받아들였으면 그 줄은 남기고 나머지 제안만 지운다
                organizeProposals.eraseProposals(proposals.stream().filter(id -> !id.equals(accepted)).toList(), MemoryCaptureService.ORGANIZE_PROPOSAL);
                return result;
            }
            memoryService.delete(user, sameKey.get().id());
            memories.flush();
        }
        // 대신할 옛 문서가 쓰던 key 는 새 문서가 넘겨받는다. 넣기 바로 전에 옛 key 를 비워 유일 제약과 옛 문서로의 풀이를 막는다.
        // 같은 key 의 제안 처리가 일찍 끝나는 길(받아들이기, 거절) 뒤에 두어, 합치지 않은 옛 문서가 key 만 잃지 않게 한다
        List<Long> keyHolders = inherits ? merges.releaseKey(user, access, request.replaces(), key) : List.of();
        Memory created = Memory.remembered(user.id(), request.title(), request.content(), new MemoryPlacement(collection, MemoryRetrieval.SEARCH),
            request.executionId(), clock.instant()).asDocument(key)
            .fillSummary(request.summary() == null ? "" : request.summary())
            .kinds(request.kinds() == null ? MemoryKinds.NONE : request.kinds());
        created.provenance(created.provenance().with(request.provenance()));
        Memory saved = texts.insert(created);
        // 합친 옛 문서는 지우기 대기가 되고 새 문서가 그 출처 표시를 이어받는다(스펙 DECISION27, DECISION35). 하루 정리가 옮긴 제안은 대기 없이 지운다
        List<Long> replaced = new ArrayList<>(merges.merge(user, access, saved,
            request.replaces().stream().filter(id -> !proposals.contains(id)).toList(), keyHolders));
        organizeProposals.eraseProposals(proposals, MemoryCaptureService.ORGANIZE_PROPOSAL);
        MemoryStatus previous = replaced.isEmpty() && !proposals.isEmpty() ? MemoryStatus.PROPOSED : null;
        replaced.addAll(proposals);
        captures.save(MemoryCapture.of(saved.id(), user.id(), request.conversationId(), request.executionId(), MemoryCaptureKind.CREATED,
            saved.revision(), previous, request.externalRead()).replacing(replaced));
        log.info("knowledge captured userId={} memoryId={} executionId={} kind={} replaced={}", user.id(), saved.id(), request.executionId(),
            MemoryCaptureKind.CREATED, replaced);
        List<Long> notReplaced = request.replaces().stream().distinct().filter(id -> !replaced.contains(id)).toList();
        return new KnowledgeResult(Outcome.CREATED, saved.id(), replaced, notReplaced, key.equals(request.documentKey()) ? null : key, saved.kinds());
    }


    /** 본문이 같은 같은 key 의 제안을 받아들인다. 되돌리면 제안으로 돌아간다. */
    private KnowledgeResult acceptProposal(CurrentUser user, KnowledgeWriteRequest request, Long proposalId) {
        Memory accepted = memoryService.accept(user, proposalId);
        accepted.provenance(accepted.provenance().with(request.provenance()));
        captures.save(MemoryCapture.of(accepted.id(), user.id(), request.conversationId(), request.executionId(), MemoryCaptureKind.CREATED,
            accepted.revision(), MemoryStatus.PROPOSED, request.externalRead()));
        // 새 문서를 만들지 않았으므로 이번 호출의 replaces 는 모두 대신하지 못한 것으로 알린다. 옛 문서는 key 와 함께 그대로 남는다
        addKinds(accepted, request.kinds());
        return new KnowledgeResult(Outcome.CREATED, accepted.id(), List.of(), request.replaces().stream().distinct().toList(), null, accepted.kinds());
    }


    /** 새로 쓰려던 글이 이미 있을 때 준 종류를 그 줄에 더한다. 이때는 빼지 않는다. */
    private void addKinds(Memory locked, MemoryKinds given) {
        if (given != null) {
            targets.replaceKinds(locked, locked.kinds().with(given));
        }
    }


    /** 쓸 수 없는 줄을 가리킨 저장의 결과다. 아무것도 바꾸지 않았다. {@code hidden} 은 있다는 사실을 알리지 않을 때의 결과다. */
    private static KnowledgeResult refused(MemorySaveFit fit, Memory memory, KnowledgeWriteRequest request, Outcome hidden) {
        Outcome outcome = switch (fit) {
            case ARCHIVED -> Outcome.ARCHIVED_COPY;
            case SUPERSEDED -> Outcome.SUPERSEDED_COPY;
            case OTHER_TOOL -> Outcome.WRONG_TOOL;
            case HIDDEN -> hidden;
            case WRITABLE -> throw new IllegalStateException("a writable document is not refused");
        };
        Long id = fit == MemorySaveFit.HIDDEN ? null : memory.id();
        return new KnowledgeResult(outcome, id, List.of(), request.replaces().stream().distinct().toList());
    }


    /**
     * 고칠 문서는 요청자가 쓰는 중인 개인 문서이고 그 실행이 받는 collection 에 있다. 사람이 화면에서 쓴 문서와 가져온 문서도 든다. 작업 지식은 들지 않는다.
     *
     * @param organizing 하루 정리의 고치기다. 묶음은 고치지 않는다
     */
    private KnowledgeResult revise(
        CurrentUser user, MemoryAccess access, KnowledgeWriteRequest request, List<Long> proposals, boolean organizing) {
        Optional<Memory> found = memories.findByIdForUpdate(request.memoryId());
        if (found.isEmpty()) {
            return KnowledgeResult.of(Outcome.TARGET_NOT_FOUND);
        }
        Memory target = found.get();
        MemorySaveFit fit = MemorySaveTargets.fit(user, access, target, MemoryEntryType.DOCUMENT);
        // 보관한 묶음도 되살리라고 안내하지 않고 같은 까닭으로 거절한다. 볼 수 없는 묶음은 있다는 사실을 알리지 않는다
        if (organizing && fit != MemorySaveFit.HIDDEN && MemoryTopics.linkedRecord(target.documentKey())) {
            return KnowledgeResult.of(Outcome.LINKED_RECORD);
        }
        if (fit != MemorySaveFit.WRITABLE) {
            return refused(fit, target, request, Outcome.TARGET_NOT_FOUND);
        }
        // 요약을 주지 않았으면 지금 요약을 둔다. 빈 글이면 지운다
        String summary = request.summary() == null ? target.summary() : request.summary();
        // 고치기는 지금 제목을 그대로 둔다. 요청의 제목이 아니라 남을 제목과 새 본문, 요약을 함께 본다
        if (MemorySecrets.present(target.title(), request.content(), summary)) {
            return KnowledgeResult.of(Outcome.SECRET_REFUSED);
        }
        if (request.content().equals(target.content()) && summary.equals(target.summary())) {
            // 준 종류만 다르면 새 버전 없이 종류만 바꾼다
            boolean changed = request.kinds() != null && targets.replaceKinds(target, request.kinds());
            return KnowledgeResult.saved(changed ? Outcome.KINDS_UPDATED : Outcome.ALREADY_KNOWN, target);
        }
        // 문서의 제목은 그대로 두고 본문과 요약만 고친다. 문서 API 의 고치기와 같다(ADR-057). 가림이 있으면 칸 구절을 다시 붙인다
        int base = target.revision();
        boolean held = heldRevisions.revise(target, request.content(), request.title(), request.summary(), MemoryHeldRevisions.KNOWLEDGE_CONTENT_MAX,
            content -> memoryService.revise(user, target, content, summary, target.retrieval()));
        target.provenance(target.provenance().with(request.provenance()));
        // 하루 정리가 고치기 제안을 옮긴 쓰기면 그 제안을 지우고 기록에 제안을 옮겼다고 적는다. 하루 상한에 세지 않는다
        organizeProposals.eraseProposals(proposals, MemoryCaptureService.ORGANIZE_PROPOSAL);
        captures.save(MemoryCapture.of(target.id(), user.id(), request.conversationId(), request.executionId(), MemoryCaptureKind.UPDATED, base,
            proposals.isEmpty() ? null : MemoryStatus.PROPOSED, request.externalRead()).replacing(proposals));
        if (request.kinds() != null) {
            targets.replaceKinds(target, request.kinds());
        }
        return KnowledgeResult.saved(held ? Outcome.UPDATED_HELD : Outcome.UPDATED, target);
    }


    /**
     * 하루 정리의 {@code memory_read} 본문 뒤에 붙일, 다른 문서 본문에서 이 문서를 가리킬 때 쓸 {@code [[key]]} 줄이다. 깨진 연결을 맞는 문서의 key 로 고치려면 모델이
     * 그 key 를 알아야 한다(설계 「하루 정리(PR2)」). 개인 맥락 주제 문서가 아니거나 key 가 없으면 빈 글이다.
     */
    public String selfLinkOf(Memory document) {
        return MemoryTopics.personal(document) && document.documentKey() != null ? "\n\n이 문서를 가리키는 연결: [[" + document.documentKey() + "]]" : "";
    }


    /**
     * 개인 맥락 주제 문서면 본문 뒤에 붙일 「가리키는 문서」 줄을 낸다. key 마다 그 접근 범위의 {@code memory_read} 로 읽히는 요청자의 개인 맥락 주제 문서(기억과 지식
     * 문서)면 번호와 제목을, 아니면 「없음」 을 적는다. 이름이 바뀌어도 key 는 그대로라 연결이 유지된다. 주제 문서가 아니거나 링크가 없으면 빈 글이다.
     */
    public String appendixOf(CurrentUser user, MemoryAccess access, Memory document) {
        if (!MemoryTopics.personal(document)) {
            return "";
        }
        Set<String> keys = new LinkedHashSet<>();
        Matcher matcher = LINK.matcher(document.content());
        while (matcher.find() && keys.size() < MAX_LINKS) {
            keys.add(matcher.group(1));
        }
        if (keys.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder("\n\n가리키는 문서:");
        for (String key : keys) {
            // 실행용 읽기를 지난다. 통째로 빠지는 기억은 「없음」, 가린 기억은 가림의 제목이다
            // 쓰는 중 문서가 없으면 되돌릴 수 있는 합치기의 옛 key 로 보고 합친 문서로 푼다(스펙 DECISION23)
            Optional<Memory> target = memories.findByScopeAndOwnerUserIdAndDocumentKeyOrderByIdAsc(MemoryScope.USER, user.id(), key).stream()
                .filter(found -> MemoryTopics.personal(found) && found.readable() && memoryService.readableByTool(found, access))
                .findFirst()
                .or(() -> merges.resolveOldKey(user.id(), key).filter(found -> found.readable() && memoryService.readableByTool(found, access)))
                .flatMap(found -> executionReads.forExecution(List.of(found), access.organizing()).stream().findFirst());
            text.append("\n- [[").append(key).append("]] ")
                .append(target.map(found -> "번호 " + found.id() + ": " + found.title()).orElse("없음"));
        }
        return text.toString();
    }


    /** 그 실행들이 그 사용자에게 남긴 지식 문서 제안의 수다. 처음 채우기가 끝난 뒤 알림 줄을 남길지 정한다. 실행이 없으면 0 이다. */
    public long countProposals(Long userId, Collection<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return 0;
        }
        return captures.countByExecutionsAndCollection(userId, executionIds, MemoryCaptureKind.PROPOSED, COLLECTION);
    }


    /**
     * 주인 데이터 key 를 풀지 못한 거절은 결과로 바꾼다. 다른 오류는 그대로 올린다. 거절 전에 한 쓰기(합치기가 비운 옛 key 등)는 트랜잭션째 되돌린다. 새 문서가 들지
     * 않았는데 옛 문서의 key 만 사라지면 {@code [[key]]} 연결이 끊긴다.
     */
    private static KnowledgeResult encrypted(Supplier<KnowledgeResult> action) {
        try {
            return action.get();
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE) {
                if (TransactionSynchronizationManager.isActualTransactionActive()) {
                    TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                }
                return KnowledgeResult.of(Outcome.ENCRYPTION_UNAVAILABLE);
            }
            throw ex;
        }
    }


    /** 그 사용자의 다른 collection 에 같은 key 를 가진 쓰는 중(보관 아님) 주제 문서다. 이번에 합쳐 대신할 옛 문서는 뺀다. 번호 작은 쪽을 낸다. */
    private Optional<Memory> activeTopicWithKeyElsewhere(
        CurrentUser user, MemoryAccess access, String collection, String documentKey, Collection<Long> replaces) {
        return memories.findByScopeAndOwnerUserIdAndDocumentKeyAndCollectionNotOrderByIdAsc(MemoryScope.USER, user.id(), documentKey, collection).stream()
            .filter(found -> MemoryTopics.personal(found) && found.retrieval() != MemoryRetrieval.ARCHIVE)
            .filter(found -> !(replaces.contains(found.id()) && merges.replaceable(user, access, found, null, documentKey)))
            .findFirst();
    }


    /** 그 사용자의 다른 collection 에 그 key 를 가진 합치기 대기 문서가 있는가. */
    private boolean mergedKeyElsewhere(CurrentUser user, String collection, String documentKey) {
        return memories.findByScopeAndOwnerUserIdAndDocumentKeyAndCollectionNotOrderByIdAsc(MemoryScope.USER, user.id(), documentKey, collection).stream()
            .anyMatch(found -> merges.mergedInto(found).isPresent());
    }


    private void record(Long memoryId, CurrentUser user, Long conversationId, Long executionId, MemoryCaptureKind kind, Integer base,
        boolean externalRead) {
        captures.save(MemoryCapture.of(memoryId, user.id(), conversationId, executionId, kind, base, null, externalRead));
        log.info("knowledge captured userId={} memoryId={} executionId={} kind={}", user.id(), memoryId, executionId, kind);
    }
}
