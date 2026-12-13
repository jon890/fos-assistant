package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.user.application.SiteNotices;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 답 끝에 붙이는 사이트 안내 줄이다(docs/features/browser/login-keep/design.md 「답 끝 안내 줄」). 이 답이 결과를 전하는 실행들에서 서버가 로그인 상태
 * 유지를 켠 사이트 가운데 사용자에게 처음인 사이트만 사이트마다 한 줄로 붙이고, 같은 트랜잭션에서 사용자 줄의 {@code site_notices.keep} 에 적는다.
 *
 * <p>범위는 시간이 아니라 실행으로 정한다. 대부분은 이번 실행 하나이고, 로그인 이어 가기는 카드를 띄운 실행을, 하위 작업 결과 전달은 결과를 전하는 실행을
 * 더한다. 예약 작업의 "알릴 것 없음" 답에는 붙이지 않고 적지도 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnswerSiteNotices {

    /** 예약 작업이 알릴 것이 없을 때 답 전체로 내는 표시다. {@code TaskRunStarter.NOTHING_TO_REPORT} 와 같아야 하고 app 테스트가 지킨다. */
    static final String NOTHING_TO_REPORT = "[SILENT]";
    private static final String KEEP_LINE = " 로그인 상태 유지를 켜 두었어요";

    private final ModelTraceWriter keptRecords;
    private final SiteNotices notices;


    /**
     * 답 글 끝에 안내 줄을 빈 줄 하나를 두고 더한 글이다. 붙일 줄이 없으면 받은 글 그대로다. 답을 저장하는 트랜잭션 안에서 부른다. 안내를 정하지 못하면 답을
     * 그대로 돌려준다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String append(Long userId, TurnIntent intent, Long executionId, String answer) {
        if (intent instanceof TurnIntent.Scheduled && answer != null && NOTHING_TO_REPORT.equals(answer.strip())) {
            return answer;
        }
        List<String> lines;
        try {
            lines = lines(userId, scope(intent, executionId));
        } catch (RuntimeException ex) {
            log.warn("answer site notices skipped executionId={} kind={}", executionId, ex.getClass().getSimpleName());
            return answer;
        }
        if (lines.isEmpty()) {
            return answer;
        }
        String joined = String.join("\n", lines);
        return answer == null || answer.isBlank() ? joined : answer.stripTrailing() + "\n\n" + joined;
    }


    private List<String> lines(Long userId, Set<Long> executionIds) {
        List<String> sites = keptRecords.keptSites(executionIds);
        if (sites.isEmpty()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>();
        for (String site : notices.addKeep(userId, sites)) {
            lines.add(LoginSites.name(site) + KEEP_LINE);
        }
        return lines;
    }


    /** 이 답이 결과를 전하는 실행이다(설계 「답 끝 안내 줄」 의 범위 표). */
    static Set<Long> scope(TurnIntent intent, Long executionId) {
        Set<Long> scope = new LinkedHashSet<>();
        scope.add(executionId);
        if (intent instanceof TurnIntent.LoginContinuation continuation && continuation.originExecutionId() != null) {
            scope.add(continuation.originExecutionId());
        }
        scope.addAll(OpenWorkInstructions.deliveredExecutions(intent));
        return scope;
    }
}
