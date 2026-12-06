package com.bifos.assistant.deploy.application;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 배포가 조회를 멈춰도 접음과 저절로 풀림이 일어나게 짧은 간격으로 판정한다(스펙 REQ5, REQ7). */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeployIntakeClock {
    private final DeployIntake intake;


    @Scheduled(fixedDelayString = "${assistant.deploy-intake.tick-interval}", initialDelayString = "${assistant.deploy-intake.tick-interval}")
    public void tick() {
        try {
            intake.tick();
        } catch (RuntimeException ex) {
            log.warn("배포 받지 않기의 시간을 판정하지 못했다", ex);
        }
    }
}
