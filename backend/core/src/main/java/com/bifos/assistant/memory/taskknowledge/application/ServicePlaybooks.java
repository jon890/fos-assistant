package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFile;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSiteSummary;
import com.bifos.assistant.memory.taskknowledge.application.dto.SiteTerms;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 공용 파일과 해당 버전을 DB에서 함께 읽는다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ServicePlaybooks {

    private final TaskKnowledgeRepository entries;


    public List<PlaybookSite> sites() {
        Map<String, Map<String, PlaybookFile>> sites = new TreeMap<>();
        for (Memory row : entries.publicFiles()) {
            String path = PlaybookFormat.pathOf(row.documentKey());
            if (path != null) {
                String site = PlaybookFormat.siteOf(row.documentKey());
                sites.computeIfAbsent(site, unused -> new LinkedHashMap<>()).put(path, file(row, path));
            }
        }
        return sites.entrySet().stream().map(entry -> site(entry.getKey(), entry.getValue())).toList();
    }


    private static PlaybookSite site(String site, Map<String, PlaybookFile> files) {
        Map<String, String> contents = new LinkedHashMap<>();
        files.forEach((path, file) -> contents.put(path, file.content()));
        return new PlaybookSite(PlaybookFormat.parse(site, contents), Map.copyOf(files));
    }


    public List<PlaybookSiteSummary> summaries() {
        return sites().stream().sorted(Comparator.comparing((PlaybookSite site) -> !site.playbook().common()))
            .map(site -> new PlaybookSiteSummary(site.playbook().site(), site.playbook().title(), site.playbook().common(),
                PlaybookFormat.FILES.stream().filter(site.files()::containsKey).toList()))
            .toList();
    }


    public List<Playbook> all() {
        return sites().stream().map(PlaybookSite::playbook).toList();
    }


    public Optional<PlaybookSite> find(String site) {
        List<String> keys = PlaybookFormat.FILES.stream().map(path -> PlaybookFormat.documentKey(site, path)).toList();
        Map<String, PlaybookFile> files = new LinkedHashMap<>();
        for (Memory row : entries.publicFilesWithKeys(keys)) {
            String path = PlaybookFormat.pathOf(row.documentKey());
            files.put(path, file(row, path));
        }
        return files.isEmpty() ? Optional.empty() : Optional.of(site(site, files));
    }


    public List<String> sitesForConnector(String connector) {
        return all().stream().filter(playbook -> connector.equals(playbook.connector())).map(Playbook::site).toList();
    }


    public Optional<String> siteKey(String site) {
        return PlaybookFormat.siteKey(site, all());
    }


    /** 그 호스트가 속한 공용 playbook 의 약관 안내다. 그 사이트에 playbook 이 없거나 {@code terms} 절이 없으면 빈 값이다. */
    public Optional<SiteTerms> termsForHost(String host) {
        List<Playbook> playbooks = all();
        return PlaybookFormat.siteKey(host, playbooks).flatMap(site -> terms(site, playbooks));
    }


    /** 그 사이트 key 들의 공용 playbook 가운데 {@code terms} 절이 있는 것의 약관 안내다. 받은 차례대로이고 공용 파일을 한 번 읽는다. */
    public List<SiteTerms> terms(Collection<String> siteKeys) {
        if (siteKeys.isEmpty()) {
            return List.of();
        }
        List<Playbook> playbooks = all();
        return siteKeys.stream().map(site -> terms(site, playbooks)).flatMap(Optional::stream).toList();
    }


    /** {@code terms} 절이 있는 모든 공용 playbook 의 약관 안내다. */
    public List<SiteTerms> allTerms() {
        List<Playbook> playbooks = all();
        return playbooks.stream().map(playbook -> terms(playbook.site(), playbooks)).flatMap(Optional::stream).toList();
    }


    private static Optional<SiteTerms> terms(String siteKey, List<Playbook> playbooks) {
        return playbooks.stream().filter(playbook -> playbook.site().equals(siteKey) && !playbook.common() && !playbook.domains().isEmpty())
            .findFirst().flatMap(playbook -> playbook.sections().stream().filter(section -> PlaybookFormat.TERMS.equals(section.key())).findFirst()
                .flatMap(section -> section.body().lines().map(String::strip).filter(line -> !line.isEmpty()).findFirst())
                .flatMap(notice -> LoginSites.site(playbook.domains().getFirst()).map(site -> new SiteTerms(siteKey, site, notice))));
    }


    static PlaybookFile file(Memory row, String path) {
        return new PlaybookFile(row.id(), path, row.content(), row.revision(), row.lastUsedOn());
    }
}
