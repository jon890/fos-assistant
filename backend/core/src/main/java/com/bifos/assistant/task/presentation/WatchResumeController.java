package com.bifos.assistant.task.presentation;

import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.task.application.WatchResume;
import com.bifos.assistant.task.presentation.BriefingResumeDtos.ResumeView;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 지켜보기 결과 메시지에서 이어서 한다(docs/features/proactive/condition-watch/design.md 의 「이어서 하기」). */
@RestController
@RequestMapping("/api/v1/tasks/watch-results")
@RequiredArgsConstructor
public class WatchResumeController {

    private final CurrentUserProvider currentUser;
    private final WatchResume resumes;


    /** 본문을 받지 않는다. 이어서 할 일은 서버가 저장된 작업에서 꺼낸다. */
    @PostMapping("/{messageId}/resume")
    public ResumeView resume(@PathVariable Long messageId) {
        return ResumeView.of(resumes.resume(currentUser.require(), messageId), null);
    }
}
