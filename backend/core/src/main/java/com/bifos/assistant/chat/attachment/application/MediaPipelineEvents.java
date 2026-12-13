package com.bifos.assistant.chat.attachment.application;

import com.bifos.assistant.chat.attachment.application.dto.AgentPhoto;
import com.bifos.assistant.chat.attachment.application.dto.DraftAssetPosition;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 사진 처리 단계마다 본문 없는 사건을 한 줄로 남긴다. 첨부 번호와 자리, 장수만 싣고 사진 바이트·캡션·원고 글·파일 이름은 싣지 않는다.
 *
 * <p>줄의 모양은 {@code media-pipeline {"schemaVersion":1,...}} 이다. 합성 E2E 가 이 줄을 모아 단계별 증거로 판정한다.
 * 사건은 그 단계가 실제로 일어났다는 사실만 뜻한다. 모델이 사진을 읽었다는 증거가 아니다.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MediaPipelineEvents {

    /**
     * Control Plane 이 실행 입력에 이미지로 실은 사진과 싣지 못한 사진을 남긴다. 자리는 실린 이미지 목록 안의 순서다.
     * 입력을 만든 사실만 뜻하며 Hermes 나 provider 가 이미지를 받았다는 뜻이 아니다. 보관이 끝나 사본을 시도하지 않은 첨부는
     * 목록에 들지 않는다.
     */
    public static void embedded(Long conversationId, List<AgentPhoto> photos) {
        if (photos.isEmpty()) {
            return;
        }
        var embedded = photos.stream().filter(AgentPhoto::embedded).map(AgentPhoto::attachmentId).toList();
        var missing = photos.stream().filter(photo -> !photo.embedded()).map(AgentPhoto::attachmentId).toList();
        log.info("media-pipeline {}", "{\"schemaVersion\":1,\"stage\":\"embedded\",\"conversationId\":" + conversationId
            + ",\"count\":" + embedded.size() + ",\"assets\":" + positions(embedded) + ",\"missing\":" + ids(missing) + "}");
    }


    /**
     * 원고 revision 이 참조한 사진을 커밋 뒤에 남긴다. 자리는 블록 목록 안의 순서다. 롤백한 저장은 남기지 않는다.
     * 원고가 사진을 참조했다는 사실만 뜻하며 그 사진의 내용과 원고 글이 맞는다는 증거가 아니다.
     */
    public static void draftReferenced(Long conversationId, String draftId, long revision, List<DraftAssetPosition> assets) {
        String assetList = assets.stream()
            .map(asset -> "{\"assetId\":\"" + asset.attachmentId() + "\",\"position\":" + asset.position() + "}")
            .collect(Collectors.joining(",", "[", "]"));
        String message = "{\"schemaVersion\":1,\"stage\":\"draftReferenced\",\"conversationId\":" + conversationId
            + ",\"draftId\":\"" + draftId + "\",\"revision\":" + revision + ",\"count\":" + assets.size()
            + ",\"assets\":" + assetList + "}";
        afterCommit(() -> log.info("media-pipeline {}", message));
    }


    /**
     * 실행 입력에 지난 사진 참조를 실은 사실을 남긴다. 이번 메시지의 사진은 {@code embedded} 가 다루므로 뺀 지난 사진만 싣는다.
     * 자리는 목록 안의 순서다. 참조 줄을 만든 사실만 뜻하며 모델이 그 사진을 읽었다는 증거가 아니다.
     */
    public static void referenced(Long conversationId, List<Long> attachmentIds) {
        if (attachmentIds.isEmpty()) {
            return;
        }
        log.info("media-pipeline {}", "{\"schemaVersion\":1,\"stage\":\"referenced\",\"conversationId\":" + conversationId
            + ",\"count\":" + attachmentIds.size() + ",\"assets\":" + positions(attachmentIds) + "}");
    }


    /**
     * 원본 조회 요청 하나를 처리한 결과를 남긴다. 영역 좌표와 파일 이름, 사진 바이트는 싣지 않는다.
     * {@code failure} 가 없으면 결과는 {@code OK} 이고 있으면 그 이름이다. 조회 요청을 처리한 사실만 뜻하며
     * 모델이 사진을 읽었다는 증거가 아니다.
     */
    public static void inspected(
        Long conversationId, Long executionId, long attachmentId, boolean overview, boolean region, ErrorCode failure) {
        String mode = overview ? "OVERVIEW" : region ? "REGION" : "ORIGINAL";
        String outcome = failure == null ? "OK" : failure.name();
        log.info("media-pipeline {}", "{\"schemaVersion\":1,\"stage\":\"inspected\",\"conversationId\":" + conversationId
            + ",\"executionId\":" + executionId + ",\"assetId\":\"" + attachmentId + "\",\"mode\":\"" + mode
            + "\",\"outcome\":\"" + outcome + "\"}");
    }


    private static String positions(List<Long> ids) {
        var result = new StringBuilder("[");
        for (int position = 0; position < ids.size(); position++) {
            if (position > 0) {
                result.append(',');
            }
            result.append("{\"assetId\":\"").append(ids.get(position)).append("\",\"position\":").append(position).append('}');
        }
        return result.append(']').toString();
    }


    private static String ids(List<Long> ids) {
        return ids.stream().map(id -> "\"" + id + "\"").collect(Collectors.joining(",", "[", "]"));
    }


    private static void afterCommit(Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                work.run();
            }
        });
    }
}
