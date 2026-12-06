ALTER TABLE agent_execution ADD COLUMN progress_line VARCHAR(1024) NULL COMMENT '맡긴 실행의 마지막 중간 안내 한 줄(평문 200자 이하). progress_key_id 가 있으면 암호문이다. 실행이 도는 동안만 적고, 안내가 없었거나 이 칸이 생기기 전의 실행이면 NULL';
ALTER TABLE agent_execution ADD COLUMN progress_key_id BIGINT NULL COMMENT 'progress_line 암호화에 쓴 사용자 데이터 key 번호. NULL 이면 progress_line 은 평문이거나 비어 있다';
