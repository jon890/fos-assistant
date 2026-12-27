package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Held;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 알리지 않고 남겨 둔 살펴보기 결과를 아침 브리핑에 한 번만 넘긴다(docs/features/proactive/personal-knowledge/design.md 의 「조용한 시간(PR2)」). */
@Component
@RequiredArgsConstructor
public class HeldChecks {

    /** 브리핑이 시작하기 전 이 시간 안에 끝난 결과를 받는다. 브리핑은 하루에 한 번 돈다. */
    private static final Duration WINDOW = Duration.ofDays(1);

    private final ProactiveCheckRepository checks;
    private final CheckReports reports;
    private final AgentService agents;
    private final ServiceTimeProperties serviceTime;


    /**
     * 지금 시작할 브리핑이 받을 결과다. 하루 안에 끝난 것만 받아, 브리핑을 끄거나 건너뛴 날의 몫을 뒤늦게 알리지 않는다. 어제부터 시작한 브리핑이 있으면 그 브리핑이 받으려던
     * 때부터 본다. 끝까지 돈 브리핑이 받은 것은 이미 빠져 있고, 실패한 브리핑의 몫만 다시 든다.
     */
    public List<Held> forBriefing(Long userId, Instant now) {
        ZonedDateTime local = now.atZone(serviceTime.zone());
        Instant yesterday = local.toLocalDate().minusDays(1).atStartOfDay(serviceTime.zone()).toInstant();
        Instant from = checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(userId, CheckTrigger.BRIEFING, yesterday).stream()
            .findFirst()
            .map(ProactiveCheck::startedAt)
            .orElse(now);
        Instant since = from.minus(WINDOW);
        return checks.findByUserIdAndHeldForBriefingTrueAndFinishedAtGreaterThanEqualOrderByFinishedAtAscIdAsc(userId, since).stream()
            .flatMap(check -> held(check).stream())
            .toList();
    }


    /** 제안만 낸 살펴보기는 보고가 없다. 제안은 할 일에 보이므로 넘기지 않는다. */
    private Optional<Held> held(ProactiveCheck check) {
        return reports.of(check)
            .map(CheckReport::news)
            .filter(news -> !news.isEmpty())
            .map(news -> new Held(check.id(), agents.findById(check.agentId()).map(Agent::name).orElse(null), check.finishedAt(), news));
    }
}
