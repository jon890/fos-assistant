package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFile;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.ExecutionContextSourceRepository;
import com.bifos.assistant.usage.execution.infra.projection.TaskKnowledgeReadRow;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 한 session 이 읽은 공용 작업 지식 가운데 그 뒤 버전이 바뀐 것을 실행 기록에서 찾는다(docs/features/memory/task-knowledge/design.md 의 「읽은 뒤 바뀐
 * 요령 알리기」).
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ChangedPlaybooks {
    /** 답이 남지 않은 실행이 새 버전을 읽었어도 다음 답이 그 글을 이어받는지 알 수 없다. */
    private static final Set<ExecutionStatus> UNSETTLED = Set.of(ExecutionStatus.CANCELLED, ExecutionStatus.FAILED);

    private final ExecutionContextSourceRepository recorded;
    private final TaskKnowledgeRepository entries;
    private final PlaybookRoutes routes;


    /** 새 버전을 다시 읽지 않은 사이트의 key 를 이름순으로 낸다. 지워진 사이트는 다시 읽을 글이 없어 뺀다. */
    public List<String> sitesReadInSession(Long conversationId, String sessionId) {
        List<TaskKnowledgeReadRow> rows = recorded.taskKnowledgeReadsInSession(conversationId, sessionId);
        Set<PlaybookReadRef> read = files(rows.stream());
        if (read.isEmpty()) {
            return List.of();
        }
        Set<PlaybookReadRef> settled = files(rows.stream().filter(row -> !UNSETTLED.contains(row.status())));
        Map<Long, List<PlaybookReadRef>> byFile = read.stream().collect(Collectors.groupingBy(PlaybookReadRef::fileId));
        Map<String, Set<PlaybookReadRef>> bySite = new TreeMap<>();
        byFile.forEach((fileId, refs) -> entries.publicFile(fileId).map(row -> PlaybookFormat.siteOf(row.documentKey()))
            .ifPresent(site -> bySite.computeIfAbsent(site, unused -> new HashSet<>()).addAll(refs)));
        return bySite.entrySet().stream()
            .filter(entry -> routes.visible(entry.getKey(), AgentExecution.LAST_CHOICE_INTAKE)
                .filter(site -> entry.getValue().stream().anyMatch(ref -> outdated(site, ref, settled))).isPresent())
            .map(Map.Entry::getKey).toList();
    }


    /**
     * 읽은 절이 지금도 있으면 그 절을, 절 목록과 공통 요령 전체, 없어진 절이면 그 파일의 아무 절이나 지금 버전으로 읽었는지 본다. 없어지거나 이름이 바뀐 절은 그
     * key 로 다시 읽을 수 없다.
     */
    private static boolean outdated(PlaybookSite site, PlaybookReadRef ref, Collection<PlaybookReadRef> settled) {
        Optional<PlaybookFile> holder = site.playbook().sections().stream().filter(section -> section.key().equals(ref.section()))
            .findFirst().map(Playbook.Section::file).map(site.files()::get);
        if (holder.isPresent()) {
            return settled.stream().noneMatch(item -> item.section().equals(ref.section()) && current(holder.get(), item));
        }
        return site.files().values().stream().filter(file -> file.id().equals(ref.fileId()))
            .anyMatch(file -> settled.stream().noneMatch(item -> current(file, item)));
    }


    private static boolean current(PlaybookFile file, PlaybookReadRef ref) {
        return file.id().equals(ref.fileId()) && file.revision() == Integer.parseInt(ref.version());
    }


    private static Set<PlaybookReadRef> files(Stream<TaskKnowledgeReadRow> rows) {
        return rows.map(TaskKnowledgeReadRow::ref).map(PlaybookReadRef::parse).flatMap(Optional::stream)
            .filter(PlaybookReadRef::isFile).collect(Collectors.toSet());
    }
}
