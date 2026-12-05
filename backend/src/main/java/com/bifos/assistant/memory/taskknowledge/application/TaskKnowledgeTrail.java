package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.usage.execution.application.ExecutionContextSourceWriter;
import com.bifos.assistant.usage.execution.application.dto.ContextSourceRef;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 실행이 사용한 작업 지식과 직접 다룬 사이트의 참조만 남긴다. */
@Component
@RequiredArgsConstructor
public class TaskKnowledgeTrail {
    private final RepoPlaybooks playbooks;
    private final ExecutionContextSourceWriter sources;


    public void read(Long executionId, String ref, String version, String mode, String callId) {
        sources.append(executionId, new ContextSourceRef("TASK_KNOWLEDGE_READ", ref + "@" + version, mode, "UNKNOWN"), callId);
    }


    public void visitHost(Long executionId, String host) {
        playbooks.siteKey(host).ifPresent(site -> visit(executionId, site));
    }


    public void visitConnector(Long executionId, String connector) {
        playbooks.sitesForConnector(connector).forEach(site -> visit(executionId, site));
    }


    private void visit(Long executionId, String site) {
        sources.appendOnce(executionId, new ContextSourceRef("TASK_SITE_VISIT", site, "NONE", "UNKNOWN"));
    }
}
