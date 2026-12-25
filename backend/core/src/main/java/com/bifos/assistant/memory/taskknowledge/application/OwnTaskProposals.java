package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.domain.TaskProposal;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.taskknowledge.application.dto.OwnProposalView;
import com.bifos.assistant.memory.taskknowledge.application.dto.PendingProposal;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 요청자가 낸 검토 전 제안만 찾고 거둔다. 제안 줄에 사용자 번호가 없으므로 요청자의 지문을 다시 내어 대조한다
 * ({@code docs/features/memory/task-knowledge/design.md} 의 "검토 전 제안을 찾은 사람에게 주기").
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class OwnTaskProposals {
    private static final Pattern REF = Pattern.compile("proposal:([1-9][0-9]{0,18})@r([1-9][0-9]{0,8})");

    private final TaskKnowledgeRepository entries;
    private final TaskProposalFingerprints fingerprints;
    private final ServicePlaybooks playbooks;
    private final Clock clock;
    private final ServiceTimeProperties serviceTime;


    /** 요청자가 낸 열린 제안의 사이트다. 공용 원문이 없는 사이트를 key 로 다시 찾을 때 쓴다. */
    public List<String> sites(CurrentUser user) {
        return open(user.id(), null).stream().map(row -> row.taskProposal().site()).distinct().sorted().toList();
    }


    /**
     * 지금 실행에 줄 수 있는 제안을 절마다 하나씩 낸다. 버린 적이 있거나, 요청자가 막혔거나, 바탕 절이 바뀐 제안은 주지 않는다.
     *
     * @param now 지금 공용 원문. 없으면 비어 있다
     */
    public List<PendingProposal> usable(CurrentUser user, String site, Optional<PlaybookSite> now) {
        List<Memory> rows = open(user.id(), site);
        if (rows.isEmpty()) {
            return List.of();
        }
        String proposer = fingerprints.proposer(user.id());
        Map<String, PendingProposal> sections = new LinkedHashMap<>();
        for (Memory row : rows) {
            if (usable(row.taskProposal(), now, proposer)) {
                sections.putIfAbsent(row.taskProposal().section(), pending(row));
            }
        }
        return List.copyOf(sections.values());
    }


    static boolean usable(TaskProposal proposal, Optional<PlaybookSite> now, String proposer) {
        return !proposal.rejectedBefore() && !proposal.hasFailed(proposer) && TaskProposalBases.unchanged(proposal, now);
    }


    static PendingProposal pending(Memory row) {
        return new PendingProposal(row.id(), row.revision(), row.taskProposal().section(), row.content(), row.taskProposal().heard());
    }


    /** 기억 화면에 보일 내 제안이다. 비서에게 주지 않는 제안도 거둘 수 있게 함께 낸다. */
    public List<OwnProposalView> list(CurrentUser user) {
        List<Memory> rows;
        try {
            rows = open(user.id(), null);
        } catch (ApiException ex) {
            // 서버 비밀값을 읽지 못해도 overlay 와 주제 요령은 보이고 고칠 수 있어야 한다
            log.warn("내 공용 제안을 찾지 못함 code={}", ex.code());
            return List.of();
        }
        Map<String, Optional<PlaybookSite>> sites = new HashMap<>();
        return rows.stream().map(row -> {
            TaskProposal proposal = row.taskProposal();
            Optional<PlaybookSite> now = sites.computeIfAbsent(proposal.site(), playbooks::find);
            String title = now.flatMap(found -> found.playbook().sections().stream()
                .filter(section -> section.key().equals(proposal.section())).findFirst()).map(Playbook.Section::title).orElse(proposal.section());
            return new OwnProposalView(row.id(), proposal.site(), proposal.section(), title, row.content(), !TaskProposalBases.unchanged(proposal, now));
        }).toList();
    }


    @Transactional
    public void withdraw(CurrentUser user, Long id) {
        if (!remove(user.id(), id)) {
            throw new ApiException(ErrorCode.MEMORY_NOT_FOUND, "이미 처리됐거나 없는 제안이에요.");
        }
    }


    /**
     * 비서가 제안대로 한 결과를 적는다. 막혔으면 그 사람을 제안에서 빼고 막혔다고 남긴다.
     *
     * @param readRefs 요청자의 같은 대화가 읽은 참조. 제안은 낸 사람에게만 주므로 여기 있으면 요청자가 낸 것이다. 여기 없는 참조는 바꾸지 않는다
     * @return 바꾼 제안 수
     */
    @Transactional
    public int record(CurrentUser user, Set<String> readRefs, List<String> refs, boolean followed) {
        LocalDate today = LocalDate.now(clock.withZone(serviceTime.zone()));
        int changed = 0;
        for (String ref : refs.stream().distinct().sorted().toList()) {
            var match = REF.matcher(ref);
            if (!readRefs.contains(ref) || !match.matches()) {
                continue;
            }
            Long id = Long.valueOf(match.group(1));
            if (followed) {
                changed += entries.recordProposal(id, Integer.parseInt(match.group(2)), today);
            } else if (fail(user.id(), id)) {
                changed++;
            }
        }
        return changed;
    }


    /**
     * 그 대화가 읽었지만 이번에 결과를 받지 못한 요청자의 열린 제안이다. 써 보았는지는 비서만 알므로 참조만 돌려준다.
     *
     * @param readRefs 같은 실행 트리가 읽은 참조
     */
    public List<String> unreported(CurrentUser user, Set<String> readRefs, List<String> refs) {
        if (readRefs.stream().noneMatch(ref -> proposal(ref) && !refs.contains(ref))) {
            return List.of();
        }
        List<Memory> rows = open(user.id(), null);
        if (rows.isEmpty()) {
            return List.of();
        }
        String proposer = fingerprints.proposer(user.id());
        // 막혔다고 적은 뒤 같은 글을 다시 내면 줄은 열려 있어도 이미 결과를 받은 것이다.
        return rows.stream().filter(row -> !row.taskProposal().hasFailed(proposer)).map(OwnTaskProposals::pending).map(item -> item.ref() + "@" + item.version())
            .filter(ref -> readRefs.contains(ref) && !refs.contains(ref)).toList();
    }


    public static boolean proposal(String ref) {
        return REF.matcher(ref).matches();
    }


    /** 참조들이 가리키는 제안의 번호다. 버전은 가리지 않는다. */
    static Set<Long> ids(Set<String> refs) {
        return refs.stream().map(REF::matcher).filter(Matcher::matches).map(match -> Long.valueOf(match.group(1)))
            .collect(Collectors.toUnmodifiableSet());
    }


    /**
     * 막혔다고 적는다. 한 줄의 글은 다시 열려도 같으므로 읽은 뒤 버전이 올랐어도 적는다. 같은 실행이 먼저 새 제안으로 대신했거나 거둔 줄에도 적어, 같은 글이 다시
     * 와도 그 사람에게 주지 않게 한다. 관리자가 받아들인 줄은 바꾸지 않는다.
     */
    private boolean fail(Long userId, Long id) {
        Memory row = entries.lockProposal(id).orElse(null);
        if (row == null || row.status() == MemoryStatus.ACCEPTED || !row.taskProposal().route()) {
            return false;
        }
        String proposer = fingerprints.proposer(userId);
        TaskProposal before = row.taskProposal();
        if (before.hasFailed(proposer) && !before.proposers().contains(proposer)) {
            return false;
        }
        close(row, before.failedBy(proposer), clock);
        return true;
    }


    /** 그 사람을 제안에서 뺀다. 남은 제안자가 없으면 닫고 원문을 비운다. 관리자가 먼저 닫았으면 바꾸지 않는다. */
    private boolean remove(Long userId, Long id) {
        Memory row = entries.lockProposal(id).orElse(null);
        if (row == null || row.status() != MemoryStatus.PROPOSED || !row.taskProposal().route()) {
            return false;
        }
        String proposer = fingerprints.proposer(userId);
        if (!row.taskProposal().proposers().contains(proposer)) {
            return false;
        }
        leave(row, proposer, clock);
        return true;
    }


    /** 호출자가 줄을 잠그고 제안자를 확인했다. */
    static void leave(Memory row, String proposer, Clock clock) {
        close(row, row.taskProposal().withoutProposer(proposer), clock);
    }


    /** 제안자가 남은 열린 줄만 열어 둔다. 이미 닫힌 줄은 닫힌 채 대상 칸만 바뀐다. */
    private static void close(Memory row, TaskProposal next, Clock clock) {
        boolean open = row.status() == MemoryStatus.PROPOSED && !next.proposers().isEmpty();
        row.updateTaskProposal(next, open ? MemoryStatus.PROPOSED : MemoryStatus.REJECTED, "", clock.instant());
    }


    /** 요청자가 낸 열린 고침과 새 사이트 제안을 최근 것부터 낸다. 막힘 제안은 관리자만 본다. */
    List<Memory> open(Long userId, String site) {
        List<Memory> rows = entries.openProposals().stream()
            .filter(row -> row.taskProposal().route() && (site == null || site.equals(row.taskProposal().site()))).toList();
        if (rows.isEmpty()) {
            // 열린 제안이 없으면 서버 비밀값을 읽거나 만들지 않는다
            return List.of();
        }
        String proposer = fingerprints.proposer(userId);
        return rows.stream().filter(row -> row.taskProposal().proposers().contains(proposer))
            .sorted(Comparator.comparing(Memory::updatedAt).thenComparing(Memory::id).reversed()).toList();
    }
}
