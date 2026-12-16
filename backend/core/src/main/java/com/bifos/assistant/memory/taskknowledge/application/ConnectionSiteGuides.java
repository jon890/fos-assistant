package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.loginguide.application.port.PurchaseHandoffMode;
import com.bifos.assistant.browser.loginguide.application.port.SiteGuides;
import com.bifos.assistant.browser.loginguide.domain.SiteGuide;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 연결 화면의 저장한 로그인 줄에 공용 작업 지식의 요약과 약관 안내를 준다(docs/features/connectors/connection-guide/design.md 의 「사이트와 작업 지식의
 * 대응」). 공통 요령이 아닌 공용 작업 지식 가운데 앞머리 {@code domains} 의 어느 호스트든 등록 도메인이 줄의 사이트와 같은 것을 모두 고른다. 개인 요령은
 * 읽지 않는다. 캐시를 두지 않아 관리자가 고친 글이 다음 목록에 바로 보인다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectionSiteGuides implements SiteGuides {

    /** 요약 글의 글자 상한이다. 넘으면 넘는 첫 줄부터 자른다. 관리자 저장은 거절하지 않는다(설계 DECISION7). */
    static final int MAX_SUMMARY = 1000;

    private final ServicePlaybooks playbooks;
    private final PurchaseHandoffMode purchaseMode;


    /** 부른 쪽 트랜잭션에 참여하지 않는다. 읽다 난 예외가 그 트랜잭션을 rollback-only 로 만들지 않게 하려는 것이다. */
    @Override
    @Transactional(readOnly = true, propagation = Propagation.NOT_SUPPORTED)
    public Map<String, List<SiteGuide>> forSites(Set<String> sites) {
        List<Playbook> all = playbooks.all().stream().filter(playbook -> !playbook.common()).toList();
        boolean lastChoice = purchaseMode.lastChoice();
        Map<String, List<SiteGuide>> guides = new LinkedHashMap<>();
        for (String site : sites) {
            guides.put(site, all.stream().filter(playbook -> playbook.domains().stream()
                .anyMatch(host -> LoginSites.site(host).filter(site::equals).isPresent()))
                .map(playbook -> new SiteGuide(playbook.title(), summary(playbook), PlaybookFormat.termsNotice(playbook, lastChoice).orElse(null)))
                .toList());
        }
        return guides;
    }


    /** {@code summary} 절 본문이다. 없거나 비었거나, 첫 줄부터 상한을 넘으면 null 이다. */
    static String summary(Playbook playbook) {
        String body = playbook.sections().stream().filter(section -> PlaybookFormat.SUMMARY.equals(section.key())).findFirst()
            .map(section -> section.body().strip()).orElse("");
        if (body.isEmpty()) {
            return null;
        }
        if (body.length() <= MAX_SUMMARY) {
            return body;
        }
        StringBuilder kept = new StringBuilder();
        for (String line : body.split("\n", -1)) {
            int next = kept.isEmpty() ? line.length() : kept.length() + 1 + line.length();
            if (next > MAX_SUMMARY) {
                break;
            }
            if (!kept.isEmpty()) {
                kept.append('\n');
            }
            kept.append(line);
        }
        log.warn("작업 지식 요약이 {}자를 넘어 잘랐다 site={} length={}", MAX_SUMMARY, playbook.site(), body.length());
        String result = kept.toString().strip();
        return result.isEmpty() ? null : result;
    }
}
