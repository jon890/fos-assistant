package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.application.MemoryCaptureLimit;
import com.bifos.assistant.memory.domain.TaskProposal;
import com.bifos.assistant.memory.domain.TaskProposal.Kind;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalSubmission;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalSubmission.Outcome;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.memory.taskknowledge.infra.OpenProposal;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** 소유권과 실행 기록으로 제안 대상을 정하고 개인정보 검사를 통과한 글만 저장한다. */
@Service
@RequiredArgsConstructor
public class TaskProposalWriter {
    private final TaskKnowledgeTrail trail;
    private final ServicePlaybooks playbooks;
    private final TaskKnowledgeRepository entries;
    private final MemoryRepository memories;
    private final AppUserRepository users;
    private final TaskProposalPrivacy privacy;
    private final TaskProposalFingerprints fingerprints;
    private final TaskProposalBases bases;
    private final MemoryCaptureLimit limit;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 비서가 낸 고침이나 새 사이트 제안을 저장한다.
     *
     * @param root 실행 트리의 루트. 그 사이트에서 일했는지와 무엇을 읽었는지를 여기서 본다
     * @param spoken 사람이 직접 묻고 바깥 글을 읽지 않은 대화의 실행인가. 부르는 쪽이 실행 기록으로 판정한다. 브라우저 공통 요령에는 쓰지 않는다
     */
    public ProposalSubmission submitFromExecution(CurrentUser user, Long root, String site, String section, String content, boolean spoken) {
        boolean visited = trail.visitedSites(root).contains(site);
        if (!visited && (!spoken || PlaybookFormat.common(site))) {
            return ProposalSubmission.of(Outcome.NOT_ALLOWED);
        }
        requireValid(section, content);
        AppUser account = userForProposal(user);
        if (account == null) {
            return ProposalSubmission.of(Outcome.EVALUATION);
        }
        if (privacy.containsPrivateData(account, section + "\n" + content)) {
            throw new ApiException(ErrorCode.TASK_KNOWLEDGE_PROPOSAL_PRIVATE, "개인정보가 들어 있어 공용 제안을 저장하지 않았어요.");
        }
        var playbook = playbooks.find(site);
        Set<String> readRefs = trail.readsOf(root);
        String path = playbook.map(current -> pathFor(current.playbook(), section)).orElse(null);
        var proposal = new TaskProposal(playbook.isPresent() ? Kind.FIX : Kind.NEW_PLAYBOOK, site, path, section, List.of(), null, false,
            bases.of(readRefs, site, section, playbook), !visited);
        return store(user, proposal, content.strip(), null, playbook, readRefs);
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
                            reference.section(), List.of(), null, false, null, false);
                        store(user, proposal, "이 절을 따라 작업하다 막혔어요.", reference.versionTag(), Optional.empty(), Set.of());
                    }
                });
        }
    }


    private static void requireValid(String section, String content) {
        if (!PlaybookFormat.validSection(section) || content.isBlank() || content.length() > TaskKnowledge.CONTENT_MAX
            || content.codePoints().anyMatch(code -> Character.getType(code) == Character.FORMAT
                || Character.isISOControl(code) && code != '\n' && code != '\r' && code != '\t')) {
            throw new ApiException(ErrorCode.TASK_KNOWLEDGE_PROPOSAL_INVALID, "공용 제안의 절이나 글의 형식이 맞지 않아 저장하지 않았어요.");
        }
    }


    static String pathFor(Playbook playbook, String section) {
        return playbook.sections().stream().filter(item -> section.equals(item.key())).map(Playbook.Section::file)
            .findFirst().orElse(PlaybookFormat.MAIN);
    }


    private AppUser userForProposal(CurrentUser user) {
        return users.findById(user.id()).filter(account -> !account.evaluation()).orElse(null);
    }


    private ProposalSubmission store(CurrentUser user, TaskProposal proposal, String content, String blockedVersion,
        Optional<PlaybookSite> now, Set<String> readRefs) {
        String proposer = fingerprints.proposer(user.id());
        String key = fingerprints.proposal(proposal, content, blockedVersion);
        String currentBase = TaskProposalBases.current(now, proposal.section());
        TransactionCallback<ProposalSubmission> save = status -> {
            // 같은 사람이 같은 절의 다른 글을 동시에 내도 열린 제안은 하나만 남는다.
            limit.lockWrites(user);
            return save(proposal.withProposer(proposer), content, proposer, key, currentBase, now, readRefs);
        };
        try {
            return transactions.execute(save);
        } catch (DataIntegrityViolationException ex) {
            // 첫 제안 두 건이 동시에 도착하면 유일 키로 판정하고, 이긴 줄을 새 트랜잭션에서 잠근다.
            return transactions.execute(save);
        }
    }


    private ProposalSubmission save(TaskProposal proposal, String content, String proposer, String key, String currentBase,
        Optional<PlaybookSite> now, Set<String> readRefs) {
        Long same = entries.proposalId(key).orElse(null);
        List<Long> previous = !proposal.route() ? List.of() : entries.openProposalTargets().stream()
            .filter(row -> !row.getId().equals(same) && ownRoute(row.getTaskProposal(), proposal, proposer)).map(OpenProposal::getId).toList();
        // 두 사람이 서로의 줄을 다른 순서로 잠그지 않게 번호 순으로 잠근다.
        Map<Long, Memory> locked = new HashMap<>();
        Stream.concat(previous.stream(), Stream.ofNullable(same)).sorted()
            .forEach(id -> entries.lockProposal(id).ifPresent(row -> locked.put(id, row)));
        Memory existing = same == null ? null : locked.get(same);
        if (existing != null && existing.status() == MemoryStatus.ACCEPTED
            && (!proposal.route() || !Objects.equals(existing.taskProposal().baseSection(), currentBase))) {
            // 반영하기 전에 읽은 실행이 늦게 낸 같은 글이다. 관리자가 되돌려 바탕 절이 돌아왔을 때만 다시 연다.
            return ProposalSubmission.of(Outcome.ALREADY_ACCEPTED);
        }
        List<Memory> replaced = previous.stream().map(locked::get).filter(Objects::nonNull)
            .filter(row -> row.status() == MemoryStatus.PROPOSED && ownRoute(row.taskProposal(), proposal, proposer)).toList();
        for (Memory row : replaced) {
            // 읽을 수 있는 옛 제안을 안 읽고 새로 내면 거기에만 있던 길이 사라진다.
            if (OwnTaskProposals.usable(row.taskProposal(), now) && !readRefs.contains("proposal:" + row.id() + "@r" + row.revision())) {
                return new ProposalSubmission(Outcome.READ_FIRST, OwnTaskProposals.pending(row));
            }
        }
        if (existing == null) {
            memories.saveAndFlush(Memory.proposedForService(proposal, content, key, clock.instant()));
        } else {
            join(existing, proposal, content, proposer, currentBase);
        }
        replaced.forEach(row -> OwnTaskProposals.leave(row, proposer, clock));
        return ProposalSubmission.of(Outcome.STORED);
    }


    private static boolean ownRoute(TaskProposal row, TaskProposal proposal, String proposer) {
        return row.route() && row.site().equals(proposal.site()) && row.section().equals(proposal.section()) && row.proposers().contains(proposer);
    }


    private void join(Memory existing, TaskProposal proposal, String content, String proposer, String currentBase) {
        TaskProposal before = existing.taskProposal();
        boolean reopened = existing.status() != MemoryStatus.PROPOSED;
        TaskProposal next = before.withProposer(proposer);
        // 열린 제안의 바탕은 지금 절을 보고 낸 글일 때만 새로 적는다. 늦게 온 옛 바탕이 살아 있는 제안을 가리지 않게 한다.
        if (proposal.route() && (reopened || Objects.equals(proposal.baseSection(), currentBase))) {
            next = next.withBase(proposal.baseSection());
        }
        // 한 사람이라도 사이트에서 읽어 낸 글이면 사용자의 말로 보지 않는다.
        next = next.withHeard(proposal.heard() && (before.heard() || before.proposers().isEmpty()));
        existing.updateTaskProposal(next, MemoryStatus.PROPOSED, content, clock.instant());
    }
}
