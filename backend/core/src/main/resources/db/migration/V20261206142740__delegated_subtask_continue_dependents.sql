ALTER TABLE delegated_subtask ADD COLUMN continue_dependents BOOLEAN NOT NULL DEFAULT FALSE COMMENT '로그인 넘기기의 그만할래요로 이 줄만 그만뒀다. 참이면 뒤에 이어지는 줄이 이 줄을 끝난 앞 작업으로 보고 결과 없이 시작한다';
