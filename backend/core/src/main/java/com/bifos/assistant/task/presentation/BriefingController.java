package com.bifos.assistant.task.presentation;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.shared.web.OpensRun;
import com.bifos.assistant.task.application.BriefingWebReads;
import com.bifos.assistant.task.application.TaskFiring;
import com.bifos.assistant.task.application.dto.BriefingSetting;
import com.bifos.assistant.task.application.dto.RunNowResult;
import com.bifos.assistant.task.presentation.TaskDtos.BriefingRequest;
import com.bifos.assistant.task.presentation.TaskDtos.BriefingConnectorRequest;
import com.bifos.assistant.task.presentation.TaskDtos.BriefingInstructionRequest;
import com.bifos.assistant.task.presentation.TaskDtos.BriefingWebServicePatch;
import com.bifos.assistant.task.presentation.TaskDtos.BriefingWebServiceRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 요청자의 아침 브리핑 설정을 읽고 바꾼다. */
@RestController
@RequestMapping("/api/v1/briefing")
@RequiredArgsConstructor
public class BriefingController {

    private final CurrentUserProvider currentUser;
    private final BriefingSchedules briefings;
    private final BriefingWebReads webSettings;
    private final TaskFiring firing;


    @GetMapping
    public BriefingSetting get() {
        CurrentUser user = currentUser.require();
        return briefings.withConnectors(user.id(), briefings.get(user));
    }


    @PutMapping
    public BriefingSetting update(@Valid @RequestBody BriefingRequest request) {
        CurrentUser user = currentUser.require();
        return briefings.withConnectors(user.id(), briefings.update(user, request.enabled(), request.time()));
    }


    /** 정해진 시각을 기다리지 않고 한 번 돌린다. 시작까지만 보고 202 를 주며, 결과는 기본 대화에 남는다. */
    @OpensRun
    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RunNowResult runNow() {
        CurrentUser user = currentUser.require();
        briefings.requireBriefing(user);
        return firing.fireBriefingNow(user);
    }


    @PutMapping("/connectors/{connectorId}")
    public BriefingSetting updateConnector(@PathVariable String connectorId, @Valid @RequestBody BriefingConnectorRequest request) {
        CurrentUser user = currentUser.require();
        briefings.updateConnector(user.id(), connectorId, request.enabled());
        return briefings.withConnectors(user.id(), briefings.get(user));
    }


    @PutMapping("/instruction")
    public BriefingSetting updateInstruction(@RequestBody BriefingInstructionRequest request) {
        CurrentUser user = currentUser.require();
        return briefings.withConnectors(user.id(), briefings.updateInstruction(user, request.instruction()));
    }


    @PutMapping("/connectors/{connectorId}/instruction")
    public BriefingSetting updateConnectorInstruction(@PathVariable String connectorId, @RequestBody BriefingInstructionRequest request) {
        CurrentUser user = currentUser.require();
        briefings.updateConnectorInstruction(user, connectorId, request.instruction());
        return briefings.withConnectors(user.id(), briefings.get(user));
    }


    @PostMapping("/web-services")
    public BriefingSetting addWebService(@RequestBody BriefingWebServiceRequest request) {
        CurrentUser user = currentUser.require();
        briefings.requireBriefing(user);
        webSettings.add(user, request.site(), request.url(), request.read());
        return briefings.withConnectors(user.id(), briefings.get(user));
    }


    @PatchMapping("/web-services/{id}")
    public BriefingSetting updateWebService(@PathVariable String id, @RequestBody BriefingWebServicePatch request) {
        CurrentUser user = currentUser.require();
        briefings.requireBriefing(user);
        webSettings.update(user, id, request.enabled(), request.read());
        return briefings.withConnectors(user.id(), briefings.get(user));
    }


    @DeleteMapping("/web-services/{id}")
    public BriefingSetting deleteWebService(@PathVariable String id) {
        CurrentUser user = currentUser.require();
        briefings.requireBriefing(user);
        webSettings.delete(user, id);
        return briefings.withConnectors(user.id(), briefings.get(user));
    }
}
