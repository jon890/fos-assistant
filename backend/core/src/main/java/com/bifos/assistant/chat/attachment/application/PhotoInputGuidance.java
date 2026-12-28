package com.bifos.assistant.chat.attachment.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.PHOTO_INPUT;

import com.bifos.assistant.chat.attachment.application.dto.AgentPhoto;
import com.bifos.assistant.instruction.domain.InstructionSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 실행 입력의 사진 참조 구역에 넣는 이번 메시지와 지난 사진의 안내다. {@link AttachmentService#agentInput} 이 쓴다. 글은 {@code photo-input} 지시문이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PhotoInputGuidance {

    /**
     * 한 묶음에 넣는 사진 수의 상한이다. Hermes 는 긴 변이 2,000px 를 넘는 이미지가 섞인 요청의 이미지가 20장을 넘으면 먼저 연 것부터
     * 몇 장씩 뺀다. 그때 가장 새 이미지는 적어도 네 장이 남는다(hermes/docs/contract/runs-api.md). base64 합계 24MB 를 넘어도 빼지만, 입력에
     * 넣은 이미지의 상한에 조회 결과의 상한({@link AttachmentInspection#MAX_OUTPUT_BYTES}) 네 장을 더해도 그 안이다.
     */
    static final int PHOTOS_PER_STEP = 4;


    /**
     * 이번 메시지의 사진과 지난 사진을 나눠 적는다. 「모두」 라고 쓰면 대화 전체로 읽혀, 이번 메시지에 사진이 없을 때 지난 사진이 없는 것으로 오해하기 때문이다.
     * 입력에 넣지 못한 사진은 장수와 순번을 적고, 답하기 전에 원본 조회 도구로 한 장씩 모두 열게 한다. 한 요청에 넣는 이미지 수에 상한이 있는
     * 런타임에서는 사진이 많으면 늘 생기는 일이다.
     * 답장으로 집었지만 넣지 못한 사진은 줄마다 집은 메시지 구역이 적으므로, 여기서는 나눠 열 묶음을 정할 때만 함께 센다.
     * 설명을 부탁하지 말라는 문장은 이번 메시지에 사진이 없을 때만 붙인다. 사진이 있으면 에이전트가 이미 사진을 보고 있어 지난 사진도 같은 도구로 보라는 안내로 충분하다.
     *
     * @param toOpen 도구로 열 사진의 순번. 이번 메시지의 사진과 답장으로 집은 사진을 합쳐 순번 차례다
     */
    static String of(InstructionSet set, List<AgentPhoto> photos, int pastCount, List<Integer> toOpen) {
        if (photos.isEmpty()) {
            return pastCount == 0 ? line(set, "none", Map.of())
                : line(set, "past-only", Map.of("count", String.valueOf(pastCount))) + stepGuidance(set, toOpen);
        }
        StringBuilder guidance = new StringBuilder(line(set, "current", Map.of("count", String.valueOf(photos.size()))));
        if (pastCount > 0) {
            guidance.append(line(set, "past", Map.of("count", String.valueOf(pastCount))));
        }
        List<Integer> embedded = photos.stream().filter(AgentPhoto::embedded).map(AgentPhoto::ordinal).toList();
        if (!embedded.isEmpty()) {
            guidance.append(line(set, "embedded", Map.of("photos", ordinals(embedded))));
        }
        List<Integer> notEmbedded = photos.stream().filter(photo -> !photo.embedded()).map(AgentPhoto::ordinal).toList();
        if (!notEmbedded.isEmpty()) {
            guidance.append(line(set, "not-embedded", Map.of("count", String.valueOf(notEmbedded.size()), "photos", ordinals(notEmbedded))));
        }
        return guidance.append(stepGuidance(set, toOpen)).toString();
    }


    private static String line(InstructionSet set, String part, Map<String, String> values) {
        return set.part(PHOTO_INPUT, part, values) + "\n";
    }


    private static String ordinals(List<Integer> photos) {
        return photos.stream().map(ordinal -> ordinal + "번째").collect(Collectors.joining(", "));
    }


    /** 한꺼번에 열면 앞 사진이 빠질 만큼 많으면 묶음을 정해 차례로 열게 하는 문장이다. 한 묶음이면 빈 글이다. */
    private static String stepGuidance(InstructionSet set, List<Integer> toOpen) {
        if (toOpen.size() <= PHOTOS_PER_STEP) {
            return "";
        }
        StringBuilder guidance = new StringBuilder(line(set, "steps", Map.of()));
        for (int from = 0; from < toOpen.size(); from += PHOTOS_PER_STEP) {
            guidance.append("- 묶음 ").append(from / PHOTOS_PER_STEP + 1).append(": ")
                .append(ordinals(toOpen.subList(from, Math.min(from + PHOTOS_PER_STEP, toOpen.size()))))
                .append('\n');
        }
        return guidance.toString();
    }
}
