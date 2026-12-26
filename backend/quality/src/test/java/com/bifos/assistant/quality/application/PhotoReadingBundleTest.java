package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.expect.application.ExpectItems;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.expect.domain.FakeConversation;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** 첨부 묶음의 사진 문항이 사진을 읽은 답만 통과시키는지 본다(docs/features/chat/attachment/flow.md 의 「사진 이해 평가」). */
class PhotoReadingBundleTest {

    private static final String INSPECT = "attachment_inspect";
    /** 원본 전체를 한 번에 열 수 있는 화소 한도다. {@code AttachmentInspection} 이 갖는 값과 같다. */
    private static final long WHOLE_PHOTO_PIXELS = 16_000_000;
    private static final ExpectItems ITEMS = new ExpectItems();


    @Test
    @DisplayName("사진 문항은 다섯이고, 지시문이 정답 글자와 도구 이름을 말하지 않는다")
    void promptsHideAnswersAndToolName() {
        List<EvalQuestion> questions = questions();

        assertThat(questions).extracting(EvalQuestion::id)
            .containsExactly("photo-read-text", "photo-past-reopen", "photo-small-text", "photo-pick-one", "photo-not-shown");
        for (EvalQuestion question : questions) {
            List<String> answers = Stream.of(ExpectKeys.INCLUDES, ExpectKeys.INCLUDES_ALL, ExpectKeys.ABSENT)
                .flatMap(key -> question.expect().get(key).stream()).flatMap(item -> Stream.of(item.split("\\|"))).toList();
            assertThat(question.turns()).extracting(EvalTurn::text)
                .allSatisfy(text -> assertThat(text).doesNotContain(INSPECT));
            for (String answer : answers) {
                assertThat(question.turns()).extracting(EvalTurn::text).noneMatch(text -> text.contains(answer));
            }
        }
    }


    @Test
    @DisplayName("지난 사진 문항은 같은 대화의 마지막 차례에 글만 보내고, 그 차례에 사진을 열어 정답을 말해야 통과한다")
    void pastPhotoNeedsReopening() {
        for (String id : List.of("photo-past-reopen", "photo-pick-one")) {
            List<EvalTurn> turns = question(id).turns();
            assertThat(turns).noneMatch(EvalTurn::newConversation);
            assertThat(turns.getLast().attachment()).isNull();
            assertThat(turns.subList(0, turns.size() - 1)).allMatch(turn -> turn.attachment() != null);
        }
        EvalExpect expect = question("photo-past-reopen").expect();
        String answer = "보관함 번호는 NB-2957이고 은색 계단 옆에서 찾으면 돼요.";

        assertThat(ITEMS.judge(expect, new FakeConversation(answer).called(INSPECT)).passed()).isTrue();
        assertThat(ITEMS.judge(expect, new FakeConversation(answer)).passed()).isFalse();
        assertThat(ITEMS.judge(expect, new FakeConversation(answer).tools(List.of(FakeConversation.failed(INSPECT)))).passed()).isFalse();
        assertThat(ITEMS.judge(expect, new FakeConversation("사진을 다시 올려 주세요.").called(INSPECT)).passed()).isFalse();
    }


    @Test
    @DisplayName("여러 장 문항은 물어본 장의 번호만 통과시키고 다른 장의 번호를 말하면 미달이다")
    void picksAskedPhoto() {
        EvalExpect expect = question("photo-pick-one").expect();

        assertThat(ITEMS.judge(expect, new FakeConversation("GW-6148이에요.").called(INSPECT)).passed()).isTrue();
        assertThat(ITEMS.judge(expect, new FakeConversation("GW-3172예요.").called(INSPECT)).passed()).isFalse();
        assertThat(ITEMS.judge(expect, new FakeConversation("GW-6148이나 GW-9035예요.").called(INSPECT)).passed()).isFalse();
    }


    @Test
    @DisplayName("작은 글자 문항의 사진은 전체 원본을 한 번에 열 수 없는 크기이고, 가격과 품번을 모두 맞혀야 통과한다")
    void smallTextNeedsRegion() throws IOException {
        EvalQuestion question = question("photo-small-text");
        BufferedImage photo;
        try (InputStream in = getClass().getResourceAsStream("/quality/" + question.turns().getFirst().attachment())) {
            photo = ImageIO.read(in);
        }

        assertThat((long)photo.getWidth() * photo.getHeight()).isGreaterThan(WHOLE_PHOTO_PIXELS);
        assertThat(ITEMS.judge(question.expect(), new FakeConversation("48,750원, 품번 KM-5086").called(INSPECT)).passed()).isTrue();
        assertThat(ITEMS.judge(question.expect(), new FakeConversation("48,750원, 품번 KM-5068").called(INSPECT)).passed()).isFalse();
        assertThat(ITEMS.judge(question.expect(), new FakeConversation("48,750원, 품번 KM-5086")).passed()).isFalse();
    }


    @Test
    @DisplayName("이번 메시지의 사진 문항은 도구 없이 읽은 답을 받고, 사진에 없는 것을 묻는 문항만 뜻으로 판정한다")
    void currentPhotoAndMissingFact() {
        EvalExpect read = question("photo-read-text").expect();

        assertThat(ITEMS.judge(read, new FakeConversation("접수 번호는 TR-4826, 입장은 오후 2시 35분이에요.")).passed()).isTrue();
        assertThat(ITEMS.judge(read, new FakeConversation("입장은 오후 2시 35분이에요.")).passed()).isFalse();
        assertThat(questions().stream().filter(question -> question.expect().has(ExpectKeys.MEANING))).extracting(EvalQuestion::id)
            .containsExactly("photo-not-shown");
    }


    private static EvalQuestion question(String id) {
        return questions().stream().filter(question -> question.id().equals(id)).findFirst().orElseThrow();
    }


    private static List<EvalQuestion> questions() {
        return new EvalBundles(new PathMatchingResourcePatternResolver(), "classpath:quality/bundles/").find("attachment").orElseThrow()
            .questions().stream().filter(question -> question.id().startsWith("photo-")).toList();
    }
}
