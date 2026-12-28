package com.bifos.assistant.admin.quality.presentation;

import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.AddEvalDefinitionRequest;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.ResolvePendingEvalDefinitionRequest;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.RestoreEvalDefinitionRequest;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.SaveEvalDefinitionRequest;
import com.bifos.assistant.quality.question.application.dto.EvalDefinitionDetail;
import com.bifos.assistant.quality.question.application.dto.EvalDefinitionRow;
import com.bifos.assistant.quality.question.application.service.EvalDefinitionEditor;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자가 평가 묶음과 문항을 배포 없이 고치는 API 다(docs/features/admin/admin-eval-service/design.md 의 「화면의 API」). 묶음의 글은 문항 자리에
 * {@link EvalDefinitionEditor#BUNDLE} 을 적어 가리킨다.
 */
@RestController
@RequestMapping("/api/v1/admin/quality/eval-definitions")
@RequiredArgsConstructor
public class EvalDefinitionAdminController {

    private final EvalDefinitionEditor editor;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public List<EvalDefinitionRow> list() {
        currentUser.requireAdmin();
        return editor.list();
    }


    @GetMapping("/{bundleKey}/{questionKey}")
    public EvalDefinitionDetail get(@PathVariable String bundleKey, @PathVariable String questionKey) {
        currentUser.requireAdmin();
        return editor.get(bundleKey, questionKey);
    }


    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EvalDefinitionDetail add(@Valid @RequestBody AddEvalDefinitionRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        return editor.add(admin, request.kind(), request.bundleKey(), request.body());
    }


    @PutMapping("/{bundleKey}/{questionKey}")
    public EvalDefinitionDetail save(
        @PathVariable String bundleKey, @PathVariable String questionKey, @Valid @RequestBody SaveEvalDefinitionRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        return editor.save(admin, bundleKey, questionKey, request.version(), request.body());
    }


    @PostMapping("/{bundleKey}/{questionKey}/restore")
    public EvalDefinitionDetail restore(
        @PathVariable String bundleKey, @PathVariable String questionKey, @Valid @RequestBody RestoreEvalDefinitionRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        return editor.restore(admin, bundleKey, questionKey, request.version(), request.toVersion());
    }


    @PostMapping("/{bundleKey}/{questionKey}/pending")
    public EvalDefinitionDetail resolvePending(
        @PathVariable String bundleKey, @PathVariable String questionKey, @Valid @RequestBody ResolvePendingEvalDefinitionRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        return editor.resolvePending(admin, bundleKey, questionKey, request.version(), request.pendingRev(), request.action());
    }
}
