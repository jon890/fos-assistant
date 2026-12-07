package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.domain.TaskProposal;
import com.bifos.assistant.memory.domain.TaskProposal.Kind;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 소유권과 실행 기록으로 제안 대상을 정하고 개인정보 검사를 통과한 글만 저장한다. */
@Service
@RequiredArgsConstructor
public class TaskProposalWriter {
    private final TaskKnowledge knowledge;
    private final TaskKnowledgeTrail trail;
    private final ServicePlaybooks playbooks;
    private final TaskKnowledgeRepository entries;
    private final MemoryRepository memories;
    private final AppUserRepository users;
    private final TaskProposalPrivacy privacy;
    private final TaskProposalFingerprints fingerprints;
    private final TransactionTemplate transactions;
    private final Clock clock;


    public void submitPersonal(CurrentUser user, Long id) {
        Memory item = knowledge.personal(user, id);
        submit(user, TaskKnowledge.siteOf(item), TaskKnowledge.sectionOf(item), item.content());
    }


    public boolean submitFromExecution(CurrentUser user, Long root, String site, String section, String content) {
        if (site == null || !trail.visitedSites(root).contains(site)) {
            return false;
        }
        return submit(user, site, section, content);
    }


    public void recordBlocks(CurrentUser user, Long root, List<PlaybookReadRef> blocked) {
        if (blocked.isEmpty()) {
            return;
        }
        AppUser account = userForProposal(user);
        if (account == null) {
            return;
        }
        Set<String> visited = trail.visitedSites(root);
        for (PlaybookReadRef reference : blocked) {
            entries.publicFile(reference.fileId())
                .filter(file -> file.revision() == Integer.parseInt(reference.version()))
                .ifPresent(file -> {
                    String site = PlaybookFormat.siteOf(file.documentKey());
                    if (visited.contains(site) && PlaybookFormat.validSection(reference.section())) {
                        var proposal = new TaskProposal(Kind.BLOCKED, site, PlaybookFormat.pathOf(file.documentKey()),
                            reference.section(), List.of(), null, false);
                        store(account, proposal, "이 절을 따라 작업하다 막혔어요.", reference.versionTag());
                    }
                });
        }
    }


    private boolean submit(CurrentUser user, String site, String section, String content) {
        if (site == null || !PlaybookFormat.validSection(section) || content.isBlank() || content.length() > TaskKnowledge.CONTENT_MAX
            || content.codePoints().anyMatch(code -> Character.getType(code) == Character.FORMAT
                || Character.isISOControl(code) && code != '\n' && code != '\r' && code != '\t')) {
            throw new ApiException(ErrorCode.TASK_KNOWLEDGE_PROPOSAL_INVALID, "사이트와 절을 가진 요령만 공용으로 제안할 수 있어요.");
        }
        AppUser account = userForProposal(user);
        if (account == null) {
            return false;
        }
        if (privacy.containsPrivateData(account, section + "\n" + content)) {
            throw new ApiException(ErrorCode.TASK_KNOWLEDGE_PROPOSAL_PRIVATE, "개인정보가 들어 있어 공용 제안을 저장하지 않았어요.");
        }
        var playbook = playbooks.find(site);
        String path = playbook.map(current -> pathFor(current.playbook(), section)).orElse(null);
        var proposal = new TaskProposal(playbook.isPresent() ? Kind.FIX : Kind.NEW_PLAYBOOK, site, path, section, List.of(), null, false);
        store(account, proposal, content.strip(), null);
        return true;
    }


    static String pathFor(Playbook playbook, String section) {
        return playbook.sections().stream().filter(item -> section.equals(item.key())).map(Playbook.Section::file)
            .findFirst().orElse(PlaybookFormat.MAIN);
    }


    private AppUser userForProposal(CurrentUser user) {
        return users.findById(user.id()).filter(account -> !account.evaluation()).orElse(null);
    }


    private void store(AppUser user, TaskProposal proposal, String content, String blockedVersion) {
        String proposer = fingerprints.proposer(user.id());
        String key = fingerprints.proposal(proposal, content, blockedVersion);
        try {
            transactions.executeWithoutResult(status -> save(proposal, content, proposer, key));
        } catch (DataIntegrityViolationException ex) {
            // 첫 제안 두 건이 동시에 도착하면 유일 키로 판정하고, 이긴 줄을 새 트랜잭션에서 잠근다.
            transactions.executeWithoutResult(status -> {
                Memory existing = entries.proposalId(key).flatMap(entries::lockProposal).orElseThrow(() -> ex);
                addProposer(existing, proposer, content);
            });
        }
    }


    private void save(TaskProposal proposal, String content, String proposer, String key) {
        var existing = entries.proposalId(key).flatMap(entries::lockProposal);
        if (existing.isPresent()) {
            addProposer(existing.get(), proposer, content);
        } else {
            memories.save(Memory.proposedForService(proposal.withProposer(proposer), content, key, clock.instant()));
        }
    }


    private void addProposer(Memory existing, String proposer, String content) {
        if (existing.status() != MemoryStatus.ACCEPTED) {
            existing.updateTaskProposal(existing.taskProposal().withProposer(proposer), MemoryStatus.PROPOSED, content, clock.instant());
        }
    }
}
