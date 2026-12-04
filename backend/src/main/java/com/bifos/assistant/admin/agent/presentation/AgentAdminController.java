package com.bifos.assistant.admin.agent.presentation;

import com.bifos.assistant.admin.agent.application.AgentAdminService;
import com.bifos.assistant.admin.agent.application.dto.AgentCreateCommand;
import com.bifos.assistant.admin.agent.application.dto.AgentUpdateCommand;
import com.bifos.assistant.admin.agent.presentation.AgentAdminDtos.AdminAgentView;
import com.bifos.assistant.admin.agent.presentation.AgentAdminDtos.CreateAgentRequest;
import com.bifos.assistant.admin.agent.presentation.AgentAdminDtos.UpdateAgentRequest;
import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/agents")
@RequiredArgsConstructor
public class AgentAdminController {
    private final AgentAdminService adminAgents;
    private final CurrentUserProvider currentUser;
    private final AgentCapabilitiesReader capabilitiesReader;
    private final PrimaryAgents primaryAgents;


    @PostMapping
    public AdminAgentView create(@Valid @RequestBody CreateAgentRequest request) {
        currentUser.requireAdmin();
        return AdminAgentView.from(adminAgents.create(new AgentCreateCommand(
            request.code(),
            request.name(),
            request.hermesProfile(),
            request.apiBaseUrl(),
            request.costMode(),
            request.credentialScope(),
            request.visibility(),
            request.ownerEmail())));
    }


    /**
     * 관리 목록이다. 플러그인이 없어져 쓸 수 없는 에이전트를 관리자가 알아보고 지우게 그 표시를 함께 준다. 다른 사용자의 비서를 알아보게
     * 주인의 기본 비서인지도 준다.
     */
    @GetMapping
    public List<AdminAgentView> list() {
        currentUser.requireAdmin();
        var listed = adminAgents.list();
        return AdminAgentView.list(listed, capabilitiesReader.read(listed), primaryAgents.ownersPrimaryIds(listed));
    }


    @PatchMapping("/{code}")
    public AdminAgentView update(@PathVariable String code, @Valid @RequestBody UpdateAgentRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        Agent updated = adminAgents.update(
            code,
            new AgentUpdateCommand(
                request.enabled(),
                request.visibility(),
                request.ownerEmail(),
                request.apiBaseUrl(),
                request.proactiveCheckWritesAllowed(),
                request.runtime(),
                admin));
        return AdminAgentView.from(
            updated, false, primaryAgents.ownersPrimaryIds(List.of(updated)).contains(updated.id()));
    }
}
