package com.bifos.assistant.memory.userprofile.presentation;

import com.bifos.assistant.memory.userprofile.application.UserProfileOnboarding;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.application.dto.OnboardingStepResult;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.presentation.UserProfileDtos.OnboardingStepRequest;
import com.bifos.assistant.memory.userprofile.presentation.UserProfileDtos.OnboardingView;
import com.bifos.assistant.memory.userprofile.presentation.UserProfileDtos.UserProfileView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 「내 프로필」 과 온보딩 API 다. 모두 요청자 자신의 줄만 다룬다. 다른 사용자의 프로필을 여는 경로는 없다(스펙 REQ6). 계약은
 * {@code contracts/control-plane/platform/user-profile.yaml} 이, 규칙은 {@code docs/features/memory/user-profile/design.md} 의 「화면 API(PR1, 기억 목록 칸은 PR2)」 가 갖는다.
 */
@RestController
@RequestMapping("/api/v1/me")
@RequiredArgsConstructor
public class UserProfileController {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 본문에서 칸이 아니라 화면이 본 값을 담는 키다. */
    private static final String EXPECTED = "expected";

    private final CurrentUserProvider currentUser;
    private final UserProfileService profiles;
    private final UserProfileOnboarding onboarding;


    @GetMapping("/profile")
    public UserProfileView read() {
        return UserProfileView.from(profiles.read(currentUser.require().id()));
    }


    /**
     * 본문에 있는 칸만 바꾼다. 칸에 null 을 주면 비운다. 칸 키와 값 모양이 어긋나면 {@code VALIDATION_FAILED} 다. {@code expected} 의
     * 칸이 잠근 뒤 읽은 지금 값과 다르면 {@code PROFILE_FIELD_CHANGED} 다.
     */
    @PatchMapping("/profile")
    public UserProfileView change(@RequestBody JsonNode body) {
        CurrentUser user = currentUser.require();
        return UserProfileView.from(profiles.change(user.id(), changesOf(body), expectedOf(body)));
    }


    @PostMapping("/profile/{field}/confirm")
    public UserProfileView confirm(@PathVariable String field) {
        UserProfileField key = UserProfileField.ofKey(field)
            .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "unknown profile field"));
        return UserProfileView.from(profiles.confirm(currentUser.require().id(), key));
    }


    @PostMapping("/onboarding/visit")
    public OnboardingView visit() {
        Long userId = currentUser.require().id();
        return OnboardingView.from(profiles.progress(userId).active(), onboarding.visit(userId));
    }


    @GetMapping("/onboarding")
    public OnboardingView onboarding() {
        Long userId = currentUser.require().id();
        return OnboardingView.from(profiles.progress(userId).active(), onboarding.current(userId));
    }


    @PostMapping("/onboarding/steps/{step}")
    public OnboardingView finishStep(@PathVariable String step, @RequestBody OnboardingStepRequest request) {
        OnboardingStepResult result = Optional.ofNullable(request).flatMap(body -> OnboardingStepResult.of(body.result()))
            .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "result must be DONE or SKIPPED"));
        Long userId = currentUser.require().id();
        return OnboardingView.from(true, onboarding.finishStep(userId, step, result == OnboardingStepResult.SKIPPED));
    }


    static Map<UserProfileField, Object> changesOf(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "body must be a JSON object");
        }
        Map<UserProfileField, Object> changes = new EnumMap<>(UserProfileField.class);
        Iterator<Map.Entry<String, JsonNode>> entries = body.properties().iterator();
        while (entries.hasNext()) {
            Map.Entry<String, JsonNode> entry = entries.next();
            if (EXPECTED.equals(entry.getKey())) {
                continue;
            }
            UserProfileField field = UserProfileField.ofKey(entry.getKey())
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "unknown profile field"));
            changes.put(field, valueOf(field, entry.getValue()));
        }
        return changes;
    }


    /**
     * 화면이 본 칸 값을 읽는다. 키가 있는 칸만 비교하고, 값 null 은 빈 칸을 본 것이다. {@code expected} 가 없으면 비교하지 않는다.
     */
    static Map<UserProfileField, Object> expectedOf(JsonNode body) {
        JsonNode node = body == null ? null : body.get(EXPECTED);
        if (node == null || node.isNull()) {
            return Map.of();
        }
        if (!node.isObject()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "expected must be a JSON object");
        }
        Map<UserProfileField, Object> expected = new EnumMap<>(UserProfileField.class);
        Iterator<Map.Entry<String, JsonNode>> entries = node.properties().iterator();
        while (entries.hasNext()) {
            Map.Entry<String, JsonNode> entry = entries.next();
            UserProfileField field = UserProfileField.ofKey(entry.getKey())
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "unknown profile field"));
            expected.put(field, valueOf(field, entry.getValue()));
        }
        return expected;
    }


    private static Object valueOf(UserProfileField field, JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            return switch (field) {
                case NAME -> {
                    if (!node.isString()) {
                        throw new ApiException(ErrorCode.VALIDATION_FAILED, "name must be a string");
                    }
                    yield node.asString();
                }
                case TONE -> JSON.treeToValue(node, Tone.class);
                case PLACE -> JSON.treeToValue(node, Place.class);
                case DATES -> JSON.treeToValue(node, Dates.class);
                case WORK -> JSON.treeToValue(node, Work.class);
            };
        } catch (JacksonException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, field.key() + " has a wrong shape");
        }
    }
}
