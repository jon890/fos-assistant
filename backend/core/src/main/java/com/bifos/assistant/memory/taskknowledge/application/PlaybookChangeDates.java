package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFile;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 구매 품질에서 플러그인별 공용 파일 생성, 편집과 되돌리기 시각을 본다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PlaybookChangeDates {

    private final ServicePlaybooks playbooks;
    private final MemoryRevisionRepository revisions;
    private final TaskKnowledgeRepository entries;


    public Map<String, List<Instant>> since(Instant since) {
        Map<String, List<Long>> ids = new TreeMap<>();
        for (var site : playbooks.sites()) {
            String connector = site.playbook().connector();
            if (connector != null) {
                var files = ids.computeIfAbsent(connector, unused -> new ArrayList<>());
                site.files().values().stream().map(PlaybookFile::id).forEach(files::add);
            }
        }
        Map<String, List<Instant>> result = new TreeMap<>();
        ids.forEach((connector, files) -> {
            List<Instant> changes = Stream.concat(revisions.serviceChangesSince(files, since).stream(),
                entries.publicFilesCreatedSince(files, since).stream()).distinct().sorted().toList();
            if (!changes.isEmpty()) {
                result.put(connector, changes);
            }
        });
        return result;
    }


    /**
     * 브라우저 공통 요령을 넣거나 관리자가 바꾸거나 되돌린 시각이다. 배포 마이그레이션이 넣은 줄은 받아들인 사람이 없어 {@link #since} 의 생성 시각 쿼리가
     * 세지 않으므로 받아들인 사람과 상관없이 넣은 시각을 센다.
     */
    public List<Instant> commonSince(Instant since) {
        List<Long> files = playbooks.find(PlaybookFormat.COMMON).stream().flatMap(site -> site.files().values().stream())
            .map(PlaybookFile::id).toList();
        if (files.isEmpty()) {
            return List.of();
        }
        return Stream.concat(revisions.serviceChangesSince(files, since).stream(), entries.publicFilesAddedSince(files, since).stream())
            .distinct().sorted().toList();
    }
}
