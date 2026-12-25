package com.bifos.assistant.connector.workloop.application.dto;

import com.bifos.assistant.connector.handoff.application.dto.SiteChangeTarget;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import java.time.Instant;
import java.util.List;

/** 선택을 받을 때 서버가 다시 확인할 요청과 중단 대상이다. */
public record SiteChangePlan(String site, String tabId, String guide, Long browserId, Instant startedAt, List<SiteChangeTarget> targets, ServiceConnectArgs connect,
    boolean siteBlocked) {
}
