package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.domain.TaskProposal;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.entity.MemoryRevisionId;
import com.bifos.assistant.memory.infra.MemoryRevisionRepository;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.shared.util.Sha256;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 제안의 바탕이 된 공용 절을 본문의 지문으로 가린다. 같은 파일의 다른 절을 고쳐도 지문은 그대로다. */
@Component
@RequiredArgsConstructor
class TaskProposalBases {
    private final TaskKnowledgeRepository entries;
    private final MemoryRevisionRepository revisions;


    /** 지금 공용 절 본문의 지문이다. 사이트나 절이 없으면 null 이다. */
    static String current(Optional<PlaybookSite> site, String section) {
        return site.flatMap(found -> found.playbook().sections().stream().filter(item -> item.key().equals(section)).findFirst())
            .map(Playbook.Section::body).map(Sha256::hex).orElse(null);
    }


    static boolean unchanged(TaskProposal proposal, Optional<PlaybookSite> site) {
        return Objects.equals(proposal.baseSection(), current(site, proposal.section()));
    }


    /**
     * 같은 실행 트리가 마지막으로 읽은 버전의 절에서 지문을 낸다. 읽은 기록이 없으면 지금 본문을 쓴다. 읽는 사이 관리자가 고친 절에 옛 제안이 붙지 않게 하려는
     * 것이다.
     */
    String of(Set<String> readRefs, String site, String section, Optional<PlaybookSite> now) {
        String wanted = PlaybookFormat.common(site) ? PlaybookFormat.ALL : section;
        return readRefs.stream().map(PlaybookReadRef::parse).flatMap(Optional::stream)
            .filter(PlaybookReadRef::isFile).filter(ref -> wanted.equals(ref.section()))
            .sorted(Comparator.comparingInt((PlaybookReadRef ref) -> Integer.parseInt(ref.version())).reversed())
            .map(ref -> read(ref, site, section)).flatMap(Optional::stream).findFirst()
            .orElseGet(() -> current(now, section));
    }


    private Optional<String> read(PlaybookReadRef ref, String site, String section) {
        Memory file = entries.publicFile(ref.fileId()).filter(row -> site.equals(PlaybookFormat.siteOf(row.documentKey()))).orElse(null);
        if (file == null) {
            return Optional.empty();
        }
        int version = Integer.parseInt(ref.version());
        Optional<String> content = file.revision() == version ? Optional.of(file.content())
            : revisions.findById(new MemoryRevisionId(file.id(), version)).map(MemoryRevision::content);
        return content.flatMap(source -> PlaybookFormat.sectionBody(site, PlaybookFormat.pathOf(file.documentKey()), source, section)).map(Sha256::hex);
    }
}
