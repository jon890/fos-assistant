package com.bifos.assistant.task.presentation;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.BriefingServices;
import com.bifos.assistant.task.application.dto.BriefingSetting;
import com.bifos.assistant.task.presentation.TaskDtos.BriefingRequest;
import com.bifos.assistant.task.presentation.TaskDtos.BriefingConnectorRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 요청자의 아침 브리핑 설정을 읽고 바꾼다(ADR-20261130 / morning-briefing). */
@RestController
@RequestMapping("/api/v1/briefing")
@RequiredArgsConstructor
public class BriefingController {

    private final CurrentUserProvider currentUser;
    private final BriefingSchedules briefings;
    private final BriefingServices services;


    @GetMapping
    public BriefingSetting get() {
        CurrentUser user = currentUser.require();
        return services.withConnectors(user.id(), briefings.get(user));
    }


    @PutMapping
    public BriefingSetting update(@Valid @RequestBody BriefingRequest request) {
        CurrentUser user = currentUser.require();
        return services.withConnectors(user.id(), briefings.update(user, request.enabled(), request.time()));
    }


    @PutMapping("/connectors/{connectorId}")
    public BriefingSetting updateConnector(@PathVariable String connectorId, @Valid @RequestBody BriefingConnectorRequest request) {
        CurrentUser user = currentUser.require();
        services.update(user.id(), connectorId, request.enabled());
        return services.withConnectors(user.id(), briefings.get(user));
    }
}
