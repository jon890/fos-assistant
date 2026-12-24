package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.domain.TaskProposal;
import com.bifos.assistant.memory.domain.TaskProposal.Kind;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFileHistory;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskProposalAcceptance;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskProposalView;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 관리자가 검토한 파일과 제안의 버전을 확인하고 함께 저장한다. */
@Service
@RequiredArgsConstructor
public class TaskProposalReviews {
    private final TaskKnowledgeRepository entries;
    private final ServicePlaybookEdits edits;
    private final ServicePlaybooks playbooks;
    private final TransactionTemplate transactions;
    private final Clock clock;


    @Transactional(readOnly = true)
    public List<TaskProposalView> list(String site) {
        var loadedSites = new HashMap<String, Optional<PlaybookSite>>();
        return entries.openProposals().stream().filter(row -> site == null || site.equals(row.taskProposal().site()))
            .map(row -> view(row, key -> loadedSites.computeIfAbsent(key, playbooks::find)))
            .sorted(Comparator.comparing(TaskProposalView::site)
                .thenComparing(Comparator.comparingInt(TaskProposalView::proposerCount).reversed())
                .thenComparing(TaskProposalView::id))
            .toList();
    }


    public Optional<PlaybookFileHistory> accept(Long editor, Long id, TaskProposalAcceptance request) {
        try {
            return transactions.execute(status -> apply(editor, requireOpen(id, request.expectedProposalRevision()), request));
        } catch (DataIntegrityViolationException | ConcurrencyFailureException ex) {
            if (request.files() == null) {
                throw ex;
            }
            return transactions.execute(status -> {
                TaskProposal proposal = requireOpen(id, request.expectedProposalRevision()).taskProposal();
                return playbooks.find(proposal.site()).map(site -> edits.read(proposal.site(), TaskProposalWriter.pathFor(site.playbook(), proposal.section())))
                    .map(Optional::of).orElseThrow(() -> ex);
            });
        }
    }


    @Transactional
    public void reject(Long id, int expectedProposalRevision, String reason) {
        Memory row = requireOpen(id, expectedProposalRevision);
        if (PlaybookFormat.containsPrivateData(reason)) {
            throw invalid("버리는 까닭에 개인정보를 넣지 말아 주세요.");
        }
        row.updateTaskProposal(row.taskProposal().rejected(reason.strip()), MemoryStatus.REJECTED, "", clock.instant());
    }


    private Optional<PlaybookFileHistory> apply(Long editor, Memory row, TaskProposalAcceptance request) {
        TaskProposal target = row.taskProposal();
        if (target.kind() == Kind.BLOCKED) {
            if (!request.confirmationOnly()) {
                throw invalid("막힘 제안은 파일 편집 없이 확인해 주세요.");
            }
        } else {
            String path = currentPath(target, request.files() == null ? this::findSiteForEdit : playbooks::find);
            if (path == null) {
                if (request.files() == null || request.path() != null || request.expectedRevision() != null || request.content() != null) {
                    throw invalid("새 사이트의 파일 원문을 함께 보내 주세요.");
                }
                edits.create(editor, target.site(), request.files());
            } else {
                if (target.kind() == Kind.NEW_PLAYBOOK && request.files() != null) {
                    return Optional.of(edits.read(target.site(), path));
                }
                if (!Objects.equals(path, request.path()) || request.expectedRevision() == null || request.content() == null
                    || request.files() != null) {
                    throw invalid("제안이 가리키는 파일의 원문과 읽은 버전을 보내 주세요.");
                }
                var result = edits.save(editor, target.site(), path, request.expectedRevision(), request.content());
                if (result.conflict()) {
                    return Optional.of(result.history());
                }
            }
        }
        // 개인 정보가 섞였을 수 있는 원문은 비우고 이력에도 쓰지 않는다.
        row.updateTaskProposal(target, MemoryStatus.ACCEPTED, "", clock.instant());
        return Optional.empty();
    }


    private Optional<PlaybookSite> findSiteForEdit(String site) {
        // 편집이 공유하는 사이트 잠금 뒤에 파일을 처음 읽어 검증에도 최신 원문을 쓴다.
        String mainKey = PlaybookFormat.documentKey(site, PlaybookFormat.MAIN);
        return entries.lockPublicFile(mainKey).flatMap(main -> playbooks.find(site));
    }


    private TaskProposalView view(Memory row, Function<String, Optional<PlaybookSite>> findSite) {
        TaskProposal proposal = row.taskProposal();
        String path = currentPath(proposal, findSite);
        Kind kind = proposal.kind() == Kind.NEW_PLAYBOOK && path != null ? Kind.FIX : proposal.kind();
        return new TaskProposalView(row.id(), row.revision(), proposal.site(), kind.name(), path, proposal.section(),
            row.content(), proposal.proposers().size(), proposal.rejectedBefore(), proposal.rejectedReason(),
            proposal.route() && !TaskProposalBases.unchanged(proposal, findSite.apply(proposal.site())),
            proposal.includesHeard());
    }


    private String currentPath(TaskProposal proposal, Function<String, Optional<PlaybookSite>> findSite) {
        if (proposal.kind() != Kind.NEW_PLAYBOOK) {
            return proposal.filePath();
        }
        return findSite.apply(proposal.site()).map(site -> TaskProposalWriter.pathFor(site.playbook(), proposal.section())).orElse(null);
    }


    private Memory requireOpen(Long id, int revision) {
        Memory row = entries.lockProposal(id)
            .orElseThrow(() -> new ApiException(ErrorCode.MEMORY_NOT_FOUND, "공용 제안을 찾을 수 없어요."));
        if (row.status() != MemoryStatus.PROPOSED || row.revision() != revision) {
            throw new ApiException(ErrorCode.MEMORY_REVISION_CONFLICT, "제안이 바뀌었어요. 목록을 다시 읽어 주세요.");
        }
        return row;
    }


    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message);
    }
}
