-- 플러그인을 쓸 준비를 기다리는 카드(AWAITING_READY)를 30초마다 찾는다. 줄이 쌓여도 표를 모두 읽지 않게 한다.
CREATE INDEX idx_connector_action_handoff_outcome ON connector_action (handoff_outcome);
