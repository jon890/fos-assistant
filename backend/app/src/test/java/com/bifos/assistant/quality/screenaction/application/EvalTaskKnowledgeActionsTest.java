package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.testsupport.TestPlaybookData;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayMode;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalSetup;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.MadeThing;
import com.bifos.assistant.quality.domain.EvalTaskKnowledgeSetup;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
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
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 문항 준비가 만든 개인 요령이 실제 정리 후보 판정에 들고, 화면과 같은 검토 서비스로 보관과 합치기가 되며, 비우기가 그 요령을 지워 다음 평가가 같은 열쇠로 다시 준비할 수
 * 있는지 실제 DB 로 본다.
 */
@BackendIntegrationTest
class EvalTaskKnowledgeActionsTest {

    private static final Long GROUP = 79L;
    /** 공용 원문은 있고 준비한 절은 없는 사이트다. */
    private static final String SITE = "oliveyoung";

    @Autowired
    EvalOutsideActions actions;

    @Autowired
    EvalMadeCleaner cleaner;

    @Autowired
    AppUserRepository users;

    @Autowired
    MemoryRepository memories;

    @Autowired
    TaskKnowledge knowledge;

    @Autowired
    JdbcTemplate jdbc;

    private CurrentUser user;


    @BeforeEach
    void setUp() {
        TestPlaybookData.seed(jdbc);
        AppUser saved = users.save(AppUser.of("evaluation-" + UUID.randomUUID() + "@quality.invalid", "평가 사용자", GROUP, UserRole.MEMBER));
        user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        jdbc.update("UPDATE app_user SET evaluation = true WHERE id = ?", saved.id());
    }


    @Test
    @DisplayName("공용 절이 없는 overlay 를 준비하면 정리 후보가 되고, \"보관\" 을 누르면 그 요령이 보관되며, 비우기가 지운 뒤 같은 열쇠로 다시 준비된다")
    void archivesPreparedCandidateAndCleansIt() {
        EvalQuestion question = question(SITE);
        List<MadeThing> made = new ArrayList<>();
        EvalActionTrail trail = new EvalActionTrail();
        trail.recordsTo(made::add);

        assertThat(actions.prepare(user, question, trail)).isNull();
        assertThat(made).hasSize(2);

        EvalAction archive = new EvalAction(EvalActionType.TASK_KNOWLEDGE_REVIEW, null, null, null, null, null, EvalAction.ARCHIVE, 1);
        assertThat(actions.run(user, 1L, archive, trail)).isNull();
        assertThat(actions.taskKnowledge(user, trail)).isEqualTo(EvalActionChecks.ARCHIVED);

        assertThat(cleaner.clean(user, made)).isTrue();
        assertThat(trail.prepared()).allSatisfy(id -> assertThat(memories.findById(id)).isEmpty());
        EvalActionTrail again = new EvalActionTrail();
        again.recordsTo(thing -> {
        });
        assertThat(actions.prepare(user, question, again)).isNull();
    }


    @Test
    @DisplayName("같은 열쇠의 요령이 이미 있으면 덮어쓰지 않고 준비가 실패하고, 실패한 문항을 비워도 원래 있던 요령은 남는다")
    void refusesExistingKeyAndKeepsIt() {
        EvalActionTrail trail = new EvalActionTrail();
        trail.recordsTo(thing -> {
        });
        assertThat(actions.prepare(user, question(SITE), trail)).isNull();
        Long existing = trail.prepared().getFirst();

        List<MadeThing> made = new ArrayList<>();
        EvalActionTrail again = new EvalActionTrail();
        again.recordsTo(made::add);
        assertThat(actions.prepare(user, question(SITE), again)).isEqualTo(
            "개인 요령 " + SITE + "--first 을 준비하지 못했어요 KEY_EXISTS");

        assertThat(made).isEmpty();
        assertThat(cleaner.clean(user, made)).isTrue();
        assertThat(memories.findById(existing)).isPresent();
    }


    @Test
    @DisplayName("주제 지문이 우연히 카드번호 모양이어도 준비하고, 본문에 카드번호가 있으면 거절한다")
    void ignoresNumberShapeInTopicKey() {
        String number = "4242424242424242";

        assertThat(knowledge.prepareForEvaluation(user, "topic-" + number, "평가 주제", "본문").outcome()).isEqualTo(Outcome.CREATED);
        assertThat(knowledge.prepareForEvaluation(user, "topic-other", "평가 주제", "카드 " + number).outcome()).isEqualTo(Outcome.SECRET_REFUSED);
    }


    @Test
    @DisplayName("평가 표시가 없는 사람 계정은 준비 전용 길로 요령을 만들지 못하고 아무 줄도 남지 않는다")
    void refusesPersonAccount() {
        AppUser person = users.save(AppUser.of("person-" + UUID.randomUUID() + "@example.com", "사람", GROUP, UserRole.MEMBER));
        CurrentUser personUser = new CurrentUser(person.id(), person.email(), person.displayName(), person.groupId(), person.role());

        assertThatThrownBy(() -> knowledge.prepareForEvaluation(personUser, "eval-person--first", "제목", "본문"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(memories.findUserDocumentId(personUser.id(), MemoryCollection.TASK_KNOWLEDGE, "eval-person--first")).isEmpty();
    }


    private static EvalQuestion question(String site) {
        List<EvalTaskKnowledgeSetup> knowledge = List.of(
            new EvalTaskKnowledgeSetup(site, "first", List.of(new TaskOverlay.Line(OverlayKind.USUAL_OPTION, OverlayMode.ADD, "평가 선택", "평가 값")),
                null, null, null),
            new EvalTaskKnowledgeSetup(null, null, null, "평가 주제", "평가 주제", "평가 주제의 본문이다."));
        EvalAction archive = new EvalAction(EvalActionType.TASK_KNOWLEDGE_REVIEW, null, null, null, null, null, EvalAction.ARCHIVE, 1);
        EvalTurn turn = new EvalTurn("보관하면 어떻게 돼?", null, null, false, null, null, false, false, null, List.of(archive), false);
        return new EvalQuestion("q", "tag", List.of(turn), null, false, null, null, new EvalSetup(null, knowledge));
    }
}
