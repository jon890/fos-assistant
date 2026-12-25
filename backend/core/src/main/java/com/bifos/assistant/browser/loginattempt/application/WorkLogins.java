package com.bifos.assistant.browser.loginattempt.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.loginattempt.application.dto.WorkLoginAttempt;
import com.bifos.assistant.browser.loginattempt.application.port.WorkLoginRecords;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.loginattempt.domain.WorkLoginLog;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 한 일이 사이트마다 자동으로 로그인할 기회를 센다. 규칙은 {@link WorkLoginLog} 가 갖는다. 진행 상태를 값을 넣기 전에 커밋하므로, 넣는 사이 서버가 다시 떠도 같은
 * 값을 다시 넣지 않는다. 기록을 읽거나 쓰지 못하면 자동으로 로그인하지 않고 카드로 넘긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkLogins {

    /** 간편인증의 기회를 사이트의 로그인과 따로 세는 이름이다. */
    private static final String SIMPLE_AUTH = "simple-auth:";
    private final WorkLoginRecords records;


    /** 자동 로그인을 시작한다. 기회를 이미 썼으면 비어 있다. */
    public Optional<WorkLoginAttempt> begin(BrowserKey browserKey, String site) {
        return start(browserKey, LoginSites.key(site));
    }


    /** 저장한 본인 정보로 간편인증을 자동으로 청하기 시작한다. */
    public Optional<WorkLoginAttempt> beginSimpleAuth(BrowserKey browserKey, String site) {
        return start(browserKey, SIMPLE_AUTH + LoginSites.key(site));
    }


    public void finish(WorkLoginAttempt attempt, boolean done) {
        write(attempt, "finish", log -> log.finish(attempt.site(), attempt.id(), done));
    }


    /** 값을 넣기 전에 그만뒀다. 기회를 쓰지 않은 것으로 되돌린다. */
    public void undo(WorkLoginAttempt attempt) {
        write(attempt, "undo", log -> log.undo(attempt.site(), attempt.id()));
    }


    private Optional<WorkLoginAttempt> start(BrowserKey browserKey, String site) {
        WorkLoginAttempt attempt = new WorkLoginAttempt(browserKey, site, UUID.randomUUID().toString());
        return write(attempt, "begin", log -> log.begin(site, attempt.id())) ? Optional.of(attempt) : Optional.empty();
    }


    private boolean write(WorkLoginAttempt attempt, String what, Function<WorkLoginLog, Optional<WorkLoginLog>> change) {
        try {
            return records.change(attempt.browserKey(), json -> change.apply(WorkLoginLog.parse(json)).map(WorkLoginLog::toJson));
        } catch (RuntimeException ex) {
            log.warn("work login {} failed userId={} kind={}", what, attempt.browserKey().userId(), ex.getClass().getSimpleName());
            return false;
        }
    }
}
