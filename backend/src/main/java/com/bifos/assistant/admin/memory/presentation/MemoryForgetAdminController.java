package com.bifos.assistant.admin.memory.presentation;

import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.user.application.UserDisplayNameService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자가 그룹 사용자들의 기억 지우기 대기를 되돌리기 시간과 상관없이 바로 확정하는 API 다. 직전 이미지로 되돌리기 전에 부른다. 옛 코드는 지우기 대기 줄을 몰라
 * 다시 보일 수 있기 때문이다(docs/features/memory/memory-capture-rules/design.md 의 「바로 지우기와 되돌리기(PR1)」).
 *
 * <p>감사 기록 테이블이 없어 확정한 수를 관리자와 그룹 번호와 함께 로그로 남긴다.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/admin/memory/forget")
@RequiredArgsConstructor
public class MemoryForgetAdminController {

    private final MemoryForgetting forgetting;
    private final UserDisplayNameService users;
    private final CurrentUserProvider currentUser;


    @PostMapping("/settle")
    public Map<String, Integer> settle() {
        CurrentUser admin = currentUser.requireAdmin();
        int settled = forgetting.settleUsers(users.namesInGroup(admin.groupId()).keySet());
        log.info("memory forgets settled by admin adminId={} groupId={} count={}", admin.id(), admin.groupId(), settled);
        return Map.of("settled", settled);
    }
}
