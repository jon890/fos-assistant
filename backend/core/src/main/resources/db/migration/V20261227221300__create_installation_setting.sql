-- 설정을 설치 전체에 하나만 둔다. 줄은 다음 파일이 옮기고 옛 표는 그다음 파일이 지운다.
CREATE TABLE installation_setting (
    setting_key   VARCHAR(32) NOT NULL COMMENT '설정 종류. MODEL 은 단계별 모델과 기본 단계, 숨김 목록이다',
    setting_value MEDIUMTEXT  NOT NULL COMMENT '설정 JSON 문자열. 형식과 버전은 Control Plane 이 저장할 때 검사한다',
    updated_at    DATETIME(6) NULL COMMENT '설정을 마지막으로 바꾼 UTC 시각, 옛 표에서도 바꾼 시각을 몰랐던 줄은 NULL',
    PRIMARY KEY (setting_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '설치 전체 설정. 설정 종류마다 JSON 한 줄을 둔다';
