package com.bifos.assistant.quality.question.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.bifos.assistant.quality.question.domain.EvalDefinition;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.EvalTestDatabase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 설계의 반영 표를 줄마다 본다(docs/features/admin/admin-eval-service/design.md 의 「개발 PR 의 문항이 들어가는 길」). */
@ExtendWith(OutputCaptureExtension.class)
class EvalDefinitionDeployTest {

    private static final String WARN = " WARN ";

    @TempDir
    Path folder;

    private final EvalDatabase database = EvalTestDatabase.connected();
    private final DeployedBundles server = DeployedBundles.on(database);


    @BeforeEach
    void seed() throws IOException {
        deploy(question("a", 1, "처음"), question("b", 1, "둘째"));
    }


    @AfterEach
    void close() {
        database.destroy();
    }


    @Test
    @DisplayName("빈 DB 는 파일의 묶음과 문항을 모두 첫 버전으로 채우고, 같은 파일로 다시 띄우면 바뀌는 것도 경고도 없다")
    void seedsEmptyDatabase(CapturedOutput output) throws IOException {
        assertThat(reasons()).containsExactly("SEED", "SEED", "SEED");
        assertThat(runnable()).extracting(EvalQuestion::id).containsExactly("a", "b");
        assertThat(runnable()).extracting(EvalQuestion::definitionVersion).containsOnly(1);

        restartChangesNothing(output, question("a", 1, "처음"), question("b", 1, "둘째"));
    }


    @Test
    @DisplayName("DB 에 없는 문항은 배포가 더한 것으로 넣고 파일의 자리에 둔다")
    void addsNewQuestion(CapturedOutput output) throws IOException {
        String[] files = {question("a", 1, "처음"), question("c", 1, "새 문항"), question("b", 1, "둘째")};
        deploy(files);

        assertThat(reasons()).containsExactly("SEED", "SEED", "SEED", "DEPLOY");
        assertThat(runnable()).extracting(EvalQuestion::id).containsExactly("a", "c", "b");
        restartChangesNothing(output, files);
    }


    @Test
    @DisplayName("rev 를 올린 글은 새 버전이 되고, 앞 이미지로 되돌려도 글과 버전과 순서가 그대로다")
    void deploysNewRevAndSurvivesRollback(CapturedOutput output) throws IOException {
        String[] files = {question("b", 1, "둘째"), question("a", 2, "고침")};
        deploy(files);

        assertThat(text("a")).isEqualTo("고침");
        assertThat(stored("a").currentVersion()).isEqualTo(2);
        restartChangesNothing(output, files);

        restartChangesNothing(output, question("a", 1, "처음"), question("b", 1, "둘째"));
        assertThat(text("a")).isEqualTo("고침");
        assertThat(runnable()).extracting(EvalQuestion::id).containsExactly("b", "a");
    }


    @Test
    @DisplayName("화면에서 고친 글을 그대로 내보낸 파일이면 새 버전을 만들지 않고 반영한 것으로만 적는다")
    void marksExportedBodyApplied(CapturedOutput output) throws IOException {
        editOnScreen("a", "화면");
        String[] files = {question("a", 2, "화면"), question("b", 1, "둘째")};
        deploy(files);

        assertThat(stored("a").currentVersion()).isEqualTo(2);
        assertThat(stored("a").appliedRev()).isEqualTo(2);
        assertThat(stored("a").edited()).isFalse();
        restartChangesNothing(output, files);

        deploy(question("a", 3, "다음"), question("b", 1, "둘째"));
        assertThat(text("a")).as("다시 화면에서 고친 것이 아니다").isEqualTo("다음");
    }


    @Test
    @DisplayName("화면에서 따로 고친 문항은 화면의 글로 돌고 파일의 글을 기다리게 두며, 앞 이미지로 되돌려도 기다리는 글이 그대로다")
    void holdsConflictingBody(CapturedOutput output) throws IOException {
        editOnScreen("a", "화면");
        String[] files = {question("a", 3, "배포"), question("b", 1, "둘째")};
        deploy(files);

        assertThat(text("a")).isEqualTo("화면");
        EvalDefinition held = stored("a");
        assertThat(held.appliedRev()).as("기다리게 둔 것은 반영한 것이 아니다").isEqualTo(1);
        assertThat(held.pendingRev()).isEqualTo(3);
        assertThat(held.pendingHash()).isEqualTo(body("a", "배포").hash());
        restartChangesNothing(output, files);
        restartChangesNothing(output, question("a", 2, "앞 배포"), question("b", 1, "둘째"));

        deploy(question("a", 4, "화면"), question("b", 1, "둘째"));
        assertThat(stored("a").pendingRev()).as("반영한 뒤에는 앞선 글이 기다리지 않는다").isZero();
    }


    @Test
    @DisplayName("같은 rev 인데 글이 다르면 글을 바꾸지 않고 경고를 남긴다")
    void warnsSameRevOtherBody(CapturedOutput output) throws IOException {
        deploy(question("a", 1, "몰래 고침"), question("b", 1, "둘째"));

        assertThat(text("a")).isEqualTo("처음");
        assertThat(output).contains("같은 번호의 다른 글").contains("question=a");
    }


    @Test
    @DisplayName("파일에서 사라진 문항은 그대로 돌고, resting 을 적고 rev 를 올리면 쉰다")
    void restsInsteadOfRemoving() throws IOException {
        deploy(question("a", 1, "처음"));
        assertThat(runnable()).extracting(EvalQuestion::id).containsExactly("a", "b");

        deploy(question("a", 1, "처음"), question("b", 2, "둘째").replace("\"tag\"", "\"resting\":true,\"tag\""));
        assertThat(runnable()).extracting(EvalQuestion::id).containsExactly("a");
        assertThat(stored("b").currentVersion()).isEqualTo(2);
    }


    @Test
    @DisplayName("검사에 걸린 문항과 읽지 못한 파일만 빼고 나머지를 반영한다")
    void skipsOnlyInvalid(CapturedOutput output) throws IOException {
        Files.writeString(folder.resolve("broken.json"), "{");
        deploy(question("a", 2, "고침"), question("b", 2, "둘째").replace("includes", "모르는판정"));

        assertThat(text("a")).isEqualTo("고침");
        assertThat(text("b")).isEqualTo("둘째");
        assertThat(stored("b").appliedRev()).isEqualTo(1);
        assertThat(output).contains("모르는판정").contains("broken.json");
    }


    @Test
    @DisplayName("rev 가 틀렸거나 id 가 없거나 겹친 문항만 빼고 같은 파일의 나머지를 반영한다")
    void skipsOnlyUnreadableQuestions(CapturedOutput output) throws IOException {
        deploy(question("a", 0, "틀린 번호"), question("b", 2, "고침"), question("b", 3, "겹침"), question("", 1, "이름 없음"), question("c", 1, "새 문항"));

        assertThat(text("a")).isEqualTo("처음");
        assertThat(text("b")).isEqualTo("고침");
        assertThat(text("c")).isEqualTo("새 문항");
        assertThat(output).contains("a rev must be a positive integer").contains("duplicate question id b").contains("a question has no id");
    }


    @Test
    @DisplayName("판매처마다 펼친 뒤에 id 가 겹치는 문항은 반영하지 않고, 겹친 글이 DB 에 있으면 뒤의 것만 건너뛴다")
    void rejectsDuplicatesAfterExpanding(CapturedOutput output) throws IOException {
        String template = storeQuestion("order-{store}", 1, "{store}");
        String single = storeQuestion("order-coupang", 1, "coupang");
        deploy(question("a", 1, "처음"), question("b", 1, "둘째"), template, single);

        assertThat(runnable()).extracting(EvalQuestion::id).containsExactly("a", "b");
        assertThat(output).contains("duplicate question id after expanding order-{store}").contains("duplicate question id after expanding order-coupang");

        deploy(question("a", 1, "처음"), question("b", 1, "둘째"), template);
        deploy(question("a", 1, "처음"), question("b", 1, "둘째"), single);
        assertThat(runnable()).extracting(EvalQuestion::id).contains("a", "b", "order-coupang").doesNotHaveDuplicates();

        deploy(question("a", 1, "처음"), question("b", 1, "둘째"), template.replace("\"rev\":1", "\"rev\":2,\"resting\":true"), single);
        assertThat(runnable()).extracting(EvalQuestion::id).containsExactly("a", "b", "order-coupang");
    }


    private static String storeQuestion(String id, int rev, String store) {
        return """
            {"id":"%s","rev":%d,"tag":"주문","turns":[{"text":"담아 줘"}],"setup":{"syntheticStore":"%s"},
             "expect":{"syntheticOrder":{"product":"시험 상품","option":"기본","quantity":1,"stage":"handoff"},"sectionsRead":["playbook:%s#browser-order"]}}
            """.formatted(id, rev, store, store.equals("{store}") ? "{site}" : store);
    }


    @Test
    @DisplayName("이 서버가 모르는 판정이 든 문항이 DB 에 있으면 그 문항만 건너뛴다")
    void skipsUnknownExpectInDatabase(CapturedOutput output) {
        store("a", DefinitionBody.read(question("a", 1, "앞날").replace("\"rev\":1,", "").replace("includes", "앞날의판정")));

        assertThat(runnable()).extracting(EvalQuestion::id).containsExactly("b");
        assertThat(output).contains("앞날의판정");
    }


    @Test
    @DisplayName("로컬 전용 문항은 DB 에 두되 평가가 고르지 않고, 묶음의 제목은 돌 문항이 없어도 읽는다")
    void keepsLocalQuestionsOutOfRuns() throws IOException {
        Files.writeString(folder.resolve("only-local.json"),
            "{\"id\":\"only-local\",\"title\":\"로컬 묶음\",\"questions\":[" + question("x", 1, "로컬").replace("\"tag\"", "\"local\":true,\"tag\"") + "]}");
        deploy(question("a", 1, "처음"), question("b", 1, "둘째"));

        assertThat(server.store().findAll("only-local")).hasSize(2);
        assertThat(server.bundles().find("only-local")).isEmpty();
        assertThat(server.bundles().titles()).containsEntry("only-local", "로컬 묶음").containsEntry("demo", "보기");
    }


    /** 같은 이미지로 다시 띄운다. 평가 DB 의 줄이 그대로이고 새 경고가 없어야 한다. */
    private void restartChangesNothing(CapturedOutput output, String... questions) throws IOException {
        List<EvalDefinition> before = server.store().findAll();
        List<String> versions = reasons();
        int logged = output.getAll().length();
        deploy(questions);
        assertThat(server.store().findAll()).isEqualTo(before);
        assertThat(reasons()).isEqualTo(versions);
        assertThat(output.getAll().substring(logged)).doesNotContain(WARN);
    }


    private void deploy(String... questions) throws IOException {
        Files.writeString(folder.resolve("demo.json"), "{\"id\":\"demo\",\"title\":\"보기\",\"questions\":[" + String.join(",", questions) + "]}");
        server.deploy(folder.toUri().toString());
    }


    private static String question(String id, int rev, String text) {
        return "{\"id\":\"%s\",\"rev\":%d,\"tag\":\"갈래\",\"turns\":[{\"text\":\"%s\"}],\"expect\":{\"includes\":[\"답\"]}}".formatted(id, rev, text);
    }


    private static DefinitionBody body(String id, String text) {
        return DefinitionBody.read(question(id, 1, text).replace("\"rev\":1,", ""));
    }


    /** 편집 화면이 하는 일이다. 새 버전을 더하고 반영한 번호와 해시는 그대로 둔다. */
    private void editOnScreen(String question, String text) {
        store(question, body(question, text));
    }


    private void store(String question, DefinitionBody body) {
        EvalDefinition before = stored(question);
        database.query(jdbc -> jdbc.sql("""
            insert into eval_definition_version (definition_id, version, body, body_hash, reason, created_at)
            values (:id, :version, :body, :hash, 'EDIT', current_timestamp)
            """).param("id", before.id()).param("version", before.currentVersion() + 1).param("body", body.json()).param("hash", body.hash()).update());
        database.query(jdbc -> jdbc.sql("update eval_definition set current_version = current_version + 1 where id = :id").param("id", before.id()).update());
    }


    private EvalDefinition stored(String question) {
        return server.store().findAll("demo").stream().filter(found -> found.question().equals(question)).findFirst().orElseThrow();
    }


    private List<EvalQuestion> runnable() {
        return server.bundles().find("demo").orElseThrow().questions();
    }


    private String text(String question) {
        return runnable().stream().filter(found -> found.id().equals(question)).findFirst().orElseThrow().turns().getFirst().text();
    }


    private List<String> reasons() {
        return database.query(jdbc -> jdbc.sql("select reason from eval_definition_version order by id").query(String.class).list());
    }
}
