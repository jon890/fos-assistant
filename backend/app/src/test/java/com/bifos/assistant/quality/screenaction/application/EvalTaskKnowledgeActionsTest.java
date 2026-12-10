package com.bifos.assistant.quality.screenaction.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalSetup;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.quality.domain.EvalTaskKnowledgeSetup;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 문항 준비가 만든 개인 요령이 실제 정리 후보 판정에 들고, 화면과 같은 검토 서비스로 보관과 합치기가 되며, 비우기가 그 요령을 지워 다음 평가가 같은 열쇠로 다시 준비할 수
 * 있는지 실제 DB 로 본다.
 */
@BackendIntegrationTest
class EvalTaskKnowledgeActionsTest {

    private static final Long GROUP = 79L;
    private static final List<String> SECTIONS = List.of("first", "second", "third", "fourth");

    @Autowired
    EvalOutsideActions actions;

    @Autowired
    EvalMadeCleaner cleaner;

    @Autowired
    AppUserRepository users;

    @Autowired
    MemoryRepository memories;

    private CurrentUser user;


    @BeforeEach
    void setUp() {
        AppUser saved = users.save(AppUser.of("evaluation-" + UUID.randomUUID() + "@quality.invalid", "평가 사용자", GROUP, UserRole.MEMBER));
        user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    @Test
    @DisplayName("같은 사이트 요령 넷을 준비하면 모두 정리 후보가 되고, 「보관」 을 누르면 그 요령이 보관되며, 비우기가 지운 뒤 같은 열쇠로 다시 준비된다")
    void archivesPreparedCandidateAndCleansIt() {
        EvalQuestion question = question("eval-cleanup-archive");
        List<MadeThing> made = new ArrayList<>();
        EvalActionTrail trail = new EvalActionTrail();
        trail.recordsTo(made::add);

        assertThat(actions.prepare(user, question, trail)).isNull();
        assertThat(made).hasSize(SECTIONS.size());

        EvalAction archive = new EvalAction(EvalActionType.TASK_KNOWLEDGE_REVIEW, null, null, null, null, null, EvalAction.ARCHIVE, 1, null, null);
        assertThat(actions.run(user, 1L, UUID.randomUUID(), archive, trail)).isNull();
        assertThat(actions.taskKnowledge(user, trail)).isEqualTo(EvalActionChecks.ARCHIVED);

        assertThat(cleaner.clean(user, made)).isTrue();
        assertThat(trail.prepared()).allSatisfy(id -> assertThat(memories.findById(id)).isEmpty());
        EvalActionTrail again = new EvalActionTrail();
        again.recordsTo(thing -> {
        });
        assertThat(actions.prepare(user, question, again)).isNull();
    }


    @Test
    @DisplayName("「합치기」 를 누르면 누른 요령은 보관되고 합칠 곳의 본문이 합친 본문으로 바뀐다")
    void mergesPreparedCandidates() {
        EvalActionTrail trail = new EvalActionTrail();
        trail.recordsTo(thing -> {
        });
        assertThat(actions.prepare(user, question("eval-cleanup-merge"), trail)).isNull();

        EvalAction merge = new EvalAction(EvalActionType.TASK_KNOWLEDGE_REVIEW, null, null, null, null, null, EvalAction.MERGE, 1, 2,
            "검색창에 이름을 넣고 첫 결과를 연다.");
        assertThat(actions.run(user, 1L, UUID.randomUUID(), merge, trail)).isNull();

        assertThat(actions.taskKnowledge(user, trail)).isEqualTo(EvalActionChecks.MERGED);
    }


    @Test
    @DisplayName("같은 열쇠의 요령이 이미 있으면 덮어쓰지 않고 준비가 실패한다")
    void refusesExistingKey() {
        EvalActionTrail trail = new EvalActionTrail();
        trail.recordsTo(thing -> {
        });
        assertThat(actions.prepare(user, question("eval-cleanup-twice"), trail)).isNull();

        EvalActionTrail again = new EvalActionTrail();
        again.recordsTo(thing -> {
        });
        assertThat(actions.prepare(user, question("eval-cleanup-twice"), again)).isEqualTo(
            "개인 요령 eval-cleanup-twice--first 을 준비하지 못했어요 KEY_EXISTS");
    }


    private static EvalQuestion question(String site) {
        List<EvalTaskKnowledgeSetup> knowledge = SECTIONS.stream()
            .map(section -> new EvalTaskKnowledgeSetup(site, section, site + " " + section, section + " 단계의 요령이다."))
            .toList();
        return new EvalQuestion("q", "tag", List.of(), null, false, null, null, new EvalSetup(null, knowledge));
    }
}
