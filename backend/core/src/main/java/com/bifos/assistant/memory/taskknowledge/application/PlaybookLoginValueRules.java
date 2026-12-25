package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.browser.login.application.port.LoginValueRules;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공용 작업 지식의 앞머리 {@code login_values: never} 로 로그인 값을 저장하지 않을 사이트를 정한다. 앞머리 {@code domains} 의 어느 호스트든 등록 도메인이 그
 * 사이트와 같으면 걸린다. 플러그인이 없어진 작업 지식의 표시도 본다. 캐시를 두지 않아 관리자가 고친 표시가 다음 로그인부터 걸린다.
 */
@Service
@RequiredArgsConstructor
public class PlaybookLoginValueRules implements LoginValueRules {

    private final ServicePlaybooks playbooks;


    /** 부른 쪽 트랜잭션에 참여하지 않는다. 읽다 난 예외가 그 트랜잭션을 rollback-only 로 만들지 않게 하려는 것이다. */
    @Override
    @Transactional(readOnly = true, propagation = Propagation.NOT_SUPPORTED)
    public boolean never(String site) {
        String key = LoginSites.site(site).orElse(site);
        return playbooks.sites().stream().map(PlaybookSite::playbook).filter(Playbook::loginValuesNever)
            .flatMap(playbook -> playbook.domains().stream()).anyMatch(host -> LoginSites.site(host).filter(key::equals).isPresent());
    }
}
