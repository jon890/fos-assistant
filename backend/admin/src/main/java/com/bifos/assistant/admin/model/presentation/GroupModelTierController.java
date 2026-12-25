package com.bifos.assistant.admin.model.presentation;

import com.bifos.assistant.admin.model.presentation.ModelAdminDtos.ModelTierDefinitionRequest;
import com.bifos.assistant.admin.model.presentation.ModelAdminDtos.PersonalCategoryRequest;
import com.bifos.assistant.admin.model.presentation.ModelAdminDtos.UpdateGroupModelTiersRequest;
import com.bifos.assistant.admin.model.application.GroupModelSettingService;
import com.bifos.assistant.admin.model.application.dto.PersonalCategoryInput;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.validation.Valid;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자가 그룹의 범주별 단계표와 그룹 기본 범주와 단계를 함께 저장한다. 읽기는 {@code GET /api/v1/admin/model-tiers} 다.
 *
 * <p>경로는 화면이 이미 부르는 {@code /api/v1/chat/model-tiers/group} 을 그대로 둔다.
 */
@RestController
@RequestMapping("/api/v1/chat")
@RequiredArgsConstructor
public class GroupModelTierController {

    private final CurrentUserProvider currentUser;
    private final GroupModelSettingService groupSettings;


    @PutMapping("/model-tiers/group")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateGroupModelTiers(@Valid @RequestBody UpdateGroupModelTiersRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        Map<String, PersonalCategoryInput> personal = null;
        if (request.personal() != null) {
            personal = new LinkedHashMap<>();
            for (Map.Entry<String, PersonalCategoryRequest> entry : request.personal().entrySet()) {
                personal.put(entry.getKey(), entry.getValue().toInput());
            }
        }
        groupSettings.save(
            admin,
            request.tiers().stream().map(ModelTierDefinitionRequest::toTier).toList(),
            new CategoryChoice(request.defaultCategory(), request.defaultTier()),
            request.sharedName(),
            personal);
    }
}
