package com.bifos.assistant.chat.attachment.application;

import com.bifos.assistant.chat.attachment.application.dto.AgentPhoto;
import java.util.List;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 실행 입력의 사진 참조 구역에 넣는 이번 메시지와 지난 사진의 안내다. {@link AttachmentService#agentInput} 이 쓴다. */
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
    static String of(List<AgentPhoto> photos, int pastCount, List<Integer> toOpen) {
        if (photos.isEmpty()) {
            if (pastCount == 0) {
                return "이번 메시지에 새로 붙인 사진은 없다. 앞서 보낸 사진은 보관이 끝나 하나도 볼 수 없다.\n";
            }
            return "이번 메시지에 새로 붙인 사진은 없다. 이 대화에는 앞서 보낸 사진 " + pastCount + "장이 있다.\n"
                + "사진을 근거로 답하거나 글을 써야 하면 위 참조의 attachment_id로 attachment_inspect를 불러 필요한 사진을 직접 본다.\n"
                + "보지 않은 사진의 내용을 사용자에게 설명해 달라고 하지 않는다.\n"
                + stepGuidance(toOpen);
        }
        StringBuilder guidance = new StringBuilder("이번 메시지의 사진은 ").append(photos.size()).append("장이다.\n");
        if (pastCount > 0) {
            guidance.append("이 대화에는 앞서 보낸 사진 ").append(pastCount)
                .append("장도 있다. 지난 사진이 필요하면 위 참조의 attachment_id로 attachment_inspect를 불러 본다.\n");
        }
        List<AgentPhoto> embedded = photos.stream().filter(AgentPhoto::embedded).toList();
        if (!embedded.isEmpty()) {
            guidance.append("이 메시지에 이미지로 함께 실은 사진: ")
                .append(embedded.stream()
                    .map(photo -> photo.ordinal() + "번째")
                    .collect(Collectors.joining(", ")))
                .append(" 사진. 이미 보이므로 파일로 다시 읽지 않아도 된다.\n");
        }
        List<AgentPhoto> notEmbedded = photos.stream().filter(photo -> !photo.embedded()).toList();
        if (notEmbedded.isEmpty()) {
            return guidance.append(stepGuidance(toOpen)).toString();
        }
        guidance.append("입력에 넣지 못한 사진 ").append(notEmbedded.size()).append("장: ")
            .append(notEmbedded.stream()
                .map(photo -> photo.ordinal() + "번째")
                .collect(Collectors.joining(", ")))
            .append(" 사진. 아직 보이지 않는다. 답하기 전에 이 사진마다 attachment_inspect를 불러 ")
            .append(notEmbedded.size())
            .append("장을 모두 열어 본다. 일부만 열고 답하지 않는다. 열지 못한 사진은 판독하지 못했다고 알린다.\n");
        return guidance.append(stepGuidance(toOpen)).toString();
    }


    /** 한꺼번에 열면 앞 사진이 빠질 만큼 많으면 묶음을 정해 차례로 열게 하는 문장이다. 한 묶음이면 빈 글이다. */
    private static String stepGuidance(List<Integer> toOpen) {
        if (toOpen.size() <= PHOTOS_PER_STEP) {
            return "";
        }
        StringBuilder guidance = new StringBuilder("한꺼번에 열면 먼저 연 사진이 다시 보이지 않게 된다. 아래 묶음 차례로 한 번에 한 묶음만 열고,")
            .append(" 답에 필요한 내용을 사진 순번과 함께 글로 적은 뒤 다음 묶음을 연다. 같은 사진을 region으로 다시 볼 때는 한 장씩 연다.\n");
        for (int from = 0; from < toOpen.size(); from += PHOTOS_PER_STEP) {
            guidance.append("- 묶음 ").append(from / PHOTOS_PER_STEP + 1).append(": ")
                .append(toOpen.subList(from, Math.min(from + PHOTOS_PER_STEP, toOpen.size())).stream()
                    .map(ordinal -> ordinal + "번째")
                    .collect(Collectors.joining(", ")))
                .append('\n');
        }
        return guidance.toString();
    }
}
