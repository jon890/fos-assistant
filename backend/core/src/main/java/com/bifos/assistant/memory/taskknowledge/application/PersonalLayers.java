package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.taskknowledge.application.dto.PendingProposal;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalLayer;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalOverlay;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** 공용 원문에 요청자의 overlay 와 요청자가 낸 검토 전 제안을 묶는다. 다른 사용자의 것은 읽지 않는다. */
@Service
@Slf4j
@RequiredArgsConstructor
public class PersonalLayers {
    private final TaskKnowledge knowledge;
    private final OwnTaskProposals proposals;
    private final ServicePlaybooks playbooks;


    /** 사이트의 key 나 호스트를 사이트 key 로 바꾼다. 공용에 없으면 요청자의 overlay 와 제안에서 찾는다. */
    public Optional<String> resolveSite(CurrentUser user, String input) {
        return playbooks.siteKey(input).or(() -> {
            String key = input.strip().toLowerCase(Locale.ROOT);
            return sites(user).stream().filter(key::equals).findFirst();
        });
    }


    /** 요청자의 overlay 나 열린 제안이 있는 사이트다. */
    public List<String> sites(CurrentUser user) {
        Stream<String> overlays = knowledge.owned(user).stream().filter(item -> item.retrieval() != MemoryRetrieval.ARCHIVE).map(TaskKnowledge::siteOf);
        return Stream.concat(overlays, proposedSites(user).stream()).filter(Objects::nonNull).distinct().toList();
    }


    private List<String> proposedSites(CurrentUser user) {
        try {
            return proposals.sites(user);
        } catch (ApiException | DataAccessException ex) {
            log.warn("검토 전 제안의 사이트를 읽지 못함 userId={} type={}", user.id(), ex.getClass().getSimpleName());
            return List.of();
        }
    }


    /**
     * 한 사이트에 덧댈 것을 읽는다. 일부를 읽지 못해도 공용 절은 줄 수 있게 예외 대신 표시를 남긴다.
     *
     * @param visible 그 실행에 보이는 공용 원문. 공용 원문이 없거나 비서에게 주지 않으면 비어 있다
     */
    public PersonalLayer of(CurrentUser user, String site, Optional<PlaybookSite> visible) {
        Optional<PlaybookSite> now = playbooks.find(site);
        List<Memory> owned = knowledge.owned(user).stream()
            .filter(item -> item.retrieval() != MemoryRetrieval.ARCHIVE && site.equals(TaskKnowledge.siteOf(item))).toList();
        boolean unavailable = owned.stream().anyMatch(item -> !item.readable());
        List<PersonalOverlay> overlays = owned.stream().filter(Memory::readable).map(item -> TaskOverlays.view(item, visible.isEmpty() ? visible : now))
            .filter(item -> !item.placed() || attachable(visible, now, item.section(), true)).toList();
        List<PendingProposal> pendings = List.of();
        try {
            pendings = proposals.usable(user, site, now).stream()
                .filter(item -> attachable(visible, now, item.section(), false)).toList();
        } catch (ApiException | DataAccessException ex) {
            log.warn("검토 전 제안을 읽지 못함 userId={} type={}", user.id(), ex.getClass().getSimpleName());
            unavailable = true;
        }
        return new PersonalLayer(overlays, pendings, unavailable);
    }


    /** 공용에 있지만 그 실행에 보이지 않는 절인가. 그 절로 낸 제안은 찾은 사람에게도 돌아가지 않는다. 공용에 없는 새 절은 숨은 절이 아니다. */
    public boolean hidden(String site, String section, Optional<PlaybookSite> visible) {
        return !attachable(visible, playbooks.find(site), section, false);
    }


    /** 사이트에 있지만 그 실행에 주지 않는 절에는 아무것도 붙이지 않는다. */
    private static boolean attachable(Optional<PlaybookSite> visible, Optional<PlaybookSite> now, String section, boolean overlay) {
        return visible.isEmpty() || has(visible.get().playbook(), section, overlay) || now.filter(site -> has(site.playbook(), section, overlay)).isEmpty();
    }


    private static boolean has(Playbook playbook, String section, boolean overlay) {
        return overlay ? playbook.overlaySection(section).isPresent()
            : playbook.sections().stream().anyMatch(item -> item.key().equals(section));
    }
}
