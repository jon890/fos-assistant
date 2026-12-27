package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.application.MemoryCaptureLimit;
import com.bifos.assistant.memory.domain.TaskProposal;
import com.bifos.assistant.memory.domain.TaskProposal.Kind;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalRequest;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalSubmission;
import com.bifos.assistant.memory.taskknowledge.application.dto.SectionRead;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.memory.taskknowledge.infra.ProposalTarget;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** 소유권과 실행 기록으로 제안 대상을 정하고 개인정보 검사를 통과한 글만 저장한다. */
@Service
@RequiredArgsConstructor
public class TaskProposalWriter {
    /** 막힌 화면과 까닭을 적는 한 문장의 상한이다. */
    public static final int BLOCK_REASON_MAX = 200;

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


    /** 비서가 낸 고침이나 새 사이트 제안을 저장한다. */
    public ProposalSubmission submitFromExecution(CurrentUser user, ProposalRequest request) {
        String site = request.site();
        String section = request.section();
        String content = request.content();
        boolean visited = trail.visitedSites(request.root()).contains(site);
        if (!visited && (!request.spoken() || PlaybookFormat.common(site))) {
            return ProposalSubmission.NOT_ALLOWED;
        }
        requireValid(section, content);
        AppUser account = userForProposal(user);
        if (account == null) {
            return ProposalSubmission.EVALUATION;
        }
        if (privacy.containsPrivateData(account, section + "\n" + content)) {
            throw new ApiException(ErrorCode.TASK_KNOWLEDGE_PROPOSAL_PRIVATE, "개인정보가 들어 있어 공용 제안을 저장하지 않았어요.");
        }
        var playbook = playbooks.find(site);
        String path = playbook.map(current -> pathFor(current.playbook(), section)).orElse(null);
        var proposal = TaskProposal.of(playbook.isPresent() ? Kind.FIX : Kind.NEW_PLAYBOOK, site, path, section, !visited)
            // 사이트에 가지 않은 실행은 비서가 확인했다고 해도 확인한 것이 아니다.
            .withHeard(!visited, !visited || request.unverified());
        Set<String> reads = trail.readsOf(request.root());
        Set<String> seen = new HashSet<>(reads);
        if (request.conversationId() != null) {
            seen.addAll(trail.allReadsInConversation(request.conversationId(), request.readsSince()));
        }
        return store(user, proposal, content.strip(), null, new Reads(reads, OwnTaskProposals.ids(seen)));
    }


    /** 막힌 까닭을 관리자에게 보일 수 있는 글인지 본다. 제안과 같은 개인정보 검사를 거친다. */
    public void requireBlockReason(CurrentUser user, String reason) {
        if (!validText(reason, BLOCK_REASON_MAX)) {
            throw new ApiException(ErrorCode.TASK_KNOWLEDGE_PROPOSAL_INVALID, "막힌 화면과 까닭이 비었거나 형식이 맞지 않아 저장하지 않았어요.");
        }
        AppUser account = userForProposal(user);
        if (account != null && privacy.containsPrivateData(account, reason)) {
            throw new ApiException(ErrorCode.TASK_KNOWLEDGE_PROPOSAL_PRIVATE, "개인정보가 들어 있어 막힌 까닭을 저장하지 않았어요.");
        }
    }


    /**
     * 이 실행이 직접 다룬 사이트의 공용 절이 막혔다고 관리자에게 남긴다. 같은 버전의 같은 절에서 막힌 것은 한 줄로 묶고 처음 온 까닭을 둔다. 관리자가 확인한 뒤
     * 다른 까닭으로 또 막히면 그 까닭으로 다시 연다.
     *
     * @param reason 막힌 화면과 까닭. 부르는 쪽이 {@link #requireBlockReason} 을 먼저 거친다
     */
    public void recordBlocks(CurrentUser user, Long root, List<PlaybookReadRef> blocked, String reason) {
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
                        var proposal = TaskProposal.of(Kind.BLOCKED, site, PlaybookFormat.pathOf(file.documentKey()), reference.section(), false)
                            .withBlockReason(fingerprints.blockReason(reason));
                        store(user, proposal, reason.strip(), reference.versionTag(), Reads.NONE);
                    }
                });
        }
    }


    private static void requireValid(String section, String content) {
        if (!PlaybookFormat.validSection(section) || !validText(content, TaskKnowledge.CONTENT_MAX)) {
            throw new ApiException(ErrorCode.TASK_KNOWLEDGE_PROPOSAL_INVALID, "공용 제안의 절이나 글의 형식이 맞지 않아 저장하지 않았어요.");
        }
    }


    private static boolean validText(String content, int max) {
        return !content.isBlank() && content.length() <= max
            && content.codePoints().noneMatch(code -> Character.getType(code) == Character.FORMAT
                || Character.isISOControl(code) && code != '\n' && code != '\r' && code != '\t');
    }


    static String pathFor(Playbook playbook, String section) {
        return playbook.sections().stream().filter(item -> section.equals(item.key())).map(Playbook.Section::file)
            .findFirst().orElse(PlaybookFormat.MAIN);
    }


    private AppUser userForProposal(CurrentUser user) {
        return users.findById(user.id()).filter(account -> !account.evaluation()).orElse(null);
    }


    private ProposalSubmission store(CurrentUser user, TaskProposal proposal, String content, String blockedVersion, Reads reads) {
        String proposer = fingerprints.proposer(user.id());
        String key = fingerprints.proposal(proposal, content, blockedVersion);
        // 줄을 잠그고 읽은 공용 절이 잠그기 전의 원문으로 보이지 않게 한다. 관리자의 반영은 제안과 파일을 함께 커밋한다.
        var transaction = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        TransactionCallback<ProposalSubmission> save = status -> {
            // 같은 사람이 같은 절의 다른 글을 동시에 내도 열린 제안은 하나만 남는다.
            limit.lockWrites(user);
            return save(proposal.withProposer(proposer), content, proposer, key, reads);
        };
        try {
            return transaction.execute(save);
        } catch (DataIntegrityViolationException ex) {
            // 첫 제안 두 건이 동시에 도착하면 유일 키로 판정하고, 이긴 줄을 새 트랜잭션에서 잠근다.
            return transaction.execute(save);
        }
    }


    private ProposalSubmission save(TaskProposal proposal, String content, String proposer, String key, Reads reads) {
        Long same = entries.proposalId(key).orElse(null);
        List<Long> previous = !proposal.route() ? List.of() : entries.openProposalTargets().stream()
            .filter(row -> !row.getId().equals(same) && ownRoute(row.getTaskProposal(), proposal, proposer)).map(ProposalTarget::getId).toList();
        // 두 사람이 서로의 줄을 다른 순서로 잠그지 않게 번호 순으로 잠근다.
        Map<Long, Memory> locked = new HashMap<>();
        Stream.concat(previous.stream(), Stream.ofNullable(same)).sorted()
            .forEach(id -> entries.lockProposal(id).ifPresent(row -> locked.put(id, row)));
        Memory existing = same == null ? null : locked.get(same);
        Optional<PlaybookSite> now = proposal.route() ? playbooks.find(proposal.site()) : Optional.empty();
        String current = TaskProposalBases.current(now, proposal.section());
        Optional<SectionRead> read = proposal.route() ? bases.lastRead(reads.tree(), proposal.site(), proposal.section(), current) : Optional.empty();
        boolean readCurrent = read.filter(seen -> Objects.equals(seen.base(), current)).isPresent();
        // 고침은 지금 절을 읽고도 같은 길을 찾았을 때만, 막힘은 관리자가 확인한 것과 까닭이 다를 때만 다시 연다.
        if (existing != null && existing.status() == MemoryStatus.ACCEPTED
            && !(proposal.route() ? readCurrent : !Objects.equals(existing.taskProposal().blockReason(), proposal.blockReason()))) {
            return ProposalSubmission.ALREADY_ACCEPTED;
        }
        List<Memory> replaced = previous.stream().map(locked::get).filter(Objects::nonNull)
            .filter(row -> row.status() == MemoryStatus.PROPOSED && ownRoute(row.taskProposal(), proposal, proposer)).toList();
        for (Memory row : replaced) {
            // 읽을 수 있는 옛 제안을 안 읽고 새로 내면 거기에만 있던 길이 사라진다.
            if (OwnTaskProposals.usable(row.taskProposal(), now, proposer) && !reads.tree().contains("proposal:" + row.id() + "@r" + row.revision())) {
                return ProposalSubmission.READ_FIRST;
            }
        }
        // 확인하지 않은 내용이 든 제안을 읽었거나 대신한 글에는 그 내용이 옮겨 적혔을 수 있다. 읽은 제안이 막힘으로 닫혔어도 표시를 잇는다.
        boolean carried = replaced.stream().anyMatch(row -> row.taskProposal().includesHeard()) || readUnverified(reads, proposal);
        TaskProposal next = proposal.withHeard(proposal.heard(), proposal.includesHeard() || carried);
        TaskProposal stored;
        if (existing == null) {
            stored = next.withBase(read.isPresent() ? read.get().base() : current);
            memories.saveAndFlush(Memory.proposedForService(stored, content, key, clock.instant()));
        } else {
            join(existing, next, content, proposer, readCurrent ? current : existing.taskProposal().baseSection());
            stored = existing.taskProposal();
        }
        replaced.forEach(row -> OwnTaskProposals.leave(row, proposer, clock));
        return OwnTaskProposals.usable(stored, now, proposer) ? ProposalSubmission.STORED : ProposalSubmission.STORED_NOT_RETURNED;
    }


    /** 그 대화가 같은 절의 확인하지 않은 내용이 든 제안을 읽었는가. 읽은 뒤 줄이 닫혔는지는 보지 않는다. */
    private boolean readUnverified(Reads reads, TaskProposal proposal) {
        return !reads.proposals().isEmpty() && entries.proposalTargets(reads.proposals()).stream().map(ProposalTarget::getTaskProposal)
            .anyMatch(row -> row.route() && row.includesHeard() && row.site().equals(proposal.site()) && row.section().equals(proposal.section()));
    }


    private static boolean ownRoute(TaskProposal row, TaskProposal proposal, String proposer) {
        return row.route() && row.site().equals(proposal.site()) && row.section().equals(proposal.section()) && row.proposers().contains(proposer);
    }


    /** 이 실행이 지금 절을 읽지 않았으면 부르는 쪽이 줄에 있던 바탕을 준다. 읽지 않고 낸 옛 글이 새 절에서 찾은 길로 보이지 않게 한다. */
    private void join(Memory existing, TaskProposal proposal, String content, String proposer, String base) {
        TaskProposal before = existing.taskProposal();
        // 한 번이라도 사이트에서 일한 실행이 낸 글이면 뒤에 사용자가 같은 말을 해도 사용자의 말로만 보지 않는다.
        // 거꾸로 한 번이라도 들은 글이면 관리자에게 보일 표시는 남긴다.
        TaskProposal next = before.withProposer(proposer).withBase(base).withHeard(before.heard() && proposal.heard(),
            before.includesHeard() || proposal.includesHeard());
        if (existing.status() != MemoryStatus.PROPOSED) {
            // 열린 줄은 처음 온 까닭을 두고, 다시 여는 줄만 새 까닭을 담는다.
            next = next.withBlockReason(proposal.blockReason());
        }
        existing.updateTaskProposal(next, MemoryStatus.PROPOSED, content, clock.instant());
    }


    /**
     * @param tree 같은 실행 트리가 읽은 참조
     * @param proposals 같은 대화가 {@link ProposalRequest#readsSince} 뒤에 읽은 제안의 번호. 앞 답에서 읽은 것도 있다
     */
    private record Reads(Set<String> tree, Set<Long> proposals) {
        private static final Reads NONE = new Reads(Set.of(), Set.of());
    }
}
