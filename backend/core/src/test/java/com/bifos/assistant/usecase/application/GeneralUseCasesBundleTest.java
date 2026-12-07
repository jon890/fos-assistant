package com.bifos.assistant.usecase.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.usecase.application.dto.UseCaseCard;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 플러그인이 필요 없는 사용 사례와 그 품질 묶음({@code single-chat-ui})이 어긋나지 않는지 본다(docs/features/chat/single-chat-ui/design.md 의
 * 「검증 전략」). 사례 글이 바뀌면 문항도 바뀌어야 한다. 사례 글은 목표만 담아 비서가 조건을 물을 수 있으므로 문항은 둘째 차례로 조건을 줄 수
 * 있다(docs/features/agent/task-catalog/spec.md 의 DECISION3). 묶음 파일의 형식은 {@code EvalBundlesTest} 가 본다.
 */
class GeneralUseCasesBundleTest {

    @Test
    @DisplayName("플러그인이 필요 없는 사례마다 첫 차례에 같은 글을 보내는 문항이 묶음에 있고, 묶음에는 사례 밖 문항이 없다")
    void bundleHasOneQuestionPerGeneralUseCase() throws IOException {
        List<UseCaseCard> cases = UseCases.loadGeneral();
        JsonNode bundle;
        try (InputStream input = new ClassPathResource("quality/bundles/single-chat-ui.json").getInputStream()) {
            bundle = JsonMapper.builder().build().readTree(input);
        }
        List<String> ids = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (JsonNode question : bundle.get("questions")) {
            ids.add(question.get("id").asString());
            assertThat(question.get("turns").size()).isBetween(1, 2);
            texts.add(question.get("turns").get(0).get("text").asString());
        }

        assertThat(cases).isNotEmpty();
        assertThat(ids).containsExactlyElementsOf(cases.stream().map(found -> "use-case-" + found.id()).toList());
        assertThat(texts).containsExactlyElementsOf(cases.stream().map(UseCaseCard::prompt).toList());
    }
}
