package com.bifos.assistant.admin.usage.presentation;

import com.bifos.assistant.admin.usage.presentation.ResponseTimeAdminDtos.ResponseTimeTierView;
import com.bifos.assistant.admin.usage.presentation.ResponseTimeAdminDtos.ResponseTimeView;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.usage.responsetime.application.ExecutionResponseTimes;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeBundles;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자가 자기 대화 turn 의 응답 시간을 일 종류마다 20건 묶음으로 읽는다(docs/features/admin/response-time-trends/spec.md REQ5~REQ7, REQ13).
 * 요청한 관리자 자신의 실행만 센다. 고를 수 있는 단계는 그룹에 채운 단계다.
 */
@RestController
@RequestMapping("/api/v1/admin/usage")
@RequiredArgsConstructor
public class ResponseTimeAdminController {

    private final CurrentUserProvider currentUser;
    private final ResponseTimeBundles bundles;
    private final ModelSettingStore modelSettings;
    private final ExecutionResponseTimes executionResponseTimes;


    @GetMapping("/response-times")
    public ResponseTimeView responseTimes(
        @RequestParam(required = false) String tier,
        @RequestParam(required = false) String kind,
        @RequestParam(required = false) Integer before) {
        CurrentUser admin = currentUser.requireAdmin();
        List<ResponseTimeTierView> tiers = modelSettings.read(admin.groupId()).tiers().stream()
            .filter(stop -> !stop.isEmpty())
            .map(stop -> new ResponseTimeTierView(stop.tier().name(), ModelTierService.labelOf(stop.tier())))
            .toList();
        String selected = tier == null || tier.isBlank() ? null : tier;
        return ResponseTimeView.of(selected, tiers, bundles.view(admin.id(), selected, kind == null || kind.isBlank() ? null : kind, before));
    }


    /** 관리자 자신의 실행 하나에서 준비 시간 칸과 session 별 모델 왕복을 읽는다(REQ12). 남의 실행은 404 다. */
    @GetMapping("/executions/{executionId}/response-time")
    public ExecutionResponseTime executionResponseTime(@PathVariable Long executionId) {
        CurrentUser admin = currentUser.requireAdmin();
        return executionResponseTimes.of(admin.id(), executionId);
    }
}
