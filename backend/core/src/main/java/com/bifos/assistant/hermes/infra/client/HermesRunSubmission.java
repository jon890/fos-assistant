package com.bifos.assistant.hermes.infra.client;

import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.runtime.application.dto.RunImage;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.ArrayList;
import java.util.List;
import lombok.NonNull;

/** {@code POST /v1/runs} 의 본문이다. 고르지 않은 칸은 싣지 않는다. */
record HermesRunSubmission(
    Input input,
    String provider,
    String model,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("model_options") ModelOptions modelOptions,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("session_id") String sessionId,
    @JsonInclude(JsonInclude.Include.NON_NULL) String instructions) {

    static HermesRunSubmission of(HermesRunCommand command) {
        return new HermesRunSubmission(
            Input.of(command),
            command.provider(),
            command.model(),
            isBlank(command.reasoningEffort()) ? null : new ModelOptions(new Reasoning(command.reasoningEffort())),
            command.sessionId(),
            isBlank(command.instructions()) ? null : command.instructions());
    }


    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }


    /** 사용자가 쓴 글과 사진을 문자열 표현에 넣지 않는다. */
    @Override
    public String toString() {
        return "HermesRunSubmission[provider=" + provider + ", model=" + model + "]";
    }


    /** 사진이 없으면 글 그대로, 있으면 user 메시지 하나의 목록이다. */
    private sealed interface Input {

        /**
         * {@code /v1/runs} 는 마지막 항목의 {@code content} 를 정규화하지 않고 에이전트에 넘기므로 정규화한 모양
         * ({@code image_url} 파트)으로 보낸다. 모양의 근거는 ADR-20261009 / native-image-input 에 있다.
         */
        static Input of(HermesRunCommand command) {
            if (command.images().isEmpty()) {
                return new PlainInput(command.input());
            }
            List<ContentPart> content = new ArrayList<>();
            content.add(new TextPart(command.input()));
            for (RunImage image : command.images()) {
                content.add(new TextPart(image.label()));
                content.add(new ImagePart(new ImageUrl(image.dataUrl())));
            }
            return new MessageInput(List.of(new UserMessage(content)));
        }
    }

    private record PlainInput(@JsonValue String text) implements Input {
    }

    private record MessageInput(@JsonValue List<UserMessage> messages) implements Input {
    }

    private record UserMessage(List<ContentPart> content) {
        @JsonProperty("role")
        String role() {
            return "user";
        }
    }

    private sealed interface ContentPart {
    }

    private record TextPart(@NonNull String text) implements ContentPart {
        @JsonProperty("type")
        String type() {
            return "text";
        }
    }

    private record ImagePart(@JsonProperty("image_url") ImageUrl imageUrl) implements ContentPart {
        @JsonProperty("type")
        String type() {
            return "image_url";
        }
    }

    private record ImageUrl(@NonNull String url) {
    }

    private record ModelOptions(Reasoning reasoning) {
    }

    private record Reasoning(String effort) {
    }
}
