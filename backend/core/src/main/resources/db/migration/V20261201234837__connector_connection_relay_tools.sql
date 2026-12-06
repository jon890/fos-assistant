-- 사용자 비밀값 보관 PR3b: 원격 서버가 값 없는 목록 요청을 거절할 때 Control Plane 중계가 답할 마지막 목록이다.
-- 등록과 연결 확인, 옮기기가 원격 서버에서 받은 initialize 결과와 tools/list 결과를 JSON 으로 둔다. 비밀이 아니다.
ALTER TABLE connector_connection ADD COLUMN relay_tools TEXT NULL COMMENT '원격 중계가 값 없는 목록 요청이 거절될 때 답할 initialize 와 tools/list 결과 JSON. 로컬과 칸 없는 원격 플러그인, 옮기기 전 원격 연결은 비어 있다';
