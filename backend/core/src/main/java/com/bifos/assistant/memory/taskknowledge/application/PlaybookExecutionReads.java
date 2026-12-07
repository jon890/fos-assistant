package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookExecutionRead;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 실행이 당시에 읽은 공용 작업 지식 참조를 품질 판정에 맞게 해석한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PlaybookExecutionReads {

    private final TaskKnowledgeRepository entries;


    public List<PlaybookExecutionRead> resolve(List<String> refs) {
        return refs.stream().map(PlaybookReadRef::parse).flatMap(Optional::stream).map(ref -> {
            String site = ref.isFile() ? entries.publicFile(ref.fileId())
                .map(memory -> memory.documentKey()).filter(key -> PlaybookFormat.pathOf(key) != null)
                .map(PlaybookFormat::siteOf).orElse(null) : ref.site();
            return site == null ? null : new PlaybookExecutionRead(site, ref.section(), ref.versionTag(), ref.isIndex());
        }).filter(Objects::nonNull).toList();
    }


    public List<String> sections(List<String> refs) {
        return resolve(refs).stream().filter(read -> !read.index())
            .map(read -> "playbook:" + read.site() + "#" + read.section()).distinct().toList();
    }
}
