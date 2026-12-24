package com.bifos.assistant.agent.presentation;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.AgentToolService;
import com.bifos.assistant.agent.application.dto.AgentToolView;
import com.bifos.assistant.agent.application.dto.AgentToolsetsView;
import com.bifos.assistant.agent.presentation.AgentDtos.ToggleToolsetRequest;
import com.bifos.assistant.agent.presentation.AgentDtos.UpdateToolsetsRequest;
import com.bifos.assistant.shared.contract.common.ToolsetTier;
import com.bifos.assistant.shared.contract.common.ToolsetView;
import com.bifos.assistant.shared.contract.common.ToolsetsView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 에이전트 toolset을 읽고 바꾸는 사용자 경로다. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AgentToolController {

    private final AgentService agents;
    private final AgentToolService tools;
    private final CurrentUserProvider currentUser;


    @GetMapping("/agents/{code}/tools")
    public ToolsetsView read(@PathVariable String code) {
        CurrentUser user = currentUser.require();
        return view(tools.read(user, agents.requireReadable(user, code)));
    }


    @PutMapping("/agents/{code}/tools")
    public ToolsetsView write(@PathVariable String code, @Valid @RequestBody UpdateToolsetsRequest request) {
        CurrentUser user = currentUser.require();
        return view(tools.writeReadable(user, code, request.enabled()));
    }


    @PutMapping("/agents/{code}/tools/{name}/enabled")
    public ToolsetsView toggle(
        @PathVariable String code, @PathVariable String name, @Valid @RequestBody ToggleToolsetRequest request) {
        return view(tools.toggleReadable(currentUser.require(), code, name, request.enabled()));
    }


    private static ToolsetsView view(AgentToolsetsView source) {
        return new ToolsetsView(source.toolsets().stream().map(AgentToolController::toolset).toList(), source.unclassifiedEnabled(),
            source.shellOrFileEnabled(), source.skillsEnabled());
    }


    private static ToolsetView toolset(AgentToolView source) {
        return new ToolsetView(source.name(), source.label(), source.description(), ToolsetTier.valueOf(source.tier()), source.enabled(),
            source.editable(), source.requiresPrivate(), source.hidden());
    }
}
