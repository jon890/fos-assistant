package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.notification.application.QuietHoursService;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 매일 깨우기와 사건 감지가 끝낸 결과를 지금 알릴지, 아침 브리핑에 넘길지 정한다(docs/features/proactive/personal-knowledge/design.md 의 「하루 3번(PR2)」,
 * 「조용한 시간(PR2)」). 알림과 결과 메시지가 이 판정 하나를 함께 쓴다.
 */
@Component
@RequiredArgsConstructor
public class CheckAnnouncements {

    private final ProactiveCheckRepository checks;
    private final AppUserRepository users;
    private final QuietHoursService quietHours;
    private final LiveProperties<ProactiveCheckProperties> properties;
    private final ServiceTimeProperties serviceTime;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /** 그 사용자에게 오늘 알릴 수 있는 횟수를 다 썼는가. 오늘은 서비스 시간대의 날짜다. */
    public boolean limitReached(Long userId) {
        return limitReached(userId, clock.instant());
    }


    /**
     * 남길 것이 있는 살펴보기를 지금 알릴지 정하고 줄에 적는다. 조용한 시간이거나, 함께 시작한 다른 살펴보기가 마지막 횟수를 먼저 썼으면 아침 브리핑에 넘긴다.
     *
     * <p>사용자 줄을 잠근 채 다시 세므로 함께 끝난 살펴보기가 상한을 넘겨 알리지 않는다. 단추와 품질 평가는 판정하지 않고 늘 알린다.
     *
     * @return 지금 알리면 참
     */
    boolean claim(ProactiveCheck check, boolean evaluation) {
        if (!check.trigger().speaksFirst() || evaluation) {
            return true;
        }
        return Boolean.TRUE.equals(transactions.execute(status -> {
            users.findByIdForUpdate(check.userId());
            Instant now = clock.instant();
            if (quietHours.quiet(check.userId(), now) || limitReached(check.userId(), now)) {
                checks.holdForBriefing(check.id());
                return false;
            }
            checks.recordAnnounced(check.id(), now);
            return true;
        }));
    }


    private boolean limitReached(Long userId, Instant now) {
        Instant today = now.atZone(serviceTime.zone()).toLocalDate().atStartOfDay(serviceTime.zone()).toInstant();
        return checks.countByUserIdAndAnnouncedAtGreaterThanEqual(userId, today) >= properties.current().maxNoticesPerDay();
    }
}
