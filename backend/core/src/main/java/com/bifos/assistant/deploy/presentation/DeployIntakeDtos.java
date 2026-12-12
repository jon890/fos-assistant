package com.bifos.assistant.deploy.presentation;

import com.bifos.assistant.deploy.application.dto.IntakeStatus;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 운영 배포가 부르는 받지 않기 요청과 브라우저 이미지 조회가 주고받는 모양이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DeployIntakeDtos {

    /** @param force 참이면 강제 배포다. 기다리지 않고 곧바로 끊길 일이 없다고 답한 상태로 켠다 */
    public record PauseRequest(Boolean force) {
    }

    /**
     * @param state {@code WAITING}, {@code DRAINED}, {@code ABORTED}, {@code RELEASED} 가운데 하나
     * @param work 기다리는 중일 때 끊길 일의 종류별 수
     * @param remainingSeconds 기다리는 중일 때 접기까지 남은 초. 그 밖에는 null
     */
    public record StatusResponse(Long pauseId, String state, Map<String, Integer> work, Long remainingSeconds) {
        static StatusResponse from(IntakeStatus status) {
            return new StatusResponse(
                status.pauseId(),
                status.state().name(),
                status.work(),
                status.remaining() == null ? null : Math.max(0, status.remaining().toSeconds()));
        }
    }

    /**
     * @param expectedCommit Control Plane 이 기대하는 브라우저 이미지 commit. 설정되지 않았으면 null
     * @param browsers 지금 켜진 브라우저만 담는다
     */
    public record BrowserImagesResponse(String expectedCommit, List<BrowserImageView> browsers) {
    }

    /**
     * @param image 그 컨테이너가 쓰는 이미지 태그. 읽지 못했으면 null
     * @param commit 브라우저 서비스가 알린 commit. 닿지 못했거나 알리지 않았으면 null
     * @param reachable 브라우저 서비스가 서명된 응답으로 답했는가
     */
    public record BrowserImageView(String image, String commit, boolean reachable) {
    }
}
