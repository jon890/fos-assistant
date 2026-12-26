-- 삭제 전 모든 테이블에 한 행씩 넣는다. 900000001은 검사마다 고유 번호로 치환한다.
-- nullable FK는 참조 대상 삽입 뒤 연결한다. FK 검사와 CHECK는 끄지 않는다.

INSERT INTO agent (id, code, name, hermes_profile, api_base_url, cost_mode, credential_scope, visibility, owner_user_id, enabled, created_at, profile_managed)
VALUES (900000001, 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', 'http://agent-runtime.test', 'SUBSCRIPTION', 'SHARED_HOUSEHOLD', 'PRIVATE', 900000001, 1, '2020-01-01 00:00:00', 0);

INSERT INTO agent_execution (id, user_id, conversation_id, agent_id, profile_name, cost_mode, status, input_tokens, output_tokens, estimated_cost_micros, started_at, output_text, event_observation, question_message_id)
VALUES (900000001, 900000001, 900000001, 900000001, 'coverage-900000001', 'SUBSCRIPTION', 'SUCCEEDED', 17, 23, 123, '2020-01-01 00:00:00', '지워야 할 실행 본문', 'coverage-900000001', 900000001);

INSERT INTO agent_token (id, token_hash, label, created_at, profile_name)
VALUES (900000001, 'coverage-900000001', 'coverage-900000001', '2020-01-01 00:00:00', 'coverage-900000001');

INSERT INTO allowed_person (id, email, display_name, hermes_profile, enabled, created_at)
VALUES (900000001, 'coverage-900000001@example.test', 'coverage-900000001', 'coverage-900000001', 1, '2020-01-01 00:00:00');

INSERT INTO app_user (id, email, display_name, group_id, role, created_at)
VALUES (900000001, 'coverage-900000001@example.test', 'coverage-900000001', 900000001, 'MEMBER', '2020-01-01 00:00:00');

INSERT INTO chat_artifact (id, conversation_id, message_id, path, byte_size, created_at)
VALUES (900000001, 900000001, 900000001, 'coverage-900000001', 1, '2020-01-01 00:00:00');

INSERT INTO chat_attachment (id, conversation_id, message_id, uploaded_by_user_id, original_name, stored_name, content_type, byte_size, expires_at, created_at, position)
VALUES (900000001, 900000001, 900000001, 900000001, 'coverage-900000001', '900000001.png', 'image/png', 1, '2099-01-01 00:00:00', '2020-01-01 00:00:00', 1);

INSERT INTO chat_message (id, conversation_id, role, content, execution_id, created_at)
VALUES (900000001, 900000001, 'USER', 'coverage-900000001', 900000001, '2020-01-01 00:00:00');

INSERT INTO content_draft_creation_request (id, creation_key, identity_key, owner_user_id, conversation_id, profile_name, origin_execution_id, root_execution_id, root_session_id, request_id, request_hash, draft_public_id, status, created_at)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 64, '0')), UNHEX(LPAD(HEX(900000001), 64, '0')), 900000001, 900000001, 'coverage-900000001', 900000001, 900000001, 'coverage-900000001', 'coverage-900000001', UNHEX(REPEAT('01', 32)), '00000000-0000-4000-8000-000900000001', 'CREATED', '2020-01-01 00:00:00');

INSERT INTO content_draft_snapshot (id, public_id, revision_id, owner_user_id, conversation_id, origin_execution_id, agent_id, connection_id, binding_id, connection_updated_at, binding_updated_at, policy_fingerprint, schema_version, compiler_version, payload_fingerprint, snapshot_hash, authorization_fingerprint, created_at, expires_at, action_id, job_status, job_created_at, save_clicked)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 32, '0')), 900000001, 900000001, 900000001, 900000001, 900000001, 900000001, 900000001, '2020-01-01 00:00:00', '2020-01-01 00:00:00', 'coverage-900000001', 1, 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', '2020-01-01 00:00:00', '2099-01-01 00:00:00', 900000001, 'PREVIEW_READY', '2020-01-01 00:00:00', 1);

INSERT INTO conversation (id, user_id, agent_id, hermes_session_id, title, created_at, updated_at, public_id, hermes_root_session_id, auto_turn_count, purpose, pending_messages, found_link_hashes)
VALUES (900000001, 900000001, 900000001, 'coverage-900000001', 'coverage-900000001', '2020-01-01 00:00:00', '2020-01-01 00:00:00', UNHEX(LPAD(HEX(900000001), 32, '0')), 'coverage-root-900000001', 1, 'CHAT', '{"version":1,"held":true,"items":[{"id":900000001,"content":"coverage-900000001","createdAt":"2020-01-01T00:00:00Z"}]}', '0123456789abcdef0123456789abcdef');

INSERT INTO execution_context_source (execution_id, position, source, source_ref, body_mode, freshness, created_at)
VALUES (900000001, 1, 'coverage-900000001', 'coverage-900000001', 'test', 'test', '2020-01-01 00:00:00');

INSERT INTO execution_event (id, execution_id, sequence, event_type, detail, occurred_at)
VALUES (900000001, 900000001, 1, 'TOOL_STARTED', '지워야 할 사건 본문', '2020-01-01 00:00:00');

INSERT INTO execution_skill_use (id, execution_id, skill_name, source, occurred_at)
VALUES (900000001, 900000001, 'coverage-900000001', 'coverage-900000001', '2020-01-01 00:00:00');

INSERT INTO hermes_session_binding (id, profile_name, session_id, user_id, origin_execution_id, root_session_id, parent_session_id, created_at, wake_eligible, goal_preview, stopped_at, result_status, result_text, result_key_id, result_delivered_at, notice_message_id)
VALUES (900000001, 'coverage-900000001', 'coverage-900000001', 900000001, 900000001, 'coverage-900000001', 'coverage-900000001', '2020-01-01 00:00:00', TRUE, 'coverage-goal', '2020-01-01 00:01:00', 'SUCCEEDED', 'coverage-result', 900000001, '2020-01-01 00:02:00', 900000001);

INSERT INTO memory (id, scope, owner_user_id, group_id, title, content, always_inject, status, proposed_by_execution_id, accepted_by_user_id, accepted_at, created_at, updated_at, collection, entry_type, retrieval, revision)
VALUES (900000001, 'USER', 900000001, 900000001, 'coverage-900000001', 'coverage-900000001', 1, 'ACCEPTED', 900000001, 900000001, '2020-01-01 00:00:00', '2020-01-01 00:00:00', '2020-01-01 00:00:00', 'coverage-900000001', 'MEMORY', 'ALWAYS', 1);

INSERT INTO memory_capture (id, memory_id, user_id, conversation_id, execution_id, kind, created_at)
VALUES (900000001, 900000001, 900000001, 900000001, 900000001, 'CREATED', '2020-01-01 00:00:00');

INSERT INTO memory_revision (memory_id, revision, change_type, scope, owner_user_id, group_id, collection, entry_type, status, title, content, retrieval, changed_at)
VALUES (900000001, 1, 'UPDATED', 'USER', 900000001, 900000001, 'coverage-900000001', 'MEMORY', 'ACCEPTED', 'coverage-900000001', 'coverage-900000001', 'ALWAYS', '2020-01-01 00:00:00');

INSERT INTO group_setting (group_id, setting_key, setting_value)
VALUES (900000001, 'coverage-900000001', '{}');

INSERT INTO server_secret (name, created_at)
VALUES ('900000001', '2020-01-01 00:00:00');

INSERT INTO browser_login_site_display (site, display_name, name_host, name_read_at)
VALUES ('900000001', 'coverage-900000001', '900000001', '2020-01-01 00:00:00');

-- 닫힌 줄이다. 열린 줄을 넣으면 그 검사의 실행을 여는 요청을 모두 거절한다.
INSERT INTO deploy_pause (id, forced, started_at, drained_at, closed_at, close_reason, open_slot)
VALUES (900000001, FALSE, '2020-01-01 00:00:00', '2020-01-01 00:00:00', '2020-01-01 00:01:00', 'RELEASED', NULL);

INSERT INTO result_delivery (id, conversation_id, status, attempt_count, created_at, updated_at, items_json, last_attempt_status, last_attempt_execution_id, last_attempt_started_at)
VALUES (900000001, 900000001, 'DELIVERING', 1, '2020-01-01 00:00:00', '2020-01-01 00:00:00', '{"version":1,"items":[{"source":"coverage-900000001","resultKey":"coverage-900000001"}]}', 'RUNNING', 900000001, '2020-01-01 00:00:00');

INSERT INTO subagent_usage_job (id, execution_id, child_session_id, profile_name, api_base_url, status, created_at, next_attempt_at, expires_at, attempts, backoff_attempts)
VALUES (900000001, 900000001, 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', 'RECORDED', '2020-01-01 00:00:00', '2020-01-01 00:00:00', '2099-01-01 00:00:00', 1, 1);

INSERT INTO knowledge_seed (user_id, state, attempts, proactive_check_id, updated_at)
VALUES (900000001, 'DONE', 0, 900000001, '2020-01-01 00:00:00');

INSERT INTO user_data_key (id, user_id, kek_id, wrapped_key, created_at)
VALUES (900000001, 900000001, 'coverage-900000001', 'coverage-900000001', '2020-01-01 00:00:00');

INSERT INTO agent_memory_collection (agent_id, collection, created_at)
VALUES (900000001, 'coverage-900000001', '2020-01-01 00:00:00');

INSERT INTO agent_memory_collection_change (id, agent_id, collection, change_type, changed_by_user_id, changed_at)
VALUES (900000001, 900000001, 'coverage-900000001', 'GRANTED', 900000001, '2020-01-01 00:00:00');

INSERT INTO connector_action (id, public_id, user_id, connector_id, hermes_tool, decision, passed, status, origin_execution_id, conversation_id, dedupe_key, args_json, args_sha256, result_text, created_at, check_tree)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 32, '0')), 900000001, 'coverage-900000001', 'coverage-900000001', 'ALLOWED', 1, 'EXECUTED', 900000001, 900000001, 'coverage-900000001', '{"private":"지울 인자"}', 'coverage-900000001', '지울 결과', '2020-01-01 00:00:00', 1);

INSERT INTO connector_connection (id, user_id, connector_id, status, fields, created_at, updated_at, undeclared_tools, vault_stored)
VALUES (900000001, 900000001, 'coverage-900000001', 'CONNECTED', '{"values":{"field":"coverage-900000001"}}', '2020-01-01 00:00:00', '2020-01-01 00:00:00', 1, 1);

INSERT INTO content_draft (id, public_id, conversation_id, owner_user_id, current_revision, created_at, expires_at)
VALUES (900000001, '00000000-0000-4000-8000-000900000001', 900000001, 900000001, 1, '2020-01-01 00:00:00', '2099-01-01 00:00:00');

INSERT INTO content_draft_creation_call (id, call_key, identity_key, creation_request_id, session_id, tool_call_id)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 64, '0')), UNHEX(LPAD(HEX(900000001), 64, '0')), 900000001, 'coverage-900000001', 'coverage-900000001');

INSERT INTO delegated_subtask (id, work_id, seq, create_key, user_id, conversation_id, origin_execution_id, agent_id, name_text, task_text, depends_on, status, queued_at, runtime_session_id, correlation_session_id, created_at, updated_at)
VALUES (900000001, 900000001, 0, 'coverage-900000001', 900000001, 900000001, 900000001, 900000001, 'coverage-900000001', 'coverage-900000001', '[]', 'WAITING', '2020-01-01 00:00:00', 'coverage-900000001', 'coverage-900000001', '2020-01-01 00:00:00', '2020-01-01 00:00:00');

INSERT INTO decision_feedback_event (id, user_id, subject_type, subject_key, event_type, actor, contract_version, occurred_at)
VALUES (900000001, 900000001, 'FOLLOW_UP', 'coverage-900000001', 'SURFACED', 'USER', 1, '2020-01-01 00:00:00');

INSERT INTO follow_up (id, public_id, user_id, conversation_id, proposed_by_execution_id, title, title_key, waiting, status, created_at, updated_at)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 32, '0')), 900000001, 900000001, 900000001, 'coverage-900000001', 'coverage-900000001', 1, 'coverage-900000001', '2020-01-01 00:00:00', '2020-01-01 00:00:00');

INSERT INTO media_observation (id, attachment_id, conversation_id, owner_user_id, revision, source_fingerprint, status, provenance_kind, schema_version, prompt_version, origin_execution_id, request_id, request_hash, body, body_key_id, created_at, expires_at)
VALUES (900000001, 900000001, 900000001, 900000001, 1, 'coverage-900000001', 'VALID', 'coverage-900000001', 1, 'coverage-900000001', 900000001, '00000000-0000-0000-0000-000000000001', 'coverage-900000001', '암호화 관찰 대역', 900000001, '2020-01-01 00:00:00', '2099-01-01 00:00:00');

INSERT INTO notification (id, public_id, user_id, kind, title, body, created_at)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 32, '0')), 900000001, 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', '2020-01-01 00:00:00');

INSERT INTO product_offer (id, public_id, user_id, conversation_id, origin_execution_id, connector_id, binding_id, dedupe_key, snapshot, snapshot_key_id, status, expires_at, created_at)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 32, '0')), 900000001, 900000001, 900000001, 'coverage-900000001', 900000001, 'coverage-900000001', '지울 카드 원문', 900000001, 'OPEN', '2020-01-01 00:30:00', '2020-01-01 00:00:00');

INSERT INTO proactive_check (id, user_id, agent_id, conversation_id, trigger_type, status, tool_calls, delegations, started_at, writes_allowed, report_json, report_key_id)
VALUES (900000001, 900000001, 900000001, 900000001, 'MANUAL', 'SUCCEEDED', 1, 1, '2020-01-01 00:00:00', 1, '암호화 보고 대역', 900000001);

INSERT INTO task (id, public_id, owner_user_id, agent_id, title, state, conversation_mode, conversation_id, notify, created_at, updated_at, kind, trigger_type, missed_policy)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 32, '0')), 900000001, 900000001, 'coverage-900000001', 'ACTIVE', 'NEW_PER_RUN', 900000001, 'ALWAYS', '2020-01-01 00:00:00', '2020-01-01 00:00:00', 'TURN', 'CRON', 'SKIP');

INSERT INTO browser_saved_login (id, user_id, site, login_host, username_sealed, password_sealed, content_key_id, status, enabled, saved_at, history, version)
VALUES (900000001, 900000001, 'coverage-900000001.example', 'login.coverage-900000001.example', 'v1.coverage', 'v1.coverage', 900000001, 'READY', 1, '2020-01-01 00:00:00', '{"days":[],"attempts":[]}', 0);

INSERT INTO user_browser (id, user_id, status, profile_key, created_at, updated_at, version)
VALUES (900000001, 900000001, 'STOPPED', LOWER(LPAD(HEX(900000001), 64, '0')), '2020-01-01 00:00:00', '2020-01-01 00:00:00', 1);

INSERT INTO agent_connector_binding (id, agent_id, connection_id, status, restart_required, desired_enabled, created_at, updated_at)
VALUES (900000001, 900000001, 900000001, 'coverage-900000001', 1, 1, '2020-01-01 00:00:00', '2020-01-01 00:00:00');

INSERT INTO connector_action_execution (action_id, connection_id, binding_id, connection_updated_at, binding_updated_at, execution_args_json, summary_json, scope_json, execution_args_sha256, scope_sha256, request_key, protocol, created_at)
VALUES (900000001, 900000001, 900000001, '2020-01-01 00:00:00', '2020-01-01 00:00:00', 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', '2020-01-01 00:00:00');

INSERT INTO content_draft_revision (id, draft_id, revision, status, schema_version, created_at, body, body_key_id, assets_json)
VALUES (900000001, 900000001, 1, 'VALID', 1, '2020-01-01 00:00:00', '암호화 본문 대역', 900000001, '[{"position":1,"attachmentId":900000001,"sourceFingerprint":"coverage-900000001","observationId":null,"observationRevision":null}]');

INSERT INTO task_run (id, public_id, task_id, owner_user_id, scheduled_for, status, conversation_id, execution_id, created_at)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 32, '0')), 900000001, 900000001, '2020-01-01 00:00:00', 'coverage-900000001', 900000001, 900000001, '2020-01-01 00:00:00');

UPDATE connector_action SET agent_id = 900000001, status = 'SUCCEEDED', risk = 'WRITE' WHERE id = 900000001;
UPDATE connector_action SET args_key_id = 900000001, result_key_id = 900000001 WHERE id = 900000001;
UPDATE connector_action SET payment_root_id = 900000001, payment_flow = 'coverage-900000001', payment_flow_key_id = 900000001, payment_wait_since = '2020-01-01 00:00:00' WHERE id = 900000001;
UPDATE connector_action_execution SET content_key_id = 900000001 WHERE action_id = 900000001;
UPDATE connector_action_execution SET resubmit_evidence = 'coverage-900000001', resubmit_claimed_at = '2020-01-01 00:00:00' WHERE action_id = 900000001;
UPDATE agent_execution SET output_key_id = 900000001 WHERE id = 900000001;
UPDATE agent_execution SET progress_line = 'coverage-900000001', progress_key_id = 900000001 WHERE id = 900000001;
UPDATE agent_execution SET task_title = 'coverage-900000001', task_title_key_id = 900000001 WHERE id = 900000001;
UPDATE agent_execution SET ask_text = 'coverage-900000001', ask_key_id = 900000001, asked_at = CURRENT_TIMESTAMP(6) WHERE id = 900000001;
UPDATE conversation SET title_key_id = 900000001 WHERE id = 900000001;
UPDATE decision_feedback_event SET conversation_id = 900000001 WHERE id = 900000001;
UPDATE decision_feedback_event SET origin_execution_id = 900000001 WHERE id = 900000001;
UPDATE proactive_check SET root_execution_id = 900000001 WHERE id = 900000001;

INSERT INTO quality_run (id, public_id, group_id, kind, trigger_type, status, started_at, item_count, model_call_count, result_json, requested_by_user_id, created_at)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 32, '0')), 900000001, 'DEPLOY_CHECK', 'PIPELINE', 'RUNNING', '2020-01-01 00:00:00', 0, 0, '[]', NULL, '2020-01-01 00:00:00');

INSERT INTO quality_model_call (quality_run_id, execution_id, session_id, turn_key, sequence_no, expected_count)
VALUES (900000001, 900000001, 'coverage-900000001', LPAD('1', 64, '0'), 1, NULL);

INSERT INTO work_log (id, public_id, user_id, agent_id, agent_name, conversation_public_id, execution_id, kind, target, summary, source_key, occurred_at, raw_sealed, raw_key_id)
VALUES (900000001, UNHEX(LPAD(HEX(900000001), 32, '0')), 900000001, 900000001, 'coverage-900000001', UNHEX(LPAD(HEX(900000001), 32, '0')), 900000001, 'WRITE', 'coverage-900000001', 'coverage-900000001', 'coverage-900000001', '2020-01-01 00:00:00', 'v1.coverage', 900000001);

INSERT INTO user_site_notice (id, user_id, kind, site)
VALUES (900000001, 900000001, 'KEEP', 'coverage-900000001');

INSERT INTO user_purchase_reach (id, user_id, site, stage, reached_at)
VALUES (900000001, 900000001, 'coverage-900000001', 'ITEM', '2020-01-01 00:00:00');
