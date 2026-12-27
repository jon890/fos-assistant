package com.bifos.assistant.task.presentation;

import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.task.directedwrite.application.service.TaskRunWrites;
import com.bifos.assistant.task.presentation.TaskDtos.TaskRunWriteList;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 사용자 자신의 발화가 바깥 서비스에 한 일을 돌려주는 경로다. */
@RestController
@RequestMapping("/api/v1/tasks/runs")
@RequiredArgsConstructor
public class TaskRunWriteController {

    private final CurrentUserProvider currentUser;
    private final TaskRunWrites writes;


    @GetMapping("/{runId}/writes")
    public TaskRunWriteList writes(@PathVariable UUID runId) {
        return TaskRunWriteList.from(writes.of(currentUser.require(), runId));
    }
}
