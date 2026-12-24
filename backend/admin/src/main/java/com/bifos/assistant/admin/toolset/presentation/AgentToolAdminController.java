package com.bifos.assistant.admin.toolset.presentation;

import com.bifos.assistant.admin.toolset.presentation.ToolsetAdminDtos.ToggleToolsetRequest;
import com.bifos.assistant.admin.toolset.presentation.ToolsetAdminDtos.UpdateToolsetsRequest;
import com.bifos.assistant.agent.application.AgentToolService;
import com.bifos.assistant.agent.application.dto.AgentToolView;
import com.bifos.assistant.agent.application.dto.AgentToolsetsView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.common.ToolsetTier;
import com.bifos.assistant.shared.contract.common.ToolsetView;
import com.bifos.assistant.shared.contract.common.ToolsetsView;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 관리자가 에이전트 toolset 을 읽고 바꾸는 경로다. */
@RestController
@RequestMapping("/api/v1/admin/agents/{code}/tools")
@RequiredArgsConstructor
public class AgentToolAdminController {

    private final AgentToolService tools;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public ToolsetsView read(@PathVariable String code) {
        CurrentUser user = currentUser.requireAdmin();
        return view(tools.readAsAdmin(user, code));
    }


    @PutMapping
    public ToolsetsView write(@PathVariable String code, @Valid @RequestBody UpdateToolsetsRequest request) {
        CurrentUser user = currentUser.requireAdmin();
        return view(tools.writeAsAdmin(user, code, request.enabled()));
    }


    @PutMapping("/{name}/enabled")
    public ToolsetsView toggle(
        @PathVariable String code, @PathVariable String name, @Valid @RequestBody ToggleToolsetRequest request) {
        return view(tools.toggleAsAdmin(currentUser.requireAdmin(), code, name, request.enabled()));
    }


    private static ToolsetsView view(AgentToolsetsView source) {
        return new ToolsetsView(source.toolsets().stream().map(AgentToolAdminController::toolset).toList(), source.unclassifiedEnabled(),
            source.shellOrFileEnabled(), source.skillsEnabled());
    }


    private static ToolsetView toolset(AgentToolView source) {
        return new ToolsetView(source.name(), source.label(), source.description(), ToolsetTier.valueOf(source.tier()), source.enabled(),
            source.editable(), source.requiresPrivate(), source.hidden());
    }
}
