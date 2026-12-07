ALTER TABLE delegated_subtask ADD COLUMN keep_dependents BOOLEAN NOT NULL DEFAULT FALSE COMMENT '로그인 넘기기의 그만할래요로 이 줄만 그만뒀다. 참이면 뒤에 이어지는 줄을 그만두지 않고 차례 대기로 남긴다';
