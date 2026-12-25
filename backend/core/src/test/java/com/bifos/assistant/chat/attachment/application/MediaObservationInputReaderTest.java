package com.bifos.assistant.chat.attachment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.attachment.application.dto.MediaObservationInput;
import com.bifos.assistant.chat.attachment.application.dto.ObservationProvenance;
import com.bifos.assistant.chat.attachment.domain.type.ObservationProvenanceKind;
import com.bifos.assistant.shared.error.ApiException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** 관찰 입력의 종류, 확신, 범위 글을 그대로 받고 그대로 저장하는지 본다. */
class MediaObservationInputReaderTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final MediaObservationInputReader reader = new MediaObservationInputReader(JSON);


    @ParameterizedTest
    @DisplayName("아는 종류와 확신, 범위는 받은 글 그대로 저장한다")
    @CsvSource(delimiter = '|', textBlock = """
        VISUAL | CONFIRMED | ORIGINAL | null | null
        OCR | UNCERTAIN | OVERVIEW | null | null
        OCR | CONFIRMED | CROP | {"x":0.0,"y":0.0,"width":0.5,"height":1.0} | null
        VISUAL | CONFIRMED | FIRST_FRAME | null | 0
        """)
    void keepsStoredText(String kind, String confidence, String mode, String region, String frame) {
        MediaObservationInput read = read(kind, confidence, mode, region, frame);

        String stored = JSON.writeValueAsString(read);
        assertThat(stored).isEqualTo("""
            {"status":"SUCCEEDED","summary":"요약","claims":[{"kind":"%s","text":"글","confidence":"%s","evidence":["근거"]}],"uncertainties":[],\
            "coverage":{"mode":"%s","region":%s,"frame":%s},"evidence":{"kind":"MODEL_RESULT","reference":"7"},"errorCode":null}"""
            .formatted(kind, confidence, mode, region, frame));
        assertThat(JSON.readValue(stored, MediaObservationInput.class)).isEqualTo(read);
    }


    @ParameterizedTest
    @DisplayName("모르는 글, 순번 글, 앞뒤 공백, 소문자는 enum 으로 새지 않고 거절한다")
    @CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = false, textBlock = """
        0|CONFIRMED|ORIGINAL
         VISUAL|CONFIRMED|ORIGINAL
        visual|CONFIRMED|ORIGINAL
        AUDIO|CONFIRMED|ORIGINAL
        VISUAL|0|ORIGINAL
        VISUAL|CONFIRMED |ORIGINAL
        VISUAL|MAYBE|ORIGINAL
        VISUAL|CONFIRMED|0
        VISUAL|CONFIRMED| ORIGINAL
        VISUAL|CONFIRMED|FULL
        """)
    void rejectsUnknownText(String kind, String confidence, String mode) {
        assertThatThrownBy(() -> read(kind, confidence, mode, "null", "null")).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("모델 결과는 사용자 정정의 종류를 쓰지 못한다")
    void rejectsUserClaimFromModel() {
        assertThatThrownBy(() -> read("USER", "CONFIRMED", "ORIGINAL", "null", "null")).isInstanceOf(ApiException.class);
    }


    private MediaObservationInput read(String kind, String confidence, String mode, String region, String frame) {
        var source = new ObservationProvenance(ObservationProvenanceKind.MODEL_RESULT, 7L, "제공자", null, "모델", null,
            ObservationProvenance.SCHEMA_VERSION, ObservationProvenance.PROMPT_VERSION, null);
        return reader.read(JSON.readTree("""
            {"status":"SUCCEEDED","summary":"요약","claims":[{"kind":"%s","text":"글","confidence":"%s","evidence":["근거"]}],
             "coverage":{"mode":"%s","region":%s,"frame":%s}}""".formatted(kind, confidence, mode, region, frame)), source);
    }
}
