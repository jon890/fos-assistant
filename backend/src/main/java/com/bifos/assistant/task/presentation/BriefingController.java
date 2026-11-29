package com.bifos.assistant.task.presentation;

import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.dto.BriefingSetting;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 요청자의 아침 브리핑 설정을 읽고 바꾼다(ADR-20261130 / morning-briefing). */
@RestController
@RequestMapping("/api/v1/briefing")
@RequiredArgsConstructor
public class BriefingController {

    private final CurrentUserProvider currentUser;
    private final BriefingSchedules briefings;


    @GetMapping
    public BriefingSetting get() {
        return briefings.get(currentUser.require());
    }


    @PutMapping
    public BriefingSetting update(@Valid @RequestBody BriefingRequest request) {
        return briefings.update(currentUser.require(), request.enabled(), request.time());
    }


    /** @param time {@code HH:mm} */
    public record BriefingRequest(boolean enabled, @NotBlank String time) {
    }
}
