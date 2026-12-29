package com.bifos.assistant.proactive.organize.application.service;

import com.bifos.assistant.memory.maintenance.application.service.MemoryMaintenanceJob;
import com.bifos.assistant.proactive.organize.config.MemoryOrganizeProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 정비 작업의 규칙 보관을 하루 한 번 연다. 규칙 보관은 하루 정리의 알림 줄로만 사용자에게 보이므로, 하루 정리 실행기 스위치가 켜졌을 때만 돈다(설계
 * {@code docs/features/memory/memory-capture-rules/design.md} 의 「자동 보관(PR3)」). 꺼져 있으면 알림 없이 보관하지 않으려고 아무것도 하지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryMaintenanceSchedule {

    private final LiveProperties<MemoryOrganizeProperties> properties;
    private final MemoryMaintenanceJob job;
    private final Clock clock;


    /** 그날 하루 정리 첫 차례보다 앞선 시각에 서비스 시간대로 돈다. 검사에서는 {@code -} 로 끈다. */
    @Scheduled(cron = "${assistant.memory.maintenance.cron}", zone = "${assistant.service-time.zone}")
    public void runScheduled() {
        runFor(null);
    }


    /**
     * 스위치가 켜졌으면 정한 사용자의 문서에 규칙 보관을 돌린다.
     *
     * @param ownerUserIds 문서의 주인. null 이면 모든 사용자다
     * @return 돌렸으면 참
     */
    public boolean runFor(Collection<Long> ownerUserIds) {
        if (!properties.current().enabled()) {
            log.info("하루 정리 실행기가 꺼져 있어 정비 작업의 규칙 보관을 건너뛴다");
            return false;
        }
        job.runFor(clock.instant(), ownerUserIds);
        return true;
    }
}
