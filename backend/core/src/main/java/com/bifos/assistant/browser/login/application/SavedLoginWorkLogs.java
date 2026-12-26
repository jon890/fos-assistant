package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.port.LoginWorkLogContexts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 저장한 로그인을 꺼내기 직전에 값 없는 작업 기록 한 줄을 남긴다(ADR-20261203 / work-log, 설계 open-agent-tools 「쓰기 계약」 의 저장한 로그인 행).
 *
 * <p>다시 로그인 한 번(아이디와 비밀번호가 다른 화면이어도)에 줄 하나이고, 키는 꺼낼 때마다 새로 만든다. 소유자 목록에서 아이디를 보이는 것도 요청마다
 * 줄 하나다. 기록을 남기지 못하면 부르는 쪽은 값을 풀지 않는다. 트랜잭션 밖에서 불러 줄은 바로 커밋된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SavedLoginWorkLogs {

    static final String KEY_PREFIX = "secret:login:";
    static final String LIST_TARGET = "저장한 로그인";
    static final String LIST_SUMMARY = "저장한 로그인 목록에서 아이디를 보였다";

    static final String IDENTITY_TARGET = "본인 정보";
    static final String IDENTITY_SUMMARY = "내 프로필에서 본인 정보를 보였다";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final WorkLogWriter writer;
    private final WorkLogResults results;
    private final LoginWorkLogContexts contexts;
    private final LoginSiteDisplays displays;


    /**
     * 꺼내기 한 번을 기록한다.
     *
     * @param executionId 다시 로그인을 부른 실행. 사람이 카드에서 한 꺼내기는 null 이다
     * @return 결과를 채울 줄 번호
     * @throws RuntimeException 기록하지 못했을 때. 부르는 쪽은 값을 풀지 않는다
     */
    public Long opening(Long userId, Long executionId, String site) {
        WorkLogContext context = contexts.of(userId, executionId);
        return writer.record(new WorkLogEntry(context, WorkLogKind.SECRET, site,
            LoginSites.withAddress(displays.name(userId, site), site) + " 의 저장한 로그인을 꺼냈다", KEY_PREFIX + UUID.randomUUID(), null)).id();
    }


    /**
     * 본인 정보 꺼내기 한 번을 기록한다. 어느 칸을 넣었는지와 값은 적지 않는다.
     *
     * @param executionId 꺼내기를 부른 실행. 사람이 한 꺼내기는 null 이다
     * @param site 값을 넣거나 받은 사이트. 프로필에서 고치려고 꺼내면 null 이다
     * @throws RuntimeException 기록하지 못했을 때. 부르는 쪽은 값을 풀지 않는다
     */
    public Long openingIdentity(Long userId, Long executionId, String site) {
        String summary = site == null ? "내 프로필에서 본인 정보를 고치려고 꺼냈다"
            : LoginSites.withAddress(displays.name(userId, site), site) + " 의 본인 확인에 쓰려고 본인 정보를 꺼냈다";
        return writer.record(new WorkLogEntry(contexts.of(userId, executionId), WorkLogKind.SECRET, site == null ? IDENTITY_TARGET : site, summary,
            KEY_PREFIX + UUID.randomUUID(), null)).id();
    }


    /**
     * 결제에 필요한 약관을 켜기 전에 이름을 한 줄씩 남긴다. 화면 도구로 켠 칸과 같은 모양이다.
     *
     * @throws RuntimeException 기록하지 못했을 때. 부르는 쪽은 켜지 않는다
     */
    public List<Long> agreeing(Long userId, Long executionId, String site, List<String> terms) {
        WorkLogContext context = contexts.of(userId, executionId);
        String key = "browser:terms:" + UUID.randomUUID() + ":";
        List<Long> lines = new ArrayList<>();
        for (String term : terms) {
            lines.add(writer.record(new WorkLogEntry(context, WorkLogKind.BROWSER, site, site + " 에서 결제에 필요한 약관을 켰다", key + lines.size(),
                ToolDetailRedactor.redactArguments(JSON.writeValueAsString(Map.of("action", "click", "label", term))))).id());
        }
        return lines;
    }


    /** 꺼낸 다시 로그인의 끝을 채운다. 실패해도 로그인 탭을 넘기거나 닫는 일은 이어 가도록 던지지 않는다. */
    public void finished(Long workLogId, WorkLogResult result) {
        try {
            results.settle(workLogId, result);
        } catch (RuntimeException ex) {
            log.warn("저장한 로그인 작업 기록의 결과를 채우지 못했다 cause={}", FailureCause.trace(ex));
        }
    }


    /** 소유자 목록에서 아이디를 보이기 전에 기록한다. 남기지 못하면 거짓이고 부르는 쪽은 아이디를 보이지 않는다. */
    public boolean listing(Long userId) {
        return listing(userId, LIST_TARGET, LIST_SUMMARY);
    }


    /** 프로필에서 본인 정보를 보이기 전에 기록한다. 남기지 못하면 거짓이고 부르는 쪽은 값을 풀지 않는다. */
    public boolean listingIdentity(Long userId) {
        return listing(userId, IDENTITY_TARGET, IDENTITY_SUMMARY);
    }


    private boolean listing(Long userId, String target, String summary) {
        try {
            Long id = writer.record(new WorkLogEntry(contexts.of(userId, null), WorkLogKind.SECRET, target, summary,
                KEY_PREFIX + "list:" + UUID.randomUUID(), null)).id();
            results.settle(id, WorkLogResult.DONE);
            return true;
        } catch (RuntimeException ex) {
            log.warn("저장값을 보이는 작업 기록을 남기지 못해 값을 가렸다 cause={}", FailureCause.trace(ex));
            return false;
        }
    }
}
