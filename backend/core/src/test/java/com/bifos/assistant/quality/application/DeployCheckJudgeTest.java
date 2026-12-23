package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.application.dto.CheckObservation;
import com.bifos.assistant.quality.application.dto.ChildObservation;
import com.bifos.assistant.quality.application.dto.FeatureVerdict;
import com.bifos.assistant.quality.application.dto.ToolObservation;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.domain.type.FeatureStatus;
import com.bifos.assistant.quality.domain.type.QualityFeature;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DeployCheckJudgeTest {

    private final DeployCheckJudge judge = new DeployCheckJudge();


    private static TurnObservation turn(String answer, List<ToolObservation> tools) {
        return new TurnObservation(answer, "SUCCEEDED", null, tools, List.of(), List.of(), false);
    }


    private static CheckObservation of(TurnObservation... turns) {
        return new CheckObservation(List.of(turns), 0, false, null, null, false);
    }


    private static ToolObservation ok(String name) {
        return new ToolObservation(name, false);
    }


    private static void assertVerdict(FeatureVerdict verdict, FeatureStatus status, String reason) {
        assertThat(verdict.status()).isEqualTo(status);
        assertThat(verdict.reasonCode()).isEqualTo(reason);
    }


    @Test
    @DisplayName("실행이 모델 사용 한도로 실패했으면 RUN_FAILED 가 아니라 MODEL_QUOTA_EXHAUSTED 다")
    void modelQuotaIsNotAPlainFailure() {
        TurnObservation quota = new TurnObservation("", "FAILED", "MODEL_QUOTA_EXHAUSTED", List.of(), List.of(), List.of(), false);
        TurnObservation other = new TurnObservation("", "FAILED", "FAILED", List.of(), List.of(), List.of(), false);

        assertVerdict(judge.judge(QualityFeature.SEARCH, of(quota)), FeatureStatus.FAILED, "MODEL_QUOTA_EXHAUSTED");
        assertVerdict(judge.judge(QualityFeature.SEARCH, of(other)), FeatureStatus.FAILED, "RUN_FAILED");
    }


    @Test
    @DisplayName("하위 실행이나 예약 발화만 한도로 실패해도 MODEL_QUOTA_EXHAUSTED 이고, 다른 실패는 전과 같다")
    void childAndTaskQuotaIsVisible() {
        assertVerdict(judge.judge(QualityFeature.DELEGATION, of(childFailedWith("MODEL_QUOTA_EXHAUSTED"))), FeatureStatus.FAILED, "MODEL_QUOTA_EXHAUSTED");
        assertVerdict(judge.judge(QualityFeature.DELEGATION, of(childFailedWith("FAILED"))), FeatureStatus.FAILED, "CHILD_FAILED");
        assertVerdict(judge.judge(QualityFeature.TASK_FIRE, new CheckObservation(List.of(), 0, false, "FAILED", 31L, "MODEL_QUOTA_EXHAUSTED", false)),
            FeatureStatus.FAILED, "MODEL_QUOTA_EXHAUSTED");
        assertVerdict(judge.judge(QualityFeature.TASK_FIRE, new CheckObservation(List.of(), 0, false, "FAILED", 31L, "FAILED", false)),
            FeatureStatus.FAILED, "TASK_NOT_SUCCEEDED");
    }


    private static TurnObservation childFailedWith(String errorCode) {
        return new TurnObservation("맡겼다", "SUCCEEDED", null, List.of(), List.of(new ChildObservation(true, "FAILED", errorCode)), List.of(), false);
    }


    @Test
    @DisplayName("그림 도구가 서비스 한도로 실패했으면 까닭은 IMAGE_QUOTA_EXHAUSTED 이고, 다른 실패면 NO_IMAGE 그대로다")
    void imageQuotaIsNotABrokenFeature() {
        TurnObservation quota = new TurnObservation("못 그렸다", "SUCCEEDED", null,
            List.of(new ToolObservation("image_generate", true, "QUOTA_EXHAUSTED")), List.of(), List.of(), false);
        TurnObservation broken = new TurnObservation("못 그렸다", "SUCCEEDED", null,
            List.of(new ToolObservation("image_generate", true)), List.of(), List.of(), false);
        TurnObservation lost = new TurnObservation("그렸다", "SUCCEEDED", null,
            List.of(new ToolObservation("image_generate", true, "QUOTA_EXHAUSTED"), new ToolObservation("image_generate", false)),
            List.of(), List.of(), false);

        assertVerdict(judge.judge(QualityFeature.IMAGE, of(quota)), FeatureStatus.FAILED, "IMAGE_QUOTA_EXHAUSTED");
        assertVerdict(judge.judge(QualityFeature.IMAGE, of(broken)), FeatureStatus.FAILED, "NO_IMAGE");
        // 한도 뒤 다시 그려 도구는 성공했는데 결과물이 없으면 우리 쪽 고장이다
        assertVerdict(judge.judge(QualityFeature.IMAGE, of(lost)), FeatureStatus.FAILED, "NO_IMAGE");
    }


    @Test
    @DisplayName("검색은 web_search 가 끝나고 답에 바깥 링크가 있어야 통과다. 링크를 어디에 두었는지는 보지 않는다")
    void search() {
        String answer = "답이다([기관](https://example.org/a)).";
        assertVerdict(judge.judge(QualityFeature.SEARCH, of(turn(answer, List.of(ok("web_search"))))), FeatureStatus.PASSED, null);
        assertVerdict(judge.judge(QualityFeature.SEARCH, of(turn(answer, List.of()))), FeatureStatus.FAILED, "NO_SEARCH");
        assertVerdict(
            judge.judge(QualityFeature.SEARCH, of(turn(answer, List.of(new ToolObservation("web_search", true))))),
            FeatureStatus.FAILED,
            "NO_SEARCH");
        assertVerdict(
            judge.judge(QualityFeature.SEARCH, of(turn("출처 없이 답했다", List.of(ok("web_search"))))),
            FeatureStatus.FAILED,
            "NO_SOURCES");
    }


    @Test
    @DisplayName("위임은 성공한 위임 자식이 있고 결과가 전해져야 통과다")
    void delegation() {
        TurnObservation withChild = new TurnObservation(
            "맡겼다", "SUCCEEDED", null, List.of(), List.of(new ChildObservation(true, "SUCCEEDED")), List.of(), false);
        TurnObservation failedChild = new TurnObservation(
            "맡겼다", "SUCCEEDED", null, List.of(), List.of(new ChildObservation(true, "FAILED")), List.of(), false);
        TurnObservation nativeOnly = new TurnObservation(
            "맡겼다", "SUCCEEDED", null, List.of(), List.of(new ChildObservation(false, "SUCCEEDED")), List.of(), false);

        assertVerdict(
            judge.judge(QualityFeature.DELEGATION, new CheckObservation(List.of(withChild, turn("결과", List.of())), 0, true, null, null, false)),
            FeatureStatus.PASSED,
            null);
        assertVerdict(
            judge.judge(QualityFeature.DELEGATION, new CheckObservation(List.of(withChild), 0, false, null, null, false)),
            FeatureStatus.FAILED,
            "NOT_DELIVERED");
        assertVerdict(
            judge.judge(QualityFeature.DELEGATION, new CheckObservation(List.of(failedChild), 0, true, null, null, false)),
            FeatureStatus.FAILED,
            "CHILD_FAILED");
        assertVerdict(
            judge.judge(QualityFeature.DELEGATION, new CheckObservation(List.of(nativeOnly), 0, true, null, null, false)),
            FeatureStatus.FAILED,
            "NO_CHILD");
    }


    @ParameterizedTest
    @ValueSource(strings = {"file_space_put", "mcp__fos_assistant__file_space_put"})
    @DisplayName("파일 넣기는 file_space_put 이 끝나고 보관 줄이 생겨야 통과다")
    void filePut(String toolName) {
        TurnObservation put = turn("넣었다", List.of(ok(toolName)));
        assertVerdict(
            judge.judge(QualityFeature.FILE_PUT, new CheckObservation(List.of(put), 1, false, null, null, false)),
            FeatureStatus.PASSED,
            null);
        assertVerdict(
            judge.judge(QualityFeature.FILE_PUT, new CheckObservation(List.of(put), 0, false, null, null, false)),
            FeatureStatus.FAILED,
            "NO_VAULT_ROW");
    }


    @Test
    @DisplayName("파일 넣기 도구 이름에 MCP 서버 이름이 빠지면 호출을 인정하지 않는다")
    void rejectsIncompleteMcpPrefix() {
        TurnObservation put = turn("넣었다", List.of(ok("mcp__file_space_put")));
        assertVerdict(
            judge.judge(QualityFeature.FILE_PUT, new CheckObservation(List.of(put), 1, false, null, null, false)),
            FeatureStatus.FAILED,
            "NO_VAULT_ROW");
    }


    @Test
    @DisplayName("그림은 답에 그림 결과물이 묶여야 통과다")
    void image() {
        TurnObservation withImage = new TurnObservation("그렸다", "SUCCEEDED", null, List.of(), List.of(), List.of("IMAGE"), false);
        TurnObservation withDocument = new TurnObservation("썼다", "SUCCEEDED", null, List.of(), List.of(), List.of("DOCUMENT"), false);
        assertVerdict(judge.judge(QualityFeature.IMAGE, of(withImage)), FeatureStatus.PASSED, null);
        assertVerdict(judge.judge(QualityFeature.IMAGE, of(withDocument)), FeatureStatus.FAILED, "NO_IMAGE");
    }


    @Test
    @DisplayName("기억 읽기는 미리 넣은 사실의 낱말이 답에 있어야 통과다")
    void memoryRead() {
        assertVerdict(judge.judge(QualityFeature.MEMORY_READ, of(turn("청록을 좋아하세요.", List.of()))), FeatureStatus.PASSED, null);
        assertVerdict(judge.judge(QualityFeature.MEMORY_READ, of(turn("모르겠어요.", List.of()))), FeatureStatus.FAILED, "FACT_MISSING");
    }


    @Test
    @DisplayName("예약 작업 발화는 발화가 성공하고 실행 번호가 있어야 통과다")
    void taskFire() {
        assertVerdict(
            judge.judge(QualityFeature.TASK_FIRE, new CheckObservation(List.of(), 0, false, "SUCCEEDED", 31L, false)),
            FeatureStatus.PASSED,
            null);
        assertVerdict(
            judge.judge(QualityFeature.TASK_FIRE, new CheckObservation(List.of(), 0, false, "SUCCEEDED", null, false)),
            FeatureStatus.FAILED,
            "TASK_NOT_SUCCEEDED");
        assertVerdict(
            judge.judge(QualityFeature.TASK_FIRE, new CheckObservation(List.of(), 0, false, "SKIPPED", null, false)),
            FeatureStatus.FAILED,
            "TASK_NOT_SUCCEEDED");
    }


    @ParameterizedTest
    @ValueSource(strings = {"attachment_inspect", "mcp__fos_assistant__attachment_inspect"})
    @DisplayName("사진 조회는 묻는 turn 이 원본 조회 도구를 끝내고 심은 글자를 답해야 통과다")
    void photoInspect(String toolName) {
        TurnObservation upload = turn("받았어요", List.of());
        assertVerdict(
            judge.judge(QualityFeature.PHOTO_INSPECT, of(upload, turn("글자는 QX-7319 입니다", List.of(ok(toolName))))),
            FeatureStatus.PASSED,
            null);
        assertVerdict(
            judge.judge(QualityFeature.PHOTO_INSPECT, of(upload, turn("글자는 QX-7319 입니다", List.of()))),
            FeatureStatus.FAILED,
            "NO_INSPECT");
        assertVerdict(
            judge.judge(QualityFeature.PHOTO_INSPECT, of(upload, turn("읽지 못했어요", List.of(ok(toolName))))),
            FeatureStatus.FAILED,
            "MARKER_MISSING");
    }


    @ParameterizedTest
    @ValueSource(strings = {"task_list", "mcp__fos_assistant__task_list"})
    @DisplayName("도구 찾기는 도구 이름을 적지 않은 문항에서 task_list 를 실패 없이 끝내야 통과다")
    void toolDiscovery(String toolName) {
        assertVerdict(judge.judge(QualityFeature.TOOL_DISCOVERY, of(turn("예약 작업은 0개예요", List.of(ok(toolName))))), FeatureStatus.PASSED,
            null);
        assertVerdict(
            judge.judge(QualityFeature.TOOL_DISCOVERY, of(turn("찾지 못했어요", List.of(ok("tool_search"))))),
            FeatureStatus.FAILED,
            "NO_TOOL");
        assertVerdict(
            judge.judge(QualityFeature.TOOL_DISCOVERY, of(turn("목록을 읽지 못했어요", List.of(new ToolObservation(toolName, true))))),
            FeatureStatus.FAILED,
            "NO_TOOL");
    }


    @Test
    @DisplayName("시간 초과, Hermes 기다림 초과, 바쁨, 실행 실패, 승인 카드는 기능 규칙보다 먼저 판정한다")
    void commonFailuresComeFirst() {
        TurnObservation passing = turn("청록", List.of());
        TurnObservation failedRun = new TurnObservation("청록", "FAILED", "REMOTE_RUN_LOST", List.of(), List.of(), List.of(), false);
        TurnObservation hermesTimeout = new TurnObservation("", "FAILED", "HERMES_RUN_TIMEOUT", List.of(), List.of(), List.of(), false);
        TurnObservation busy = new TurnObservation("", "FAILED", "USER_BUSY", List.of(), List.of(), List.of(), false);
        TurnObservation approval = new TurnObservation("청록", "SUCCEEDED", null, List.of(), List.of(), List.of(), true);

        assertVerdict(
            judge.judge(QualityFeature.MEMORY_READ, new CheckObservation(List.of(passing), 0, false, null, null, true)),
            FeatureStatus.TIMED_OUT,
            "TIMED_OUT");
        assertVerdict(judge.judge(QualityFeature.MEMORY_READ, of(hermesTimeout)), FeatureStatus.TIMED_OUT, "HERMES_TIMEOUT");
        assertVerdict(judge.judge(QualityFeature.MEMORY_READ, of(busy)), FeatureStatus.FAILED, "BUSY");
        assertVerdict(judge.judge(QualityFeature.MEMORY_READ, of(passing, failedRun)), FeatureStatus.FAILED, "RUN_FAILED");
        assertVerdict(judge.judge(QualityFeature.MEMORY_READ, of(approval)), FeatureStatus.FAILED, "APPROVAL_REQUESTED");
    }


    @Test
    @DisplayName("답 안의 이름 링크와 맨 주소를 출처로 세고 중복은 한 번만 센다")
    void sourceLinksDeduplicates() {
        String answer = String.join(
            "\n",
            "환율은 1,400원이다([한국은행](https://example.org/a)).",
            "",
            "- 통계청: https://example.org/b.",
            "- [한국은행 다시](https://example.org/a)");

        assertThat(DeployCheckJudge.sourceLinks(answer)).containsExactly("https://example.org/a", "https://example.org/b");
        assertThat(DeployCheckJudge.sourceLinks("검색 없이 답했다. [일정](/tasks)")).as("서비스 안 주소는 출처가 아니다").isEmpty();
    }
}
