-- 사용자의 사이트 안내와 구매 단계를 app_user 의 JSON 칸에서 떼어 한 줄이 사실 하나인 표로 만든다. 값은 다음 파일이 옮기고 옛 칸은 그다음 파일이 지운다.
CREATE TABLE user_site_notice (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '줄 번호',
    user_id BIGINT NOT NULL COMMENT '안내를 본 사용자. 사용자를 지우면 함께 지워진다',
    kind VARCHAR(16) NOT NULL COMMENT '안내의 종류. KEEP 은 로그인 상태 유지를 켰다는 안내, TERMS 는 약관이 AI 접속을 금지한다는 안내',
    site VARCHAR(253) NOT NULL COMMENT '안내를 보인 사이트의 등록 도메인',
    PRIMARY KEY (id),
    CONSTRAINT uk_user_site_notice UNIQUE (user_id, kind, site),
    CONSTRAINT fk_user_site_notice_user FOREIGN KEY (user_id) REFERENCES app_user (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='사용자에게 사이트마다 한 번 보인 안내';

CREATE TABLE user_purchase_reach (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '줄 번호',
    user_id BIGINT NOT NULL COMMENT '구매를 맡긴 사용자. 사용자를 지우면 함께 지워진다',
    site VARCHAR(253) NOT NULL COMMENT '구매한 사이트의 등록 도메인',
    stage VARCHAR(16) NOT NULL COMMENT '가장 멀리 간 단계. 앞에서부터 LOGIN 로그인, ITEM 상품 고르기, ORDER_SHEET 주문서, PAY_CARD 결제 카드, PAID 결제 확인',
    reached_at DATETIME(6) NULL COMMENT '그 단계에 처음 이른 시각(UTC). JSON 칸에서 옮길 때 시각을 읽지 못한 줄은 비어 있다',
    PRIMARY KEY (id),
    CONSTRAINT uk_user_purchase_reach UNIQUE (user_id, site),
    CONSTRAINT fk_user_purchase_reach_user FOREIGN KEY (user_id) REFERENCES app_user (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='맡은 구매가 사이트마다 가장 멀리 간 단계. 상품과 금액은 없다';
