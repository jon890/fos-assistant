package com.bifos.assistant.admin.instruction.presentation;

import com.bifos.assistant.admin.instruction.presentation.InstructionAdminDtos.InstructionRestoreRequest;
import com.bifos.assistant.admin.instruction.presentation.InstructionAdminDtos.InstructionSaveRequest;
import com.bifos.assistant.context.application.service.InstructionLibrary;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.admin.InstructionDetailView;
import com.bifos.assistant.shared.contract.admin.InstructionListView;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 관리자가 모든 지시문을 읽고, 저장하고, 지난 버전으로 되돌리는 API 다. 칸은 계약의 {@code admin/instruction.yaml} 이 갖는다. */
@RestController
@RequestMapping("/api/v1/admin/instructions")
@RequiredArgsConstructor
public class InstructionAdminController {

    private final InstructionLibrary library;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public InstructionListView list() {
        return library.list(currentUser.requireAdmin());
    }


    @GetMapping("/{key}")
    public InstructionDetailView read(@PathVariable String key) {
        return library.read(currentUser.requireAdmin(), key);
    }


    @PutMapping("/{key}")
    public InstructionDetailView save(@PathVariable String key, @Valid @RequestBody InstructionSaveRequest request) {
        return library.save(currentUser.requireAdmin(), key, request.body(), request.revision(), request.confirmed());
    }


    @PostMapping("/{key}/restore")
    public InstructionDetailView restore(@PathVariable String key, @Valid @RequestBody InstructionRestoreRequest request) {
        return library.restore(currentUser.requireAdmin(), key, request.toRevision(), request.revision(), request.confirmed());
    }
}
