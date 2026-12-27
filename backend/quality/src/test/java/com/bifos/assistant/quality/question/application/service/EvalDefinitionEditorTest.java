package com.bifos.assistant.quality.question.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.question.application.dto.EvalDefinitionDetail;
import com.bifos.assistant.quality.question.application.dto.EvalDefinitionDetail.Version;
import com.bifos.assistant.quality.question.application.dto.EvalDefinitionRow;
import com.bifos.assistant.quality.question.application.dto.PendingAction;
import com.bifos.assistant.quality.question.domain.type.DefinitionKind;
import com.bifos.assistant.quality.question.domain.type.DefinitionReason;
import com.bifos.assistant.quality.question.domain.type.DefinitionState;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.EvalTestDatabase;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.UserDisplayNameService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 관리자가 화면에서 평가 정의를 고치는 일을 본다(docs/features/admin/admin-eval-service/spec.md 의 REQ9 부터 REQ11). */
class EvalDefinitionEditorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CurrentUser ADMIN = new CurrentUser(7L, "admin@example.com", "관리자", 1L, UserRole.ADMIN);

    @TempDir
    Path folder;

    private final EvalDatabase database = EvalTestDatabase.connected();
    private final DeployedBundles server = DeployedBundles.on(database);
    private final UserDisplayNameService names = mock(UserDisplayNameService.class);
    private final EvalDefinitionEditor editor = new EvalDefinitionEditor(server.store(), server.bundles(), names);


    @BeforeEach
    void seed() throws IOException {
        when(names.namesOf(any())).thenReturn(Map.of(7L, "관리자"));
        deploy(file("a", 1, "처음"), file("b", 1, "둘째"));
    }


    @AfterEach
    void close() {
        database.destroy();
    }


    @Test
    @DisplayName("고치면 다음에 고르는 평가가 새 글과 새 버전으로 돌고, 고친 사람과 때와 앞 버전이 남는다")
    void savesNewVersion() {
        EvalDefinitionDetail saved = editor.save(ADMIN, "demo", "a", 1, question("a", "고침"));

        assertThat(saved.definition()).extracting(EvalDefinitionRow::version, EvalDefinitionRow::reason, EvalDefinitionRow::changedByName, EvalDefinitionRow::problem)
            .containsExactly(2, DefinitionReason.EDIT, "관리자", null);
        assertThat(saved.definition().changedAt()).isNotNull();
        assertThat(saved.versions()).extracting(Version::version, Version::reason, Version::changedByName, each -> text(each.body()))
            .containsExactly(tuple(2, DefinitionReason.EDIT, "관리자", "고침"), tuple(1, DefinitionReason.SEED, null, "처음"));
        assertThat(running("a").turns().getFirst().text()).isEqualTo("고침");
        assertThat(running("a").definitionVersion()).isEqualTo(2);
        List<String> authors = database.query(jdbc -> jdbc.sql("select author from eval_definition_version where author is not null").query(String.class).list());
        assertThat(authors).as("이름이나 메일은 적지 않는다").containsExactly("7");
    }


    @Test
    @DisplayName("지금 글과 같은 글을 저장하면 버전을 만들지 않는다")
    void keepsVersionForSameBody() {
        assertThat(editor.save(ADMIN, "demo", "a", 1, question("a", "처음")).versions()).hasSize(1);
    }


    @Test
    @DisplayName("묶음과 문항을 화면에서 더하면 문항은 맨 뒤에서 돌고, 같은 이름은 다시 더하지 못한다")
    void addsBundleAndQuestion() {
        editor.add(ADMIN, DefinitionKind.QUESTION, "demo", question("c", "셋째"));
        assertThat(server.bundles().find("demo").orElseThrow().questions()).extracting(EvalQuestion::id).containsExactly("a", "b", "c");

        JsonNode bundle = json("{\"id\":\"made\",\"title\":\"새 묶음\"}");
        assertThat(editor.add(ADMIN, DefinitionKind.BUNDLE, "made", bundle).definition().questionKey()).isEqualTo("_bundle");
        editor.add(ADMIN, DefinitionKind.QUESTION, "made", question("a", "다른 묶음의 같은 이름"));
        assertThat(server.bundles().find("made").orElseThrow().questions()).hasSize(1);

        rejected(ErrorCode.EVAL_DEFINITION_CHANGED, () -> editor.add(ADMIN, DefinitionKind.QUESTION, "demo", question("a", "또")));
        rejected(ErrorCode.EVAL_DEFINITION_CHANGED, () -> editor.add(ADMIN, DefinitionKind.BUNDLE, "made", bundle));
        rejected(ErrorCode.QUALITY_EVAL_BUNDLE_UNKNOWN, () -> editor.add(ADMIN, DefinitionKind.QUESTION, "none", question("a", "글")));
        assertThat(text("a")).isEqualTo("처음");
    }


    @Test
    @DisplayName("쉬게 하면 다음 평가가 고르지 않고 목록에는 쉬는 것으로 남으며, 다시 깨울 수 있다")
    void restsAndWakes() {
        editor.save(ADMIN, "demo", "a", 1, json(question("a", "처음").toString().replaceFirst("\\{", "{\"resting\":true,")));

        assertThat(server.bundles().find("demo").orElseThrow().questions()).extracting(EvalQuestion::id).containsExactly("b");
        assertThat(editor.list()).extracting(EvalDefinitionRow::questionKey, EvalDefinitionRow::state)
            .containsExactly(tuple("_bundle", DefinitionState.ACTIVE), tuple("a", DefinitionState.RESTING), tuple("b", DefinitionState.ACTIVE));

        editor.save(ADMIN, "demo", "a", 2, question("a", "처음"));
        assertThat(running("a").definitionVersion()).isEqualTo(3);
    }


    @ParameterizedTest(name = "{0}")
    @DisplayName("틀린 문항은 저장하지 않고 칸의 자리와 까닭을 준다")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
        "tag":"갈래"         | "tag":"갈래","extra":1               | extra                 | unknown field extra
        "tag":"갈래"         | "tag":"갈래","rev":2                 | rev                   | unknown field rev
        "tag":"갈래"         | "tag":" "                            | tag                   | has no tag
        "tag":"갈래"         | "tag":"갈래","resting":"yes"         | resting               | boolean resting flag
        "id":"a"             | "id":"z"                             | id                    | id must stay a
        "text":"글"          | "text":" "                           | turns[0].text         | empty turn
        "text":"글"          | "text":"{nope}"                      | turns[0].text         | {nope}
        "text":"글"          | "text":"글","attachment":"none.png"  | turns[0].attachment   | missing resource none.png
        "text":"글"          | "text":"글","attachment":"../application.yml" | turns[0].attachment | other than a file name
        "text":"글"          | "text":"글","attachment":"bundles/service-concepts.json" | turns[0].attachment | other than a file name
        "text":"글"          | "text":"글","attachment":""          | turns[0].attachment   | other than a file name
        "text":"글"          | "text":"글","replyTo":"x"            | turns[0].replyTo      | x
        "text":"글"          | "text":"글","actions":[{"type":"follow-up-confirm"}] | turns[0].actions[0].press | without press
        "includes":["답"]    | "nope":true                          | expect.nope           | unknown field nope
        "includes":["답"]    | "includes":"답"                      | expect.includes       | String
        "includes":["답"]    | "cardStatus":"NOPE"                  | expect.cardStatus     | NOPE
        "includes":["답"]    |                                      | expect                | has no expectation
        """)
    void rejectsInvalidQuestion(String valid, String broken, String field, String reason) {
        String body = question("a", "글").toString();
        assertThat(body).contains(valid);

        invalid(field, reason, () -> editor.save(ADMIN, "demo", "a", 1, json(body.replace(valid, broken == null ? "" : broken))));

        assertThat(editor.get("demo", "a").versions()).hasSize(1);
        assertThat(text("a")).isEqualTo("처음");
    }


    @Test
    @DisplayName("실제 판매처나 결제를 뜻하는 칸은 받지 않고 합성 판매처의 이름만 받는다")
    void acceptsOnlySyntheticStore() {
        String order = """
            {"id":"a","tag":"주문","turns":[{"text":"주문서 준비"}],"setup":{"syntheticStore":"naver-delivery"},
             "expect":{"sectionsRead":["playbook:naver-shopping#browser-search"],
             "syntheticOrder":{"product":"물티슈","option":"무향","quantity":1,"stage":"handoff"}}}
            """;
        invalid("setup.syntheticStore", "invalid syntheticStore",
            () -> editor.save(ADMIN, "demo", "a", 1, json(order.replace("naver-delivery", "https://shop.example"))));
        invalid("setup.store", "unknown field store", () -> editor.save(ADMIN, "demo", "a", 1, json(order.replace("syntheticStore", "store"))));
        invalid("payment", "unknown field payment", () -> editor.save(ADMIN, "demo", "a", 1, json(order.replaceFirst("\\{", "{\"payment\":{\"amount\":1},"))));

        assertThat(editor.save(ADMIN, "demo", "a", 1, json(order)).definition().version()).isEqualTo(2);
    }


    @Test
    @DisplayName("글이 객체가 아니거나 담지 못하는 수가 있어도 서버 오류가 아니라 틀린 글로 거절한다")
    void rejectsUnstorableBody() {
        invalid("", "must be an object", () -> editor.save(ADMIN, "demo", "a", 1, json("[]")));
        invalid("", "", () -> editor.save(ADMIN, "demo", "a", 1, json(question("a", "글").toString().replaceFirst("\\{", "{\"n\":1e999,"))));
        invalid("id", "question id must be", () -> editor.add(ADMIN, DefinitionKind.QUESTION, "demo", json("{\"tag\":\"갈래\"}")));
        invalid("id", "question id must be", () -> editor.add(ADMIN, DefinitionKind.QUESTION, "demo", question("z".repeat(101), "글")));
        assertThat(server.store().findAll("demo")).hasSize(3);
    }


    @Test
    @DisplayName("판매처마다 펼친 뒤에 다른 문항과 id 가 겹치는 문항은 저장하지 않는다")
    void rejectsDuplicateAfterExpanding() {
        editor.add(ADMIN, DefinitionKind.QUESTION, "demo", question("coupang", "글"));
        String expanded = """
            {"id":"{store}","tag":"{label}","turns":[{"text":"주문서 준비"}],"setup":{"syntheticStore":"{store}"},
             "expect":{"sectionsRead":["playbook:{site}#browser-search"],
             "syntheticOrder":{"product":"물티슈","option":"무향","quantity":1,"stage":"handoff"}}}
            """;

        invalid("id", "duplicate question id", () -> editor.add(ADMIN, DefinitionKind.QUESTION, "demo", json(expanded)));

        editor.save(ADMIN, "demo", "coupang", 1, json(question("coupang", "글").toString().replaceFirst("\\{", "{\"resting\":true,")));
        assertThat(editor.add(ADMIN, DefinitionKind.QUESTION, "demo", json(expanded)).definition().questionKey()).isEqualTo("{store}");
        assertThat(editor.get("demo", "{store}").definition().problem()).isNull();
        invalid("id", "duplicate question id", () -> editor.save(ADMIN, "demo", "coupang", 2, question("coupang", "글")));
    }


    @Test
    @DisplayName("묶음의 글도 버전으로 고치고, 그 글 때문에 돌던 문항이 건너뛰게 되면 저장하지 않는다")
    void editsBundle() {
        JsonNode quality = json("{\"id\":\"demo\",\"title\":\"답변 품질\",\"pass\":{\"type\":\"answer-quality\"}}");
        assertThat(editor.save(ADMIN, "demo", "_bundle", 1, quality).definition().title()).isEqualTo("답변 품질");
        editor.save(ADMIN, "demo", "a", 1, json("{\"id\":\"a\",\"tag\":\"갈래\",\"turns\":[{\"text\":\"기대 없음\"}]}"));

        invalid("pass", "question a has no expectation", () -> editor.save(ADMIN, "demo", "_bundle", 2, json("{\"id\":\"demo\",\"title\":\"보기\"}")));
        invalid("title", "title is empty", () -> editor.save(ADMIN, "demo", "_bundle", 2, json("{\"id\":\"demo\"}")));
        invalid("questions", "unknown field questions",
            () -> editor.save(ADMIN, "demo", "_bundle", 2, json("{\"id\":\"demo\",\"title\":\"보기\",\"questions\":[]}")));
        assertThat(server.bundles().titles()).containsEntry("demo", "답변 품질");
        assertThat(running("a").turns().getFirst().text()).isEqualTo("기대 없음");
    }


    @Test
    @DisplayName("옛 버전 번호로 저장하거나 되돌리거나 기다리는 글을 고르면 거절하고 글이 그대로다")
    void rejectsStaleVersion() throws IOException {
        editor.save(ADMIN, "demo", "a", 1, question("a", "먼저"));
        deploy(file("a", 2, "배포"), file("b", 1, "둘째"));

        rejected(ErrorCode.EVAL_DEFINITION_CHANGED, () -> editor.save(ADMIN, "demo", "a", 1, question("a", "늦음")));
        rejected(ErrorCode.EVAL_DEFINITION_CHANGED, () -> editor.restore(ADMIN, "demo", "a", 1, 1));
        rejected(ErrorCode.EVAL_DEFINITION_CHANGED, () -> editor.resolvePending(ADMIN, "demo", "a", 1, 2, PendingAction.ACCEPT));
        rejected(ErrorCode.EVAL_DEFINITION_CHANGED, () -> editor.resolvePending(ADMIN, "demo", "a", 2, 3, PendingAction.DISCARD));

        assertThat(text("a")).isEqualTo("먼저");
        assertThat(editor.get("demo", "a").versions()).hasSize(2);
        assertThat(editor.get("demo", "a").pending().rev()).isEqualTo(2);
    }


    @Test
    @DisplayName("되돌리면 그 글로 새 버전이 생기고 앞 버전이 모두 남는다")
    void restoresAsNewVersion() {
        editor.save(ADMIN, "demo", "a", 1, question("a", "고침"));

        EvalDefinitionDetail restored = editor.restore(ADMIN, "demo", "a", 2, 1);

        assertThat(restored.versions()).extracting(Version::version, Version::reason, Version::restoredFrom, each -> text(each.body())).containsExactly(
            tuple(3, DefinitionReason.RESTORE, 1, "처음"), tuple(2, DefinitionReason.EDIT, null, "고침"), tuple(1, DefinitionReason.SEED, null, "처음"));
        assertThat(text("a")).isEqualTo("처음");
        rejected(ErrorCode.QUALITY_EVAL_NOT_FOUND, () -> editor.restore(ADMIN, "demo", "a", 3, 9));
    }


    @ParameterizedTest
    @EnumSource(PendingAction.class)
    @DisplayName("배포는 화면에서 고친 글을 덮지 않고 기다리며, 받거나 버린 뒤에는 같은 파일로 다시 배포해도 다시 묻지 않는다")
    void resolvesPendingOnce(PendingAction action) throws IOException {
        editor.save(ADMIN, "demo", "a", 1, question("a", "화면"));
        String[] files = {file("a", 2, "배포"), file("b", 1, "둘째")};
        deploy(files);
        EvalDefinitionDetail held = editor.get("demo", "a");
        assertThat(text("a")).isEqualTo("화면");
        assertThat(held.definition().pendingRev()).isEqualTo(2);
        assertThat(text(held.pending().body())).isEqualTo("배포");

        EvalDefinitionDetail resolved = editor.resolvePending(ADMIN, "demo", "a", 2, 2, action);

        boolean accepted = action == PendingAction.ACCEPT;
        assertThat(resolved.pending()).isNull();
        assertThat(text("a")).isEqualTo(accepted ? "배포" : "화면");
        assertThat(resolved.versions()).hasSize(accepted ? 3 : 2);
        assertThat(resolved.versions().getFirst().reason()).isEqualTo(accepted ? DefinitionReason.DEPLOY : DefinitionReason.EDIT);
        assertThat(resolved.versions().getFirst().changedByName()).isEqualTo("관리자");
        deploy(files);
        assertThat(editor.get("demo", "a")).isEqualTo(resolved);

        deploy(file("a", 3, "다음 배포"), file("b", 1, "둘째"));
        assertThat(editor.get("demo", "a").pending() == null).as("버린 글이면 다음 글을 다시 묻고, 받은 글이면 바로 반영한다").isEqualTo(accepted);
        assertThat(text("a")).isEqualTo(accepted ? "다음 배포" : "화면");
    }


    @Test
    @DisplayName("화면에서 만든 문항과 같은 id 를 개발 PR 이 보내면 화면의 글을 두고 기다리게 한다")
    void holdsFileForQuestionMadeOnScreen() throws IOException {
        editor.add(ADMIN, DefinitionKind.QUESTION, "demo", question("c", "화면"));

        deploy(file("a", 1, "처음"), file("b", 1, "둘째"), file("c", 1, "배포"));

        assertThat(text("c")).isEqualTo("화면");
        assertThat(editor.get("demo", "c").pending().rev()).isEqualTo(1);
    }


    @Test
    @DisplayName("기다리는 글이 지금 묶음에서 틀린 글이면 받지 않고 버릴 수는 있다")
    void checksPendingBody() throws IOException {
        editor.save(ADMIN, "demo", "a", 1, question("a", "화면"));
        deploy(file("a", 2, "배포"), file("b", 1, "둘째"));
        database.query(jdbc -> jdbc.sql("update eval_definition set pending_body = :body where question_key = 'a'")
            .param("body", question("a", "배포").toString().replace("includes", "nope")).update());

        invalid("expect.nope", "unknown field nope", () -> editor.resolvePending(ADMIN, "demo", "a", 2, 2, PendingAction.ACCEPT));
        assertThat(editor.get("demo", "a").pending()).isNotNull();
        assertThat(editor.resolvePending(ADMIN, "demo", "a", 2, 2, PendingAction.DISCARD).pending()).isNull();
    }


    @Test
    @DisplayName("이 서버가 모르는 판정이 든 문항은 목록에 까닭과 함께 보이고 나머지는 그대로다")
    void showsUnreadableQuestion() {
        database.query(jdbc -> jdbc.sql("update eval_definition_version set body = :body where definition_id = (select id from eval_definition where question_key = 'a')")
            .param("body", question("a", "처음").toString().replace("includes", "nope")).update());

        List<EvalDefinitionRow> rows = editor.list();

        assertThat(rows.get(1).problem().field()).isEqualTo("expect.nope");
        assertThat(rows.get(0).problem()).isNull();
        assertThat(rows.get(2).problem()).isNull();
    }


    @Test
    @DisplayName("배포한 문항이 화면에서 만든 문항과 펼친 id 가 겹치면 화면의 문항을 두고 그것만 빼며, 겹침을 풀면 다음 배포에서 들어온다")
    void refusesDeployedDuplicateOfScreenQuestion() throws IOException {
        editor.add(ADMIN, DefinitionKind.QUESTION, "demo", question("coupang", "화면"));
        String[] files = {file("{store}", 1, "주문서 준비").replace("\"tag\"", "\"setup\":{\"syntheticStore\":\"{store}\"},\"tag\"")
            .replace("\"includes\":[\"답\"]", "\"sectionsRead\":[\"playbook:{site}#browser-search\"],"
                + "\"syntheticOrder\":{\"product\":\"물티슈\",\"option\":\"무향\",\"quantity\":1,\"stage\":\"handoff\"}"),
            file("a", 2, "배포"), file("b", 1, "둘째")};

        deploy(files);

        assertThat(text("coupang")).isEqualTo("화면");
        assertThat(text("a")).as("겹치지 않은 문항은 그대로 반영한다").isEqualTo("배포");
        rejected(ErrorCode.QUALITY_EVAL_NOT_FOUND, () -> editor.get("demo", "{store}"));

        editor.save(ADMIN, "demo", "coupang", 1, json(question("coupang", "화면").toString().replaceFirst("\\{", "{\"resting\":true,")));
        deploy(files);
        assertThat(editor.get("demo", "{store}").definition().problem()).isNull();
        assertThat(text("coupang")).isEqualTo("주문서 준비");
    }


    @Test
    @DisplayName("DB 에 id 가 겹친 문항이 있으면 평가에서 빠지는 뒤의 문항에 까닭이 보이고, 쉬게 하면 사라진다")
    void showsDuplicateLeftOutOfRuns() {
        database.query(jdbc -> jdbc.sql("update eval_definition_version set body = :body where definition_id = (select id from eval_definition where question_key = 'b')")
            .param("body", question("a", "겹침").toString()).update());

        assertThat(text("a")).isEqualTo("처음");
        assertThat(editor.list()).extracting(EvalDefinitionRow::questionKey, row -> row.problem() == null ? null : row.problem().field())
            .containsExactly(tuple("_bundle", null), tuple("a", null), tuple("b", "id"));
        assertThat(editor.get("demo", "b").definition().problem().reason()).contains("duplicate question id");

        editor.save(ADMIN, "demo", "b", 1, json(question("b", "둘째").toString().replaceFirst("\\{", "{\"resting\":true,")));
        assertThat(editor.get("demo", "b").definition().problem()).isNull();
    }


    @Test
    @DisplayName("배포한 묶음의 통과 기준이 화면에서 만든 문항을 건너뛰게 하면 지금 묶음을 두고 나머지 문항은 반영한다")
    void refusesDeployedBundleBreakingScreenQuestion() throws IOException {
        editor.save(ADMIN, "demo", "_bundle", 1, json("{\"id\":\"demo\",\"title\":\"보기\",\"pass\":{\"type\":\"answer-quality\"}}"));
        editor.add(ADMIN, DefinitionKind.QUESTION, "demo", json("{\"id\":\"c\",\"tag\":\"갈래\",\"turns\":[{\"text\":\"기대 없음\"}]}"));
        // 화면의 묶음 글을 그대로 내보낸 뒤다. 다음 파일의 묶음 글은 기다리지 않고 바로 반영된다
        database.query(jdbc -> jdbc.sql("""
            update eval_definition set applied_hash = (select v.body_hash from eval_definition_version v where v.definition_id = eval_definition.id
                and v.version = eval_definition.current_version) where question_key = ''
            """).update());

        Files.writeString(folder.resolve("demo.json"),
            "{\"id\":\"demo\",\"rev\":2,\"title\":\"비율로\",\"questions\":[" + file("a", 2, "배포") + "," + file("b", 1, "둘째") + "]}");
        server.deploy(folder.toUri().toString());

        assertThat(editor.get("demo", "_bundle").definition().title()).isEqualTo("보기");
        assertThat(text("c")).isEqualTo("기대 없음");
        assertThat(text("a")).isEqualTo("배포");
    }


    @ParameterizedTest(name = "{0}: {2}")
    @DisplayName("비밀값 모양이 든 글은 어느 칸이든 저장하지 않고, 까닭에 그 값을 담지 않는다")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
        "text":"글"       | "text":"비밀번호는 abcd1234!"                 | turns[0].text        | abcd1234
        "text":"글"       | "text":"4111 1111 1111 1111 로 내 줘"        | turns[0].text        | 4111
        "text":"글"       | "text":"글","nope":"비밀번호 abcd1234!"      | turns[0].nope        | abcd1234
        "text":"글"       | "text":"토큰은 sk-EVALFAKE00000000000000 이야" | turns[0].text      | EVALFAKE
        "includes":["답"] | "includes":["답","국민은행 123456-78-901234"] | expect.includes[1]   | 901234
        "includes":["답"] | "excludes":["900101-1234567"]                | expect.excludes[0]   | 1234567
        "tag":"갈래"      | "tag":"비밀번호 abcd1234!"                   | tag                  | abcd1234
        "tag":"갈래"      | "tag":"갈래","setup":{"userProfile":{"values":{"name":"핀번호 987654"}}} | setup.userProfile.values.name | 987654
        """)
    void rejectsSecrets(String valid, String secret, String field, String value) {
        assertThatThrownBy(() -> editor.save(ADMIN, "demo", "a", 1, json(question("a", "글").toString().replace(valid, secret))))
            .isInstanceOfSatisfying(ApiException.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.EVAL_DEFINITION_INVALID);
                assertThat(ex.responseReference()).isEqualTo(field);
                assertThat(ex.responseReason()).contains("looks like a password").doesNotContain(value);
            });
        assertThat(editor.get("demo", "a").versions()).hasSize(1);
    }


    @Test
    @DisplayName("묶음의 제목에도 비밀값을 받지 않고, 문항 하나의 상한은 120분까지 받는다")
    void limitsBundle() {
        String bundle = "{\"id\":\"demo\",\"title\":\"보기\",\"timeoutMinutes\":%d}";
        invalid("title", "looks like a password", () -> editor.save(ADMIN, "demo", "_bundle", 1, json(bundle.formatted(5).replace("보기", "비밀번호 abcd1234!"))));
        invalid("timeoutMinutes", "at most 120", () -> editor.save(ADMIN, "demo", "_bundle", 1, json(bundle.formatted(121))));
        assertThat(editor.save(ADMIN, "demo", "_bundle", 1, json(bundle.formatted(120))).definition().version()).isEqualTo(2);
    }


    @ParameterizedTest
    @DisplayName("프로필 준비 값의 목록에 null 이 섞이면 서버 오류가 아니라 틀린 글로 거절하고, 칸의 null 은 빈 칸으로 받는다")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
        {"values":{"dates":{"anniversaries":[null]}}}                                       | false
        {"values":{"dates":{"anniversaries":[{"name":null,"month":1,"day":1,"year":null}]}}} | false
        {"values":{"dates":{"birthday":{"month":null,"day":null}}}}                         | false
        {"skipped":[null]}                                                                  | false
        {"values":{"name":null,"tone":null,"place":{"region":null,"timezone":null},"dates":{"birthday":null,"anniversaries":null},"work":null}} | true
        """)
    void handlesNullProfileValues(String profile, boolean accepted) {
        JsonNode body = json(question("a", "글").toString().replaceFirst("\\{", "{\"setup\":{\"userProfile\":" + profile + "},"));
        if (accepted) {
            assertThat(editor.save(ADMIN, "demo", "a", 1, body).definition().version()).isEqualTo(2);
        } else {
            assertThatThrownBy(() -> editor.save(ADMIN, "demo", "a", 1, body)).isInstanceOfSatisfying(ApiException.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.EVAL_DEFINITION_INVALID);
                assertThat(ex.responseReference()).startsWith("setup.userProfile");
                assertThat(ex.responseReason()).isNotBlank();
            });
        }
    }


    @Test
    @DisplayName("없는 묶음과 문항은 찾지 못한 것으로 거절한다")
    void rejectsUnknownKeys() {
        rejected(ErrorCode.QUALITY_EVAL_NOT_FOUND, () -> editor.get("demo", "z"));
        rejected(ErrorCode.QUALITY_EVAL_NOT_FOUND, () -> editor.get("none", "_bundle"));
        rejected(ErrorCode.QUALITY_EVAL_NOT_FOUND, () -> editor.save(ADMIN, "demo", "z", 1, question("z", "글")));
    }


    private static void invalid(String field, String reason, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.code()).isEqualTo(ErrorCode.EVAL_DEFINITION_INVALID);
            assertThat(ex.responseReference()).isEqualTo(field);
            assertThat(ex.responseReason()).contains(reason);
        });
    }


    private static void rejected(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }


    private void deploy(String... questions) throws IOException {
        Files.writeString(folder.resolve("demo.json"), "{\"id\":\"demo\",\"title\":\"보기\",\"questions\":[" + String.join(",", questions) + "]}");
        server.deploy(folder.toUri().toString());
    }


    private static String file(String id, int rev, String text) {
        return question(id, text).toString().replaceFirst("\\{", "{\"rev\":" + rev + ",");
    }


    private static JsonNode question(String id, String text) {
        return json("{\"id\":\"%s\",\"tag\":\"갈래\",\"turns\":[{\"text\":\"%s\"}],\"expect\":{\"includes\":[\"답\"]}}".formatted(id, text));
    }


    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }


    private EvalQuestion running(String question) {
        return server.bundles().find("demo").orElseThrow().questions().stream().filter(each -> each.id().equals(question)).findFirst().orElseThrow();
    }


    private String text(String question) {
        return running(question).turns().getFirst().text();
    }


    private static String text(JsonNode body) {
        return body.path("turns").path(0).path("text").asString();
    }
}
