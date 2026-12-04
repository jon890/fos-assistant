package com.bifos.assistant.admin.instruction.presentation;

import com.bifos.assistant.admin.instruction.presentation.SharedInstructionAdminDtos.DefaultChangeRequest;
import com.bifos.assistant.admin.instruction.presentation.SharedInstructionAdminDtos.RestoreRequest;
import com.bifos.assistant.admin.instruction.presentation.SharedInstructionAdminDtos.SaveRequest;
import com.bifos.assistant.admin.instruction.presentation.SharedInstructionAdminDtos.SectionView;
import com.bifos.assistant.context.application.SharedInstructionEditor;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자가 자기 그룹의 공통 지침 절을 읽고, 저장하고, 되돌리고, 기본값 바뀜을 처리하는 API 다
 * ({@code docs/features/admin/shared-instructions/design.md} 의 「관리자 API」). 경로의 열쇠는 문자열로 받아 모르는 열쇠를 404 로 돌려준다.
 */
@RestController
@RequestMapping("/api/v1/admin/shared-instructions")
@RequiredArgsConstructor
public class SharedInstructionAdminController {

    private final SharedInstructionEditor editor;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public List<SectionView> list() {
        CurrentUser admin = currentUser.requireAdmin();
        return editor.list(admin).stream().map(SectionView::listed).toList();
    }


    @GetMapping("/{key}")
    public SectionView get(@PathVariable String key) {
        CurrentUser admin = currentUser.requireAdmin();
        return SectionView.detailed(editor.section(admin, InstructionSectionKey.parse(key)));
    }


    @PutMapping("/{key}")
    public SectionView save(@PathVariable String key, @Valid @RequestBody SaveRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        return SectionView.detailed(
            editor.save(admin, InstructionSectionKey.parse(key), request.body(), request.revision()));
    }


    @PostMapping("/{key}/restore")
    public SectionView restore(@PathVariable String key, @Valid @RequestBody RestoreRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        return SectionView.detailed(
            editor.restore(admin, InstructionSectionKey.parse(key), request.toRevision(), request.revision()));
    }


    @PostMapping("/{key}/default-change")
    public SectionView changeDefault(@PathVariable String key, @Valid @RequestBody DefaultChangeRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        return SectionView.detailed(
            editor.changeDefault(admin, InstructionSectionKey.parse(key), request.action(), request.revision()));
    }
}
