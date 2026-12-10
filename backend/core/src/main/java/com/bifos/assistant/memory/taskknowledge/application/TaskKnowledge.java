package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import static com.bifos.assistant.memory.domain.MemoryCollection.TASK_KNOWLEDGE;

import com.bifos.assistant.memory.application.MemoryCaptureLimit;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryRevisionWriter;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemoryTexts;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskKnowledgeUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 요청자의 암호화된 개인 요령과 같은 버전을 읽은 실행의 사용 결과를 다룬다. */
@Service
@RequiredArgsConstructor
public class TaskKnowledge {
    private static final Pattern PERSONAL_REF = Pattern.compile("memory:([1-9][0-9]{0,18})@r([1-9][0-9]{0,9})");
    public static final int TITLE_MAX = 200;
    public static final int CONTENT_MAX = 2000;
    /** 개인 요령 문서 열쇠의 길이 상한이다. {@code memory.document_key} 칸의 길이와 같다. */
    public static final int DOCUMENT_KEY_MAX = 128;

    private final TaskKnowledgeRepository entries;
    private final MemoryRepository memories;
    private final MemoryService memoryService;
    private final MemoryRevisionWriter revisions;
    private final MemoryTexts texts;
    private final MemoryCaptureRepository captures;
    private final MemoryForgetting forgetting;
    private final MemoryCaptureLimit limit;
    private final Clock clock;
    private final ServiceTimeProperties serviceTime;
    private final AppUserRepository users;


    @Transactional(readOnly = true)
    public List<Memory> owned(CurrentUser user) {
        return entries.owned(user.id());
    }


    public String topicKey(CurrentUser user, String topic) {
        return "topic-" + texts.taskTopicFingerprint(user.id(), normalizeTopic(topic)).substring(0, 16);
    }


    public static String normalizeTopic(String topic) {
        return Normalizer.normalize(topic, Normalizer.Form.NFKC).replaceAll("(?U)\\s+", " ").strip().toLowerCase(Locale.ROOT);
    }


    public static String siteOf(Memory item) {
        int separator = item.documentKey().lastIndexOf("--");
        return separator < 0 ? null : item.documentKey().substring(0, separator);
    }


    public static String sectionOf(Memory item) {
        int separator = item.documentKey().lastIndexOf("--");
        return separator < 0 ? null : item.documentKey().substring(separator + 2);
    }


    public Optional<String> resolveSite(CurrentUser user, ServicePlaybooks playbooks, String input) {
        return playbooks.siteKey(input).or(() -> {
            String key = input.strip().toLowerCase(Locale.ROOT);
            return entries.owned(user.id()).stream().map(TaskKnowledge::siteOf).filter(key::equals).findFirst();
        });
    }


    @Transactional
    public KnowledgeResult write(CurrentUser user, KnowledgeWriteRequest request) {
        if (MemorySecrets.present(request.title(), request.content())) {
            return KnowledgeResult.of(Outcome.SECRET_REFUSED);
        }
        // 두 실행이 아직 없는 같은 key 를 동시에 추가하려 해도 한 줄만 생긴다.
        limit.lockWrites(user);
        var same = memories.findUserDocumentId(user.id(), TASK_KNOWLEDGE, request.documentKey())
            .flatMap(memories::findByIdForUpdate).orElse(null);
        if (same != null && same.status() != MemoryStatus.FORGOTTEN) {
            if (same.retrieval() == MemoryRetrieval.ARCHIVE) {
                return updateFromExecution(user, same, request, MemoryRetrieval.SEARCH);
            }
            return new KnowledgeResult(Outcome.KEY_EXISTS, same.id());
        }
        if (same != null) {
            // 출처별 지우기의 대기는 24시간 되돌리기를 지키려고 확정하지 않는다. 대화에서 지운 것만 먼저 확정하고 새로 쓴다
            if (!forgetting.settleIfCaptured(same.id())) {
                return KnowledgeResult.of(Outcome.KEY_FORGOTTEN);
            }
            memories.flush();
        }
        Memory created = Memory.remembered(user.id(), request.title(), request.content(),
            new MemoryPlacement(TASK_KNOWLEDGE, MemoryRetrieval.SEARCH), request.executionId(), null, clock.instant())
            .asDocument(request.documentKey());
        created.provenance(created.provenance().with(request.provenance()));
        Memory saved = texts.insert(created);
        captures.save(MemoryCapture.of(saved.id(), user.id(), request.conversationId(), request.executionId(),
            MemoryCaptureKind.CREATED, saved.revision(), null, request.externalRead()));
        return new KnowledgeResult(Outcome.CREATED, saved.id());
    }


    /**
     * 평가 문항의 준비({@code setup.taskKnowledge})로 요청자의 개인 요령 하나를 만든다. 평가 실행기만 부른다
     * (docs/features/admin/eval-screen-actions/design.md 의 「문항 준비」, 설계 DECISION10).
     *
     * <p>쓰기 도구 길({@link #write})과 같이 비밀값을 막고 쓰기 잠금을 잡지만, 되돌리기 기록({@code memory_capture})은 남기지 않는다. 준비는 첫 차례 앞이라
     * 그 기록에 적을 실행이 없다. 같은 열쇠의 줄이 어떤 상태(살아 있음, 보관, 지우기 대기)로든 있으면 만들지 않는다. 쓰기 도구 길처럼 보관 줄을 되살리면 문항이
     * 앞 평가가 남긴 요령으로 돈다. 평가 사용자가 아니면 {@code FORBIDDEN} 으로 거절한다.
     *
     * @param documentKey {@code <사이트>--<절>} 모양의 문서 열쇠
     * @return 만든 요령의 번호. 비밀값이 있으면 {@link Outcome#SECRET_REFUSED}, 같은 열쇠가 있으면 {@link Outcome#KEY_EXISTS} 이고 번호는 비거나 그 줄이다
     */
    @Transactional
    public KnowledgeResult prepareForEvaluation(CurrentUser user, String documentKey, String title, String content) {
        if (users.findById(user.id()).filter(AppUser::evaluation).isEmpty()) {
            // 되돌리기 기록 없이 만드는 길이라 사람 계정의 요령을 남기지 않는다
            throw new ApiException(ErrorCode.FORBIDDEN, "only evaluation users prepare task knowledge");
        }
        if (MemorySecrets.present(documentKey, title, content)) {
            return KnowledgeResult.of(Outcome.SECRET_REFUSED);
        }
        limit.lockWrites(user);
        Optional<Long> same = memories.findUserDocumentId(user.id(), TASK_KNOWLEDGE, documentKey);
        if (same.isPresent()) {
            return new KnowledgeResult(Outcome.KEY_EXISTS, same.get());
        }
        Memory created = Memory.remembered(user.id(), title, content, new MemoryPlacement(TASK_KNOWLEDGE, MemoryRetrieval.SEARCH), null, null,
            clock.instant()).asDocument(documentKey);
        return new KnowledgeResult(Outcome.CREATED, texts.insert(created).id());
    }


    /** 요청자의 개인 요령 가운데 그 문서 열쇠의 번호다. 상태(살아 있음, 보관, 지우기 대기)를 가리지 않는다. 평가 비우기가 준비한 요령을 열쇠로 찾는다. */
    public Optional<Long> personalDocumentId(CurrentUser user, String documentKey) {
        return memories.findUserDocumentId(user.id(), TASK_KNOWLEDGE, documentKey);
    }


    @Transactional
    public KnowledgeResult reviseFromExecution(CurrentUser user, KnowledgeWriteRequest request, int expectedRevision) {
        // 새 요령을 남기는 경로와 같은 순서로 주인부터 잠근다.
        limit.lockWrites(user);
        Memory item = lockPersonal(user, request.memoryId());
        requireRevision(item, expectedRevision);
        if (item.retrieval() == MemoryRetrieval.ARCHIVE) {
            throw notFound();
        }
        return updateFromExecution(user, item, request, item.retrieval());
    }


    private KnowledgeResult updateFromExecution(CurrentUser user, Memory item, KnowledgeWriteRequest request, MemoryRetrieval retrieval) {
        if (!item.readable()) {
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "an unreadable memory cannot be revised");
        }
        if (MemorySecrets.present(item.title(), request.content())) {
            return KnowledgeResult.of(Outcome.SECRET_REFUSED);
        }
        if (item.retrieval() == retrieval && item.content().equals(request.content())) {
            return new KnowledgeResult(Outcome.ALREADY_KNOWN, item.id());
        }
        int previousRevision = item.revision();
        entries.clearFailures(item.id(), previousRevision);
        revisions.reviseLockedDocument(user, item, request.content(), retrieval);
        item.provenance(item.provenance().with(request.provenance()));
        captures.save(MemoryCapture.of(item.id(), user.id(), request.conversationId(), request.executionId(),
            MemoryCaptureKind.UPDATED, previousRevision, null, request.externalRead()));
        return new KnowledgeResult(Outcome.UPDATED, item.id());
    }


    @Transactional
    public TaskKnowledgeUsage record(CurrentUser user, Set<String> readRefs, List<String> refs, boolean followed) {
        LocalDate today = LocalDate.now(clock.withZone(serviceTime.zone()));
        int changed = 0;
        Set<String> files = new HashSet<>();
        Set<String> updated = new HashSet<>();
        List<PlaybookReadRef> blocked = new ArrayList<>();
        for (String ref : refs.stream().distinct().sorted().toList()) {
            if (!readRefs.contains(ref)) {
                continue;
            }
            var match = PERSONAL_REF.matcher(ref);
            if (match.matches()) {
                changed += entries.record(user.id(), Long.parseLong(match.group(1)), Integer.parseInt(match.group(2)), followed, today);
            }
            var file = PlaybookReadRef.parse(ref).filter(PlaybookReadRef::isFile);
            if (file.isPresent()) {
                PlaybookReadRef reference = file.get();
                if (files.add(reference.versionTag())) {
                    int count = entries.recordPublic(reference.fileId(), Integer.parseInt(reference.version()), followed, today);
                    changed += count;
                    if (count > 0) {
                        updated.add(reference.versionTag());
                    }
                }
                if (!followed && !reference.isIndex() && updated.contains(reference.versionTag())) {
                    blocked.add(reference);
                }
            }
        }
        return new TaskKnowledgeUsage(changed, blocked);
    }


    @Transactional(readOnly = true)
    public Memory personal(CurrentUser user, Long id) {
        return requireOwn(user, memories.findById(id).orElseThrow(TaskKnowledge::notFound));
    }


    @Transactional(readOnly = true)
    public List<MemoryRevision> revisions(CurrentUser user, Long id) {
        requireOwn(user, memories.findById(id).orElseThrow(TaskKnowledge::notFound));
        return memoryService.revisionsOf(user, id);
    }


    @Transactional
    public Memory revise(CurrentUser user, Long id, int expectedRevision, String content) {
        Memory memory = lockPersonal(user, id);
        requireRevision(memory, expectedRevision);
        if (!content.equals(memory.content())) {
            entries.clearFailures(id, expectedRevision);
        }
        return memoryService.reviseDocument(user, memory, content);
    }


    @Transactional
    public void delete(CurrentUser user, Long id) {
        requireOwn(user, memories.findByIdForUpdate(id).orElseThrow(TaskKnowledge::notFound));
        memoryService.delete(user, id);
    }


    Memory lockPersonal(CurrentUser user, Long id) {
        return entries.lockPersonal(user.id(), id).orElseThrow(TaskKnowledge::notFound);
    }


    static void requireRevision(Memory memory, int expectedRevision) {
        if (memory.revision() != expectedRevision) {
            throw new ApiException(ErrorCode.MEMORY_REVISION_CONFLICT, "the document revision has changed");
        }
    }


    private static Memory requireOwn(CurrentUser user, Memory memory) {
        if (memory.scope() != MemoryScope.USER || !user.id().equals(memory.ownerUserId())
            || !TASK_KNOWLEDGE.equals(memory.collection()) || memory.entryType() != MemoryEntryType.DOCUMENT
            || memory.status() != MemoryStatus.ACCEPTED || memory.supersededByMemoryId() != null) {
            throw notFound();
        }
        return memory;
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.MEMORY_NOT_FOUND, "task knowledge not found");
    }
}
