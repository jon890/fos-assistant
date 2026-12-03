-- 배포 중 새 실행을 받지 않은 한 번이 한 줄이다(docs/features/platform/zero-downtime-deploy/design.md). 칸의 뜻은 backend/docs/data-schema.md 가 갖는다.
-- 닫은 줄은 배포마다의 기록이라 지우지 않는다.
CREATE TABLE deploy_pause (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '받지 않기 번호. 운영 요청이 경로로 쓴다',
    forced BOOLEAN NOT NULL COMMENT '강제 배포로 켰다. 참이면 켠 순간 끊길 일이 없다고 답한 상태다',
    started_at DATETIME(6) NOT NULL COMMENT '켠 시각(UTC). 3분 접음을 여기서 잰다',
    drained_at DATETIME(6) NULL COMMENT '끊길 일이 없다고 처음 답한 시각(UTC). 15분 저절로 풀림을 여기서 잰다',
    closed_at DATETIME(6) NULL COMMENT '닫은 시각(UTC). 비어 있으면 지금 받지 않는 중이다',
    close_reason VARCHAR(16) NULL COMMENT 'RELEASED 는 배포가 풂, ABORTED 는 3분 접음, AUTO_RELEASED 는 15분 저절로 풀림',
    open_slot VARCHAR(8) NULL COMMENT '열린 줄만 OPEN 이고 닫으면 비운다. 고유 색인이 열린 줄을 하나로 지킨다',
    PRIMARY KEY (id),
    UNIQUE KEY uk_deploy_pause_open_slot (open_slot)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '배포 중 새 실행을 받지 않은 기록';
