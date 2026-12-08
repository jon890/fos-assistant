-- 사용자 프로필(호칭, 말투, 지역과 시간대, 생일과 기념일, 직업과 회사)과 그 진행 상태를 app_user 의 칸으로 둔다. 새 테이블을 만들지 않는다.
-- 칸의 뜻과 쓰는 규칙은 backend/docs/data-schema.md 의 「app_user」 와 docs/features/memory/user-profile/design.md 의 「저장」 이 갖는다.
ALTER TABLE app_user ADD COLUMN user_profile_text TEXT NULL COMMENT '사용자 프로필 다섯 칸의 값과 칸마다의 상태 JSON(version 1). 사용자 데이터 key 로 암호화한다. KEK 가 없는 설치는 평문이다. 운영 조회 계정에 주지 않는다';
ALTER TABLE app_user ADD COLUMN user_profile_key_id BIGINT NULL COMMENT 'user_profile_text 를 암호화한 user_data_key 번호. 평문이면 NULL';
ALTER TABLE app_user ADD COLUMN user_profile_progress TEXT NULL COMMENT '처음 나누기, 온보딩, 물어본 칸의 진행 상태 JSON(version 1). 개인 사실이 없어 평문이다. NULL 이면 처음 나누기를 아직 시작하지 않았다';
