package com.bifos.assistant.proactive.check.briefing.application;

import static org.assertj.core.api.Assertions.assertThat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Block;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Kind;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.ResultBlock;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.ResultItem;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.BriefingResumeJudge;
import com.bifos.assistant.task.application.BriefingResumeRecords;
import com.bifos.assistant.task.application.BriefingStops;
import com.bifos.assistant.task.application.BriefingWebReads;
import com.bifos.assistant.task.application.WatchResume;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class BriefingStopLinesTest {
    private static final Instant STOPPED = Instant.parse("2026-12-04T06:02:00Z");
    private static final Stop LOGIN = stop("r1", "장보기 주문", "장보기 사이트 로그인");
    private static final Stop ASK = stop("r2", "여행 날짜 정하기", "날짜");
    private static final List<Stop> STOPS = List.of(LOGIN, ASK);


    @Test
    @DisplayName("서버가 채운 멈춘 일 줄은 모델에 준 자리의 주소를 쓰고, 가장 긴 등록 도메인도 자르지 않는다")
    void fallbackKeepsAddress() {
        String address = "a".repeat(63) + ".co.kr";
        Stop stop = new Stop("r1", "장보기", "네이버 (" + address + ") 로그인", STOPPED, true, List.of("action:r1"), "action:r1", 1L, "answer:r1");

        String line = BriefingAnswerLines.defaultStop(stop);
        ResultItem item = AnswerBlocks.parseResult("<result title=\"오늘\">\n" + line + "\n</result>").orElseThrow().items().getFirst();

        assertThat(item.note()).contains("(" + address + ")");
        assertThat(item.note()).endsWith("에서 멈췄어요");
    }


    @Test
    @DisplayName("모델이 지시를 지킨 답은 그대로다")
    void keepsCompliantAnswer() {
        String answer = String.join("\n",
            "좋은 아침이에요.",
            "<result title=\"오늘\">",
            "<item emoji=\"⏸\" note=\"로그인을 기다려요\" resume=\"r1\">장보기</item>",
            "<item emoji=\"⏸\" note=\"날짜를 골라 주세요\" resume=\"r2\">여행</item>",
            "<item note=\"오후 3시\">치과</item>",
            "</result>");

        assertThat(apply(answer, STOPS, "")).isEqualTo(answer);
    }


    @Test
    @DisplayName("뒤에 쓴 멈춘 일은 그 자리에 두고 빠뜨린 일은 끝에 채운다")
    void keepsStopLinePlaceAndFillsMissingAtEnd() {
        String answer = String.join("\n",
            "좋은 아침이에요.",
            "<result title=\"오늘\">",
            "<item note=\"오후 3시\">치과</item>",
            "<item emoji=\"⏸\" note=\"날짜를 골라 주세요\" resume=\"r2\" value=\"1\">여행</item>",
            "</result>");

        List<ResultItem> items = firstLines(apply(answer, STOPS, "")).items();

        assertThat(items).extracting(ResultItem::label).containsExactly("치과", "여행", "장보기 주문");
        assertThat(items.getLast().note()).isEqualTo("장보기 사이트 로그인에서 멈췄어요");
        assertThat(items.getLast().attributes()).containsEntry("resume", "r1");
        assertThat(items.get(1).value()).as("모델 줄의 값 칸은 뺀다").isNull();
    }


    @Test
    @DisplayName("줄 목록이 없고 블록과 코드 펜스가 닫혔으면 답 끝에 목록을 만든다")
    void addsBlockWhenMissing() {
        String plain = "좋은 아침이에요.\n오늘은 일정이 없어요.";
        String coded = "좋은 아침이에요.\n```\n<result title=\"예시\">\n<item>예시</item>\n</result>\n```";

        for (String answer : List.of(plain, coded)) {
            String fixed = apply(answer, STOPS, "");
            assertThat(fixed).startsWith(answer + "\n\n<result title=\"멈춘 일\">");
            assertThat(firstLines(fixed).items()).extracting(ResultItem::label).containsExactly("장보기 주문", "여행 날짜 정하기");
        }
    }


    @Test
    @DisplayName("닫히지 않은 결과 블록, 선택 카드, 코드 펜스 앞에 새 목록을 둔다")
    void addsBlockBeforeUnclosedContent() {
        for (String open : List.of("<result title=\"미완성\">", "<ask>", "```java", "~~~~")) {
            String answer = "좋은 아침이에요.\n" + open + "\n끝나지 않은 예시";
            String fixed = apply(answer, STOPS, "");
            assertThat(fixed).startsWith("좋은 아침이에요.\n\n<result title=\"멈춘 일\">").endsWith(open + "\n끝나지 않은 예시");
            assertThat(firstLines(fixed).items()).extracting(ResultItem::label).containsExactly("장보기 주문", "여행 날짜 정하기");
        }
    }


    @Test
    @DisplayName("모르는 번호는 속성만 지우고 같은 번호의 둘째 줄은 버린다")
    void dropsUnknownAndDuplicateNumbers() {
        String answer = String.join("\n",
            "<result title=\"오늘\">",
            "<item resume=\"r9\">치과</item>",
            "<item resume=\"r1\">장보기 하나</item>",
            "<item resume=\"r1\">장보기 둘</item>",
            "</result>");

        List<ResultItem> items = firstLines(apply(answer, STOPS, "")).items();

        assertThat(items).extracting(ResultItem::label).containsExactly("치과", "장보기 하나", "여행 날짜 정하기");
        assertThat(items.getFirst().attributes()).doesNotContainKey("resume");
    }


    @Test
    @DisplayName("멈춘 일의 값 칸을 지워 그 줄을 두고 앞의 영수증에는 섞지 않는다")
    void keepsStopLineWithoutValueAndSkipsReceipt() {
        String answer = String.join("\n",
            "이번 달 지출이에요.",
            "<result title=\"지출\" total=\"3,000원\">",
            "<item value=\"3,000원\">교통</item>",
            "</result>",
            "<result title=\"멈춘 일\">",
            "<item resume=\"r1\" value=\"1\">장보기</item>",
            "</result>");

        String fixed = apply(answer, STOPS, "");
        List<Block> blocks = AnswerBlocks.blocks(fixed);

        assertThat(blocks).hasSize(2);
        assertThat(blocks.getLast().result().title()).isEqualTo("멈춘 일");
        assertThat(blocks.getLast().result().items()).extracting(ResultItem::label).containsExactly("장보기", "여행 날짜 정하기");
        assertThat(blocks.getFirst().result().lines()).isFalse();
    }


    @Test
    @DisplayName("목록이 가득 차면 기존 소식을 모두 두고 바로 뒤 새 목록에 멈춘 일을 넣는다")
    void putsStopLinesInNewBlockWhenListIsFull() {
        String items = IntStream.rangeClosed(1, 50).mapToObj(index -> "<item>소식 " + index + "</item>")
            .collect(Collectors.joining("\n"));
        String answer = "<result title=\"소식\">\n" + items + "\n</result>";

        String fixed = apply(answer + "\n끝 인사", STOPS, "");
        List<Block> blocks = AnswerBlocks.blocks(fixed);

        assertThat(blocks).hasSize(2);
        assertThat(blocks.getFirst().result().items()).hasSize(AnswerBlocks.MAX_ITEMS)
            .last().extracting(ResultItem::label).isEqualTo("소식 " + AnswerBlocks.MAX_ITEMS);
        assertThat(blocks.getLast().result().items()).extracting(ResultItem::label).containsExactly("장보기 주문", "여행 날짜 정하기");
        assertThat(fixed).endsWith("끝 인사");
    }


    @Test
    @DisplayName("이름과 멈춘 자리의 특수 문자와 줄바꿈은 이스케이프하고 한 줄로 편다")
    void escapesNames() {
        Stop odd = stop("r1", "A & B \"따옴표\"\n<태그>", "가 < 나");

        ResultItem item = firstLines(apply("안녕하세요.", List.of(odd), "")).items().getFirst();

        assertThat(item.label()).isEqualTo("A & B \"따옴표\" <태그>");
        assertThat(item.note()).isEqualTo("가 < 나에서 멈췄어요");
    }


    @Test
    @DisplayName("빈 답과 [SILENT] 는 안내 한 줄과 새 블록, 플러그인 글로 채운다")
    void fillsEmptyAnswers() {
        for (String answer : List.of("", "  [SILENT]  ")) {
            String fixed = apply(answer, STOPS, "달력: 오후 3시 치과");

            assertThat(fixed).startsWith(BriefingAnswerLines.EMPTY_LEAD).endsWith("\n\n달력: 오후 3시 치과");
            assertThat(firstLines(fixed).items()).extracting(ResultItem::label).containsExactly("장보기 주문", "여행 날짜 정하기");
        }
    }


    @Test
    @DisplayName("모델이 끝났다고 표시한 멈춘 일은 다시 끼우지 않고 그 줄과 표시 줄을 지우며, 표시 없이 빠뜨린 일만 채운다")
    void skipsDoneStops() {
        Stop third = stop("r3", "택배 반품", "반품 승인");
        String answer = String.join("\n",
            "좋은 아침이에요.",
            "<result title=\"오늘\">",
            "<item emoji=\"✅\" note=\"이미 주문했으니 다시 할 필요는 없어요\" resume=\"r1\">장보기</item>",
            "<item note=\"오후 3시\">치과</item>",
            "</result>",
            "<resume-done ids=\"r1 r9\"/>");

        String fixed = apply(answer, List.of(LOGIN, ASK, third), "");

        assertThat(fixed).doesNotContain("resume-done").doesNotContain("장보기");
        assertThat(firstLines(fixed).items()).extracting(ResultItem::label).containsExactly("치과", "여행 날짜 정하기", "택배 반품");
        assertThat(doneIds(answer, List.of(LOGIN, ASK, third))).as("모르는 번호는 버린다").containsExactly("r1");
    }


    @Test
    @DisplayName("표시 줄은 쉼표로 나눠도, 닫는 태그가 붙어도 읽는다")
    void readsDoneMarkerForms() {
        assertThat(doneIds("<resume-done ids=\"r1, r2\"></resume-done>", STOPS)).containsExactlyInAnyOrder("r1", "r2");
        assertThat(doneIds("  <resume-done ids=\"r2\" />", STOPS)).containsExactly("r2");
        assertThat(doneIds("본문에 <resume-done ids=\"r2\"/> 가 섞인 줄", STOPS)).as("한 줄 전체가 표시일 때만 읽는다").isEmpty();
    }


    @Test
    @DisplayName("모든 멈춘 일을 끝났다고 표시하면 빈 답과 [SILENT] 를 채우지 않고 그대로 돌려준다")
    void keepsSilenceWhenAllDone() {
        String silent = "<resume-done ids=\"r1 r2\"/>\n[SILENT]";

        assertThat(apply(silent, STOPS, "달력: 오후 3시 치과")).isEqualTo("[SILENT]");
        assertThat(apply("<resume-done ids=\"r1 r2\"/>", STOPS, "")).isEmpty();
        assertThat(apply("<resume-done ids=\"r1\"/>\n[SILENT]", STOPS, "")).as("남은 일은 채운다")
            .startsWith(BriefingAnswerLines.EMPTY_LEAD).contains("resume=\"r2\"").doesNotContain("resume=\"r1\"");
    }


    @Test
    @DisplayName("입력의 멈춘 일 구역은 외부 자료로 감싸고 멈춘 때를 서비스 시간대로 적는다")
    void wrapsStopSection() {
        BriefingContext context = BriefingContext.EMPTY.withStops(STOPS);

        String input = BriefingInput.sections(context, LocalDate.parse("2026-12-04"), ZoneId.of("Asia/Seoul"), "Asia/Seoul");

        assertThat(input).contains("<external-data").contains("멈춘 일")
            .contains("- r1 | 이름 후보: 장보기 주문 | 멈춘 자리: 장보기 사이트 로그인 | 멈춘 때: 2026-12-04 15:02 (Asia/Seoul) | 기본 대화");
        assertThat(input.indexOf("<external-data")).isLessThan(input.indexOf("- r1"));
    }


    @Test
    @DisplayName("브리핑 모델 입력의 멈춘 자리는 이름표와 주소를 함께 보여 준다")
    void stopSectionShowsAddress() {
        BriefingContext context = BriefingContext.EMPTY.withStops(List.of(stop("r1", "장보기", "네이버 (naver.com) 로그인")));

        String input = BriefingInput.sections(context, LocalDate.parse("2026-12-04"), ZoneId.of("Asia/Seoul"), "Asia/Seoul");

        assertThat(input).contains("멈춘 자리: 네이버 (naver.com) 로그인");
    }


    @Test
    @DisplayName("저장한 멈춘 일 줄을 이어 하기 기록으로 읽으면 브리핑 메모에 이름표와 주소만 있다")
    void resumeRecordKeepsLabelAndAddress() {
        UUID actionId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        Stop stop = new Stop("r1", "장보기", "네이버 (naver.com) 로그인", STOPPED, true, List.of("action:" + actionId),
            "action:" + actionId, 4L, null);
        String content = "<result title=\"오늘\">\n" + BriefingAnswerLines.defaultStop(stop) + "\n</result>";
        ChatMessage message = ChatMessage.fromAssistant(4L, content, 10L, STOPPED);
        ReflectionTestUtils.setField(message, "id", 8L);
        ResumeItems.Item item = new ResumeItems.Item("r1", List.of("action:" + actionId), "action:" + actionId, 4L, null, STOPPED, null, List.of());
        ProactiveCheck check = mock(ProactiveCheck.class);
        when(check.resumeItems()).thenReturn(ResumeItems.of(List.of(item)));
        ChatMessageRepository messages = mock(ChatMessageRepository.class);
        when(messages.findById(8L)).thenReturn(Optional.of(message));
        BriefingResumeJudge judge = mock(BriefingResumeJudge.class);
        when(judge.checkIdOf(1L, 8L)).thenReturn(Optional.of(3L));
        ProactiveCheckRepository checks = mock(ProactiveCheckRepository.class);
        when(checks.findById(3L)).thenReturn(Optional.of(check));
        StoppedWorkReads works = mock(StoppedWorkReads.class);
        when(works.place(actionId)).thenReturn(Optional.of("네이버 (naver.com) 로그인"));
        BriefingStops stops = mock(BriefingStops.class);
        when(stops.revisit(any(), any(), any(), any())).thenReturn(Map.of());
        CurrentUser user = new CurrentUser(1L, "user@example.com", "사용자", 1L, UserRole.MEMBER);
        BriefingResumeRecords records = new BriefingResumeRecords(judge, stops, checks, messages, works, new ServiceTimeProperties("Asia/Seoul"),
            Clock.systemUTC(), mock(BriefingWebReads.class), mock(WatchResume.class), mock(UnattendedOrigins.class), InstructionTestSupport.sets(),
            mock(FollowUpAgentRequests.class));

        String section = records.sectionOf(user, 4L, List.of(new ResumeRef(8L, "r1")));

        assertThat(section).contains("브리핑 메모: 네이버 (naver.com) 로그인에서 멈췄어요");
        assertThat(section).contains("멈춘 자리: 네이버 (naver.com) 로그인");
    }


    private static String apply(String output, List<Stop> stops, String pluginFallback) {
        return BriefingAnswerLines.apply(output, stops, List.of(), pluginFallback).answer();
    }


    private static Set<String> doneIds(String output, List<Stop> stops) {
        return BriefingAnswerLines.doneIds(output, stops.stream().map(Stop::id).collect(Collectors.toSet()));
    }


    private static Stop stop(String id, String name, String place) {
        return new Stop(id, name, place, STOPPED, true, List.of("action:" + id), "action:" + id, 1L, "answer:" + id);
    }


    /** 고친 답을 다시 읽어 첫 줄 목록 블록을 낸다. */
    private static ResultBlock firstLines(String answer) {
        return AnswerBlocks.blocks(answer).stream()
            .filter(block -> block.kind() == Kind.RESULT && block.result().lines())
            .findFirst()
            .orElseThrow()
            .result();
    }
}
