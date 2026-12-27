package com.bifos.assistant.taskcatalog.application;

import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.proactive.check.suggest.application.TaskSuggestResults;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.taskcatalog.config.TaskSuggestProperties;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 비서 제안의 04:00 작업이다(docs/features/agent/task-catalog/design.md 의 「제안의 하루와 상태(PR3)」, 설계 DECISION10).
 *
 * <p>짧은 주기로 돌고, 제안 하루가 시작한 뒤 {@link #WINDOW} 동안만 연다. 한 차례에 그날 줄이 없는 대상 한 명만 열고, 어느 사용자든 비서 제안이 돌고 있으면 열지 않는다.
 * 대상은 아침 브리핑 일정의 대상과 같다(기본 비서가 있고, 허용 목록에서 켜졌고, 평가 전용 사용자가 아니다). 사용자가 바빠 열지 못하면 다음 사용자를 보고, 그 사용자는 다음
 * 차례에 다시 본다. 실패한 줄도 그날 줄이라 다시 돌리지 않는다. 늦은 사용자와 실패한 사용자는 탭을 열 때 만든다(스펙 DECISION14).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SuggestionMorningRunner {

    /** 제안 하루가 시작한 뒤 04:00 작업이 여는 시간이다. 기본 설정으로 04:00 부터 07:00 까지다. */
    static final Duration WINDOW = Duration.ofHours(3);

    private final LiveProperties<TaskSuggestProperties> properties;
    private final SuggestionCards cards;
    private final TaskSuggestResults results;
    private final ProactiveCheckRepository checks;
    private final AppUserRepository users;
    private final SignInRevocation revocation;
    private final Clock clock;


    @Scheduled(cron = "${assistant.task-catalog.suggestions.cron:0 */2 * * * *}")
    public void runScheduled() {
        try {
            runOnce();
        } catch (RuntimeException ex) {
            log.warn("비서 제안 04:00 작업 차례가 실패했다 reason={}", ex.getClass().getSimpleName(), ex);
        }
    }


    /** 한 차례다. 설정이 꺼졌거나 여는 시간 밖이면 사용자를 읽지 않고 끝낸다. */
    public void runOnce() {
        if (opensNow(clock.instant())) {
            runFor(users.findAll());
        }
    }


    /** 정한 사용자만 보는 한 차례다. 다른 사용자의 줄을 건드리지 않고 실행기를 확인하는 검사가 쓴다. 열었으면 참이다. */
    public boolean runFor(List<AppUser> candidates) {
        Instant now = clock.instant();
        Instant dayStart = cards.dayStart(now);
        if (!opensNow(now) || !checks.findByTriggerAndStatusOrderByIdAsc(CheckTrigger.TASK_SUGGEST, CheckStatus.RUNNING).isEmpty()) {
            return false;
        }
        for (AppUser user : candidates) {
            if (user.evaluation() || revocation.revoked(user.email()) || !results.since(user.id(), dayStart).isEmpty()) {
                continue;
            }
            if (cards.open(new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()))) {
                return true;
            }
        }
        return false;
    }


    /** 설정이 켜졌고 그 시각이 제안 하루가 시작한 뒤 {@link #WINDOW} 안인가. */
    private boolean opensNow(Instant now) {
        return properties.current().enabled() && now.isBefore(cards.dayStart(now).plus(WINDOW));
    }
}
