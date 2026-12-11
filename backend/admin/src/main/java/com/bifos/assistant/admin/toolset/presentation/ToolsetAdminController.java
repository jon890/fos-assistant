package com.bifos.assistant.admin.toolset.presentation;

import com.bifos.assistant.agent.application.ToolsetCatalogService;
import com.bifos.assistant.agent.application.ToolsetVisibilityService;
import com.bifos.assistant.agent.application.dto.ToolsetCatalogView;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.admin.CatalogToolsetView;
import com.bifos.assistant.shared.contract.admin.EnabledToolsetAgentView;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 관리자가 도구 목록의 보임과 숨김을 정한다. */
@RestController
@RequestMapping("/api/v1/admin/toolsets")
@RequiredArgsConstructor
public class ToolsetAdminController {
    private final CurrentUserProvider currentUser;
    private final ToolsetCatalogService catalog;
    private final ToolsetVisibilityService visibility;


    @GetMapping
    public List<CatalogToolsetView> read() {
        return catalog.read(currentUser.requireAdmin()).stream().map(ToolsetAdminController::view).toList();
    }


    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void save(@Valid @RequestBody ToolsetAdminDtos.HiddenToolsetsRequest request) {
        visibility.save(currentUser.requireAdmin(), request.hidden());
    }


    private static CatalogToolsetView view(ToolsetCatalogView source) {
        return new CatalogToolsetView(source.name(), source.label(), source.description(), source.hidden(),
            source.enabledAgents().stream().map(agent -> new EnabledToolsetAgentView(agent.code(), agent.name())).toList());
    }
}
