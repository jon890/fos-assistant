package com.bifos.assistant.user.application;

import com.bifos.assistant.user.application.dto.PurgePreview;
import com.bifos.assistant.user.application.dto.PurgePreview.Action;
import com.bifos.assistant.user.application.dto.PurgePreview.Item;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자를 정리하면 무엇이 얼마나 지워지는지 읽기만 해서 보인다(ADR-20261101 / user-purge).
 *
 * <p>아무것도 쓰지 않는다. 실제로 지우는 것은 {@link UserPurger} 다. 질의는 실제 표에 대해 돌아 엔티티나 칸 이름이 틀리면
 * 테스트가 잡는다. 세는 대상은 ADR 의 지울 범위 중 사용자 번호로 찾을 수 있는 표다. 대화는 아직 지우지 않은 줄만 센다.
 * 참조를 비우거나 줄을 지우는 `app_user` 외래 키 표(ADR 의 「app_user 를 가리키는 다른 표」)는 세지 않는다.
 */
@Service
@RequiredArgsConstructor
public class PersonPurgePreview {

    /** 응답에 내는 표 이름, 그 표의 엔티티 이름, 그 사용자의 줄을 고르는 JPQL 조건, 정리 때 하는 일이다. 다른 기능의 엔티티는 이 모듈에서 import 할 수 없어 이름으로 적는다. */
    private record Target(String table, String entity, String where, Action action) {
    }


    private static final List<Target> TARGETS = List.of(
        new Target("conversation", "Conversation", "e.userId = :userId and e.deletedAt is null", Action.DELETE),
        new Target("chat_attachment", "ChatAttachment", "e.uploadedByUserId = :userId", Action.DELETE),
        new Target("chat_artifact", "ChatArtifact", "e.vaultUserId = :userId", Action.DELETE),
        new Target("memory", "Memory", "e.ownerUserId = :userId and e.scope = USER", Action.DELETE),
        new Target("memory_revision", "MemoryRevision", "e.ownerUserId = :userId", Action.DELETE),
        new Target("follow_up", "FollowUp", "e.userId = :userId", Action.DELETE),
        new Target("task", "Task", "e.ownerUserId = :userId", Action.DELETE),
        new Target("task_run", "TaskRun", "e.ownerUserId = :userId", Action.DELETE),
        new Target("notification", "Notification", "e.userId = :userId", Action.DELETE),
        new Target("connector_connection", "ConnectorConnection", "e.userId = :userId", Action.DELETE),
        new Target("user_browser", "UserBrowser", "e.userId = :userId", Action.DELETE),
        new Target("user_data_key", "UserDataKey", "e.userId = :userId", Action.DELETE),
        new Target("agent", "Agent", "e.ownerUserId = :userId and e.deletedAt is null and e.visibility = PRIVATE", Action.DELETE),
        new Target("agent", "Agent", "e.ownerUserId = :userId and e.deletedAt is null and e.visibility = GROUP", Action.TRANSFER));

    private final AllowedPersonRepository people;
    private final AppUserRepository users;
    private final EntityManager entityManager;


    /**
     * 허용 목록의 한 사람이 가진 데이터를 표마다 세어 준다. 로그인한 적이 없어 사용자가 없으면 빈 목록이다.
     *
     * @throws ApiException 그 사람이 없으면 PERSON_NOT_FOUND
     */
    @Transactional(readOnly = true)
    public PurgePreview preview(Long personId) {
        String email = people.findEmailById(personId)
            .orElseThrow(() -> new ApiException(ErrorCode.PERSON_NOT_FOUND, "no such person"));
        List<Long> userIds = users.findAllByNormalizedEmail(AllowedPerson.normalizeEmail(email)).stream()
            .map(AppUser::id)
            .sorted()
            .toList();
        List<Item> items = new ArrayList<>();
        for (Target target : TARGETS) {
            long rows = 0;
            for (Long userId : userIds) {
                rows += count(target, userId);
            }
            items.add(new Item(target.table(), target.action(), rows));
        }
        return new PurgePreview(personId, userIds.isEmpty() ? List.of() : List.copyOf(items));
    }


    private long count(Target target, Long userId) {
        String jpql = "select count(e) from " + target.entity() + " e where " + target.where();
        return entityManager.createQuery(jpql, Long.class).setParameter("userId", userId).getSingleResult();
    }
}
