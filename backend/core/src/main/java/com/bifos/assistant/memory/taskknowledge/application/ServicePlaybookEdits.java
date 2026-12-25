package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.entity.MemoryRevisionId;
import com.bifos.assistant.memory.domain.type.MemoryChangeType;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.infra.MemoryRevisionRepository;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookEditResult;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFileHistory;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookRevision;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사이트 단위로 검증하고 공용 파일과 이력을 같은 트랜잭션에서 저장한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ServicePlaybookEdits {

    public static final int CONTENT_MAX = 65536;

    private final TaskKnowledgeRepository entries;
    private final ServicePlaybooks playbooks;
    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final AppUserRepository users;
    private final Clock clock;


    public PlaybookFileHistory read(String site, String path) {
        var file = entries.publicFilesWithKeys(List.of(fileKey(site, path))).stream().findFirst()
            .orElseThrow(ServicePlaybookEdits::notFound);
        return history(file, path);
    }


    @Transactional
    public PlaybookEditResult save(Long editor, String site, String path, int expectedRevision, String content) {
        return edit(editor, site, path, expectedRevision, file -> content);
    }


    @Transactional
    public PlaybookEditResult restore(Long editor, String site, String path, int expectedRevision, int restoreRevision) {
        return edit(editor, site, path, expectedRevision, file -> revisions.findById(new MemoryRevisionId(file.id(), restoreRevision))
            .filter(revision -> revision.scope() == MemoryScope.SERVICE && !revision.blanked())
            .map(MemoryRevision::content).orElseThrow(ServicePlaybookEdits::notFound));
    }


    @Transactional
    public void createDirectly(Long editor, String site, Map<String, String> contents) {
        Playbook draft = validateNewSite(site, contents);
        // 실행 때와 같은 규칙으로 기존 사이트가 맡은 하위 도메인까지 확인한다.
        var existing = playbooks.all();
        var keys = existing.stream().map(Playbook::site).collect(Collectors.toSet());
        if (keys.contains(site) || draft.domains().stream()
            .anyMatch(domain -> PlaybookFormat.siteKey(domain, existing).filter(keys::contains).isPresent())) {
            throw new ApiException(ErrorCode.MEMORY_REVISION_CONFLICT, "이미 등록된 사이트입니다. 현재 파일을 다시 읽어 주세요.");
        }
        try {
            insert(editor, site, contents);
        } catch (DataIntegrityViolationException | ConcurrencyFailureException ex) {
            // 제안 수락은 같은 충돌 때 현재 파일을 돌려주므로 직접 등록만 여기서 처리한다.
            throw new ApiException(ErrorCode.MEMORY_REVISION_CONFLICT, "등록 요청이 충돌했습니다. 현재 사이트를 다시 확인해 주세요.");
        }
    }


    @Transactional
    public void create(Long editor, String site, Map<String, String> contents) {
        validateNewSite(site, contents);
        insert(editor, site, contents);
    }


    /** 확인한 파일과 버전이 지금과 모두 같을 때만 사이트를 지운다. 파일 하나만 빠지면 사이트를 읽을 수 없어 한 번에 지우고, 마지막 원문은 이력에 남긴다. */
    @Transactional
    public void delete(Long editor, String site, Map<String, Integer> expectedRevisions) {
        if (PlaybookFormat.common(site)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "브라우저 공통 요령은 지울 수 없습니다.");
        }
        // 편집과 같은 순서로 잠근다. main 을 먼저 잠가 같은 사이트의 저장과 겹치지 않게 한다.
        Memory main = entries.lockPublicFile(fileKey(site, PlaybookFormat.MAIN)).orElseThrow(ServicePlaybookEdits::notFound);
        Map<String, Memory> files = new LinkedHashMap<>();
        PlaybookFormat.FILES.forEach(path -> entries.lockPublicFile(fileKey(site, path)).ifPresent(file -> files.put(path, file)));
        var actual = files.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().revision()));
        if (!actual.equals(expectedRevisions)) {
            throw new ApiException(ErrorCode.MEMORY_REVISION_CONFLICT, "확인한 뒤 파일이 바뀌었습니다. 현재 파일을 다시 확인해 주세요.");
        }
        // 지금 형식 규칙에 맞지 않는 옛 원문도 지울 수 있게 표시만 읽는다.
        if (PlaybookFormat.marksLoginValuesNever(main.content())) {
            // 지우면 이 표시도 사라져 다음 로그인부터 값이 저장될 수 있다.
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "로그인 값을 저장하지 않기로 정한 사이트라 지울 수 없습니다. 지우면 그 보호도 사라집니다.");
        }
        Instant now = clock.instant();
        revisions.saveAll(files.values().stream().map(file -> MemoryRevision.of(file, MemoryChangeType.DELETED, editor, null, now)).toList());
        memories.deleteAll(files.values());
    }


    private static Playbook validateNewSite(String site, Map<String, String> contents) {
        if (PlaybookFormat.common(site)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "브라우저 공통 요령은 사이트로 만들 수 없습니다.");
        }
        Playbook playbook = validateSite(site, contents);
        if (playbook.domains().stream().noneMatch(host -> PlaybookFormat.siteKey(host, List.of()).filter(site::equals).isPresent())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "사이트에 해당하는 등록 도메인을 PLAYBOOK.md에 넣어 주세요.");
        }
        return playbook;
    }


    private void insert(Long editor, String site, Map<String, String> contents) {
        Instant now = clock.instant();
        var files = PlaybookFormat.FILES.stream().map(path -> Memory.accepted(MemoryScope.SERVICE, null, null, path,
            contents.get(path), new MemoryPlacement(MemoryCollection.TASK_KNOWLEDGE, MemoryRetrieval.SEARCH), editor, now)
            .asDocument(fileKey(site, path)).continuingFrom(revisions.lastDeletedServiceRevision(fileKey(site, path)))).toList();
        // 같은 사이트를 동시에 만들면 파일 key 의 유일 제약이 전체 트랜잭션을 되돌린다.
        memories.saveAllAndFlush(files);
    }


    private PlaybookEditResult edit(Long editor, String site, String path, int expectedRevision, Function<Memory, String> newContent) {
        String key = fileKey(site, path);
        Memory main = entries.lockPublicFile(fileKey(site, PlaybookFormat.MAIN)).orElseThrow(ServicePlaybookEdits::notFound);
        Memory file = PlaybookFormat.MAIN.equals(path) ? main : entries.lockPublicFile(key).orElseThrow(ServicePlaybookEdits::notFound);
        if (file.revision() != expectedRevision) {
            return new PlaybookEditResult(history(file, path), true);
        }

        String content = newContent.apply(file);
        validate(site, path, content);
        Instant now = clock.instant();
        revisions.save(MemoryRevision.of(file, MemoryChangeType.UPDATED, editor, null, now));
        entries.clearFailures(file.id(), expectedRevision);
        entries.clearCommonOverlap(file.id());
        file.revise(file.title(), content, "", null, file.retrieval(), null, now);
        return new PlaybookEditResult(history(file, path), false);
    }


    private void validate(String site, String path, String content) {
        List<String> keys = PlaybookFormat.FILES.stream().map(candidate -> fileKey(site, candidate)).toList();
        Map<String, String> actual = new LinkedHashMap<>();
        entries.publicFilesWithKeys(keys).forEach(row -> actual.put(PlaybookFormat.pathOf(row.documentKey()), row.content()));
        actual.put(path, content);
        validateSite(site, actual);
    }


    private static Playbook validateSite(String site, Map<String, String> contents) {
        if (contents.values().stream().anyMatch(content -> content == null || content.isBlank() || content.length() > CONTENT_MAX)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "파일 원문이 비었거나 글자 수 한도를 넘었습니다.");
        }
        try {
            Playbook playbook = PlaybookFormat.parse(site, contents);
            contents.forEach((path, content) -> PlaybookFormat.validateContent(site + "/" + path, content));
            return playbook;
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, e.getMessage());
        }
    }


    private PlaybookFileHistory history(Memory file, String path) {
        List<MemoryRevision> history = revisions.findByIdMemoryIdOrderByIdRevisionAsc(file.id()).stream()
            .filter(row -> row.scope() == MemoryScope.SERVICE && !row.blanked()).toList();
        var authorIds = history.stream().map(MemoryRevision::changedByUserId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> authors = users.findAllById(authorIds).stream()
            .collect(Collectors.toMap(AppUser::id, AppUser::displayName));
        List<PlaybookRevision> views = history.stream()
            .map(row -> new PlaybookRevision(row.id().revision(), row.content(), row.changedAt(), authors.get(row.changedByUserId()),
                row.changedByUserId() == null))
            .sorted(Comparator.comparingInt(PlaybookRevision::revision).reversed()).toList();
        return new PlaybookFileHistory(ServicePlaybooks.file(file, path), views);
    }


    static String fileKey(String site, String path) {
        try {
            return PlaybookFormat.documentKey(site, path);
        } catch (IllegalArgumentException e) {
            throw notFound();
        }
    }


    static ApiException notFound() {
        return new ApiException(ErrorCode.MEMORY_NOT_FOUND, "공용 작업 지식 파일이나 버전을 찾을 수 없습니다.");
    }
}
