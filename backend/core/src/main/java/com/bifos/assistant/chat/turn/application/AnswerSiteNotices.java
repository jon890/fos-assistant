package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.taskknowledge.application.dto.SiteTerms;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.user.application.SiteNotices;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 답 끝에 붙이는 사이트 안내 줄이다(docs/features/browser/login-keep/design.md 「답 끝 안내 줄」). 이 답이 결과를 전하는 실행들에서 서버가 로그인 상태
 * 유지를 켠 사이트 가운데 사용자에게 처음인 사이트만 사이트마다 한 줄로 붙이고, 같은 트랜잭션에서 유지 안내 기록({@code user_site_notice} 의 {@code KEEP})에 적는다. 사람이
 * 없는 실행이면 약관으로 AI 접속을 금지한 사이트의 안내도 같은 방식으로 붙이고 약관 안내 기록({@code TERMS})에 적는다.
 *
 * <p>범위는 시간이 아니라 실행으로 정한다. 대부분은 이번 실행 하나이고, 로그인 이어 가기는 카드를 띄운 실행을, 맡긴 결과 전달은 결과를 낸 실행을
 * 더한다. 일의 결과를 전하거나 바로 받아 간 답은 그 일의 모든 하위 작업 실행을 더한다. 예약 작업의 "알릴 것 없음" 답에는 붙이지 않고 적지도 않는다.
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
    private final TaskKnowledgeTrail visits;
    private final ServicePlaybooks playbooks;
    private final PurchaseRequests purchases;
    private final ResultDeliveryReads deliveries;
    private final SubtaskExecutionRepository subtaskExecutions;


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
        Set<Long> scope;
        try {
            scope = scope(intent, executionId);
            lines = new ArrayList<>(lines(userId, scope));
        } catch (RuntimeException ex) {
            log.warn("answer site notices skipped executionId={} kind={}", executionId, ex.getClass().getSimpleName());
            return answer;
        }
        // 약관 줄을 정하지 못해도 이미 기록한 유지 사이트의 줄은 지킨다
        try {
            lines.addAll(termsLines(userId, executionId, scope, TurnIntent.unattended(intent), answer));
        } catch (RuntimeException ex) {
            log.warn("answer terms notices skipped executionId={} kind={}", executionId, ex.getClass().getSimpleName());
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
            // 이 줄은 비서 답에 저장되고 답장 인용으로 모델에 다시 들어간다. 사이트가 밝힌 이름은 넣지 않는다.
            lines.add(LoginSites.withAddress(LoginSites.name(site), site) + KEEP_LINE);
        }
        return lines;
    }


    /**
     * 약관 안내 줄이다(설계 「답 끝 안내 줄」 의 약관 줄). 답 글에 어느 사이트의 안내 문장이 그대로 있으면 대화든 사람이 없는 실행이든 보인 것으로 적기만
     * 한다. 사람이 없는 실행이면 범위 실행마다 그 트리가 화면 도구로 방문한 사이트({@code TASK_SITE_VISIT}) 가운데 {@code terms} 절이 있고 답에 문장이 없는
     * 사이트를 보고, 그 사용자에게 처음인 사이트만 안내 문장 그대로 한 줄씩 붙이고 적는다. 대화 답에는 줄을 붙이지 않는다. 대화의 안내는 비서가 쓴다.
     */
    private List<String> termsLines(Long userId, Long executionId, Set<Long> scope, boolean unattended, String answer) {
        String text = answer == null ? "" : answer;
        Set<String> visited = new TreeSet<>();
        if (unattended) {
            scope.forEach(id -> visited.addAll(visits.visitedSites(id)));
            visited.remove(PlaybookFormat.COMMON);
        }
        // 답 글도 방문도 없으면 공용 playbook 을 읽지 않는다. 읽을 때는 한 번만 읽어 두 판정에 함께 쓴다
        if (text.isBlank() && visited.isEmpty()) {
            return List.of();
        }
        List<SiteTerms> all = playbooks.allTerms(!unattended && purchases.usesChoiceOf(executionId));
        // 답에 안내 문장이 있으면 방문 범위와 상관없이 보인 것으로 적는다. 하위 작업 결과처럼 범위 밖 실행이 연 사이트의 안내도 답에 옮겨 오기 때문이다
        List<String> shown = all.stream().filter(terms -> text.contains(terms.notice())).map(SiteTerms::site).distinct().toList();
        Map<String, String> found = new LinkedHashMap<>();
        all.stream().filter(terms -> visited.contains(terms.siteKey()) && !shown.contains(terms.site()))
            .forEach(terms -> found.putIfAbsent(terms.site(), terms.notice()));
        Set<String> sites = new LinkedHashSet<>(shown);
        sites.addAll(found.keySet());
        if (sites.isEmpty()) {
            return List.of();
        }
        // 나눠 적으면 두 답이 서로 다른 순서로 줄을 넣다 교착될 수 있어 한 번에 적는다
        return notices.addTerms(userId, List.copyOf(sites)).stream().filter(found::containsKey).map(found::get).toList();
    }


    /** 이 답이 결과를 전하는 실행이다(설계 「답 끝 안내 줄」 의 범위 표). */
    private Set<Long> scope(TurnIntent intent, Long executionId) {
        Set<Long> scope = new LinkedHashSet<>();
        scope.add(executionId);
        if (intent instanceof TurnIntent.LoginContinuation continuation && continuation.originExecutionId() != null) {
            scope.add(continuation.originExecutionId());
        }
        scope.addAll(OpenWorkInstructions.deliveredExecutions(intent));
        if (intent instanceof TurnIntent.DelegationResults) {
            deliveries.workOfAttempt(executionId).map(subtaskExecutions::findWorkRunIds).ifPresent(scope::addAll);
        }
        scope.addAll(subtaskExecutions.findReceivedWorkRunIds(executionId));
        return scope;
    }
}
