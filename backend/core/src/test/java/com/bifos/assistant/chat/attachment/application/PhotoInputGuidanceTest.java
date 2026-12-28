package com.bifos.assistant.chat.attachment.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionSet;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PhotoInputGuidanceTest {

    @Test
    @DisplayName("가장 큰 조회 결과로 한 묶음을 채워도 입력 이미지와 합쳐 Hermes 가 앞 사진을 빼는 24MB 와 구독 Claude 의 한 장 5MB 를 넘지 않는다")
    void largestStepFitsProviderAndRuntimeLimits() {
        long encoded = (AttachmentInspection.MAX_OUTPUT_BYTES + 2) / 3 * 4L;

        assertThat(encoded).isLessThan(5_000_000);
        assertThat(AttachmentImages.MAX_ENCODED_BYTES + PhotoInputGuidance.PHOTOS_PER_STEP * encoded).isLessThan(24_000_000);
    }


    @Test
    @DisplayName("네 장까지는 묶음을 적지 않고, 넘으면 빠뜨리는 사진 없이 네 장씩 순번을 적는다")
    void listsEveryPhotoInStepsOfFour() {
        InstructionSet set = InstructionTestSupport.sets().current();
        List<Integer> five = IntStream.rangeClosed(11, 15).boxed().toList();

        assertThat(PhotoInputGuidance.of(set, List.of(), 20, five.subList(0, 4))).doesNotContain("묶음");
        assertThat(PhotoInputGuidance.of(set, List.of(), 20, five))
            .endsWith("- 묶음 1: 11번째, 12번째, 13번째, 14번째\n- 묶음 2: 15번째\n");
    }
}
