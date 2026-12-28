/**
 * 커리어 데이터 파일의 스키마 단계다. 실행기가 열 때 `user_version` 보다 큰 단계만 적용한다.
 * 이미 적용된 단계는 고치지 않고 새 단계를 뒤에 더한다.
 *
 * 테이블과 열 이름은 커리어 Backend 의 MySQL 스키마와 같다. 시각은 UTC ISO 문자열,
 * 날짜는 `YYYY-MM-DD` 문자열, JSON 은 문자열, 참·거짓은 1 과 0 으로 저장한다.
 */
const STEP_1 = `
CREATE TABLE request_receipts (
  idempotency_key TEXT PRIMARY KEY,
  request_hash TEXT NOT NULL,
  response_status INTEGER NOT NULL,
  response_body TEXT NOT NULL,
  created_at TEXT NOT NULL
);

CREATE TABLE position_analysis_policy (
  singleton_id INTEGER PRIMARY KEY CHECK (singleton_id = 1),
  daily_analysis_limit INTEGER NOT NULL,
  priority_slots INTEGER NOT NULL,
  aging_slots INTEGER NOT NULL,
  stale_after_days INTEGER NOT NULL,
  default_company_tier INTEGER NOT NULL,
  daily_company_tier_limit INTEGER NOT NULL,
  company_tier_stale_after_days INTEGER NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE company_preferences (
  company_key TEXT PRIMARY KEY,
  company_name TEXT NOT NULL,
  tier INTEGER,
  disposition TEXT NOT NULL,
  tech_blog_feed_url TEXT,
  github_org TEXT,
  dart_corp_code TEXT,
  blind_company_slug TEXT,
  updated_at TEXT NOT NULL
);

CREATE TABLE position_exclusions (
  position_exclusion_id TEXT PRIMARY KEY,
  scope TEXT NOT NULL,
  company_key TEXT,
  source_key TEXT,
  identity_hash TEXT,
  normalized_url TEXT,
  title_keywords_json TEXT,
  decision_kind TEXT NOT NULL,
  reason TEXT NOT NULL,
  evidence_urls_json TEXT NOT NULL,
  confidence TEXT,
  decided_at TEXT NOT NULL,
  expires_at TEXT
);

CREATE TABLE company_evidence (
  company_evidence_id TEXT PRIMARY KEY,
  company_key TEXT NOT NULL,
  source_type TEXT NOT NULL,
  url TEXT NOT NULL,
  title TEXT,
  summary TEXT NOT NULL,
  payload_json TEXT NOT NULL,
  observed_at TEXT NOT NULL,
  valid_until TEXT NOT NULL,
  UNIQUE (company_key, source_type, url)
);
CREATE INDEX idx_company_evidence_valid ON company_evidence (company_key, valid_until);

CREATE TABLE position_sources (
  source_key TEXT PRIMARY KEY,
  enabled INTEGER NOT NULL
);

CREATE TABLE positions (
  position_id TEXT PRIMARY KEY,
  source_key TEXT NOT NULL,
  identity_hash TEXT NOT NULL,
  normalized_url TEXT NOT NULL,
  company_key TEXT NOT NULL,
  company_name TEXT NOT NULL,
  title TEXT NOT NULL,
  lifecycle TEXT NOT NULL,
  first_seen_at TEXT NOT NULL,
  last_seen_at TEXT NOT NULL,
  pending_since TEXT,
  UNIQUE (source_key, identity_hash)
);
CREATE INDEX idx_positions_company ON positions (company_key, lifecycle);

CREATE TABLE position_versions (
  position_version_id TEXT PRIMARY KEY,
  position_id TEXT NOT NULL,
  content_hash TEXT NOT NULL,
  snapshot_json TEXT NOT NULL,
  observed_at TEXT NOT NULL,
  UNIQUE (position_id, content_hash)
);

CREATE TABLE position_collection_runs (
  run_id TEXT PRIMARY KEY,
  idempotency_key TEXT NOT NULL UNIQUE,
  collected_at TEXT NOT NULL,
  status TEXT NOT NULL,
  active_count INTEGER NOT NULL,
  personal_excluded_count INTEGER NOT NULL
);

CREATE TABLE position_collection_items (
  run_id TEXT NOT NULL,
  position_id TEXT NOT NULL,
  position_version_id TEXT NOT NULL,
  posting_status TEXT NOT NULL,
  close_urgency TEXT NOT NULL,
  PRIMARY KEY (run_id, position_id)
);
CREATE INDEX idx_position_collection_items_position ON position_collection_items (position_id);
CREATE INDEX idx_position_collection_items_version ON position_collection_items (position_version_id);

CREATE TABLE position_source_run_diagnostics (
  run_id TEXT NOT NULL,
  source_key TEXT NOT NULL,
  status TEXT NOT NULL,
  collected_count INTEGER NOT NULL,
  imported_count INTEGER NOT NULL,
  skipped_count INTEGER NOT NULL,
  failed_count INTEGER NOT NULL,
  public_message TEXT NOT NULL,
  PRIMARY KEY (run_id, source_key)
);

CREATE TABLE company_tier_assessment_runs (
  company_tier_run_id TEXT PRIMARY KEY,
  collection_run_id TEXT NOT NULL UNIQUE,
  candidate_context_version TEXT NOT NULL,
  contract_version INTEGER NOT NULL,
  status TEXT NOT NULL,
  assessed_now_count INTEGER NOT NULL,
  created_at TEXT NOT NULL,
  completed_at TEXT
);

CREATE TABLE company_tier_assessment_run_items (
  company_tier_run_id TEXT NOT NULL,
  company_key TEXT NOT NULL,
  company_name TEXT NOT NULL,
  selection_order INTEGER NOT NULL,
  assessment_status TEXT NOT NULL,
  selection_reason TEXT NOT NULL,
  prior_tier INTEGER,
  active_position_count INTEGER NOT NULL,
  result_status TEXT NOT NULL,
  company_tier_assessment_id TEXT,
  failure_code TEXT,
  attempt_count INTEGER NOT NULL,
  completed_at TEXT,
  PRIMARY KEY (company_tier_run_id, company_key),
  UNIQUE (company_tier_run_id, selection_order)
);
CREATE INDEX idx_company_tier_items_company ON company_tier_assessment_run_items (company_key, result_status);

CREATE TABLE company_tier_assessments (
  company_tier_assessment_id TEXT PRIMARY KEY,
  company_key TEXT NOT NULL,
  company_name TEXT NOT NULL,
  candidate_context_version TEXT NOT NULL,
  contract_version INTEGER NOT NULL,
  created_by_company_tier_run_id TEXT,
  recommended_tier INTEGER,
  confidence TEXT,
  reason TEXT NOT NULL,
  assessment TEXT,
  signals_json TEXT NOT NULL,
  evidence_json TEXT NOT NULL,
  assumptions_json TEXT NOT NULL,
  assessed_at TEXT NOT NULL,
  valid_until TEXT NOT NULL
);
CREATE INDEX idx_company_tier_assessment_lookup
  ON company_tier_assessments (company_key, candidate_context_version, contract_version, valid_until, assessed_at);

CREATE TABLE position_analysis_runs (
  analysis_run_id TEXT PRIMARY KEY,
  collection_run_id TEXT NOT NULL UNIQUE,
  candidate_context_version TEXT NOT NULL,
  contract_version INTEGER NOT NULL,
  status TEXT NOT NULL,
  analyzed_now_count INTEGER NOT NULL,
  created_at TEXT NOT NULL,
  completed_at TEXT
);

CREATE TABLE position_analysis_run_items (
  analysis_run_id TEXT NOT NULL,
  position_id TEXT NOT NULL,
  position_version_id TEXT NOT NULL,
  selection_order INTEGER NOT NULL,
  analysis_status TEXT NOT NULL,
  selection_reason TEXT NOT NULL,
  company_tier INTEGER NOT NULL,
  company_tier_source TEXT NOT NULL,
  company_tier_assessment_id TEXT,
  result_status TEXT NOT NULL,
  analysis_id TEXT,
  failure_code TEXT,
  attempt_count INTEGER NOT NULL,
  completed_at TEXT,
  PRIMARY KEY (analysis_run_id, position_id),
  UNIQUE (analysis_run_id, selection_order)
);

CREATE TABLE position_analyses (
  analysis_id TEXT PRIMARY KEY,
  position_id TEXT NOT NULL,
  position_version_id TEXT NOT NULL,
  candidate_context_version TEXT NOT NULL,
  contract_version INTEGER NOT NULL,
  created_by_analysis_run_id TEXT,
  analyzed_at TEXT NOT NULL,
  valid_until TEXT NOT NULL,
  company_tier_at_analysis INTEGER NOT NULL,
  decision TEXT NOT NULL,
  fit_score INTEGER NOT NULL,
  role_fit INTEGER NOT NULL,
  scope_upside INTEGER NOT NULL,
  company_opportunity INTEGER NOT NULL,
  constraints_score INTEGER NOT NULL,
  reason TEXT NOT NULL,
  details_json TEXT NOT NULL,
  next_actions_json TEXT NOT NULL,
  UNIQUE (position_version_id, candidate_context_version, contract_version)
);
CREATE INDEX idx_position_analyses_position ON position_analyses (position_id);

CREATE TABLE position_recommendation_runs (
  recommendation_run_id TEXT PRIMARY KEY,
  analysis_run_id TEXT NOT NULL UNIQUE,
  collection_run_id TEXT NOT NULL,
  generated_at TEXT NOT NULL,
  analyzed_now_count INTEGER NOT NULL,
  reused_count INTEGER NOT NULL,
  pending_count INTEGER NOT NULL,
  pending_candidates_json TEXT NOT NULL,
  personal_excluded_count INTEGER NOT NULL
);

CREATE TABLE position_recommendation_items (
  recommendation_run_id TEXT NOT NULL,
  position_id TEXT NOT NULL,
  analysis_id TEXT NOT NULL,
  rank_number INTEGER NOT NULL,
  decision TEXT NOT NULL,
  company_tier INTEGER NOT NULL,
  company_tier_source TEXT NOT NULL,
  company_tier_assessment_id TEXT,
  PRIMARY KEY (recommendation_run_id, position_id),
  UNIQUE (recommendation_run_id, rank_number)
);

CREATE TABLE study_sources (
  source_key TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  category TEXT NOT NULL,
  adapter TEXT NOT NULL,
  url TEXT,
  feed_url TEXT,
  enabled INTEGER NOT NULL,
  note TEXT,
  version INTEGER NOT NULL,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE study_source_cursors (
  source_key TEXT NOT NULL,
  mode TEXT NOT NULL,
  cursor_json TEXT,
  version INTEGER NOT NULL,
  updated_at TEXT NOT NULL,
  PRIMARY KEY (source_key, mode)
);

CREATE TABLE study_materials (
  content_key TEXT PRIMARY KEY,
  canonical_url TEXT NOT NULL,
  url TEXT NOT NULL,
  title TEXT NOT NULL,
  published TEXT NOT NULL,
  published_at TEXT,
  excerpt TEXT,
  kind TEXT NOT NULL,
  first_collected_at TEXT NOT NULL,
  last_collected_at TEXT NOT NULL
);
CREATE INDEX idx_study_materials_published ON study_materials (published_at, content_key);

CREATE TABLE study_material_sources (
  content_key TEXT NOT NULL,
  source_key TEXT NOT NULL,
  first_collected_at TEXT NOT NULL,
  PRIMARY KEY (content_key, source_key)
);

CREATE TABLE study_recommendation_control (
  singleton_id INTEGER PRIMARY KEY CHECK (singleton_id = 1),
  history_version INTEGER NOT NULL,
  updated_at TEXT NOT NULL
);
INSERT INTO study_recommendation_control (singleton_id, history_version, updated_at)
VALUES (1, 0, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'));

CREATE TABLE study_recommendation_runs (
  report_id TEXT PRIMARY KEY,
  generated_at TEXT NOT NULL,
  candidate_context_version TEXT NOT NULL,
  created_at TEXT NOT NULL
);
CREATE INDEX idx_study_recommendation_runs_generated ON study_recommendation_runs (generated_at, report_id);

CREATE TABLE study_recommendation_topics (
  report_id TEXT NOT NULL,
  topic_key TEXT NOT NULL,
  title TEXT NOT NULL,
  career_question TEXT,
  position INTEGER NOT NULL,
  PRIMARY KEY (report_id, topic_key),
  UNIQUE (report_id, position)
);

CREATE TABLE study_recommended_materials (
  report_id TEXT NOT NULL,
  content_key TEXT NOT NULL UNIQUE,
  topic_key TEXT NOT NULL,
  summary TEXT,
  reason TEXT,
  career_value TEXT,
  position INTEGER NOT NULL,
  PRIMARY KEY (report_id, content_key),
  UNIQUE (report_id, topic_key, position)
);

CREATE TABLE study_material_verdicts (
  content_key TEXT NOT NULL,
  candidate_context_version TEXT NOT NULL,
  verdict TEXT NOT NULL,
  reason TEXT NOT NULL,
  report_id TEXT NOT NULL,
  judged_at TEXT NOT NULL,
  valid_until TEXT NOT NULL,
  PRIMARY KEY (content_key, candidate_context_version)
);

CREATE TABLE study_publications (
  publication_id TEXT PRIMARY KEY,
  report_id TEXT NOT NULL,
  channel TEXT NOT NULL,
  url TEXT,
  external_id TEXT,
  published_at TEXT NOT NULL
);
CREATE INDEX idx_study_publications_report ON study_publications (report_id);
`;

/** 면접 연습 묶음이다. 1단계에서 만든 파일(`user_version = 1`)에는 이 단계만 적용된다. */
const STEP_2 = `
CREATE TABLE interview_topic_progress (
  drill_type TEXT NOT NULL,
  topic TEXT NOT NULL,
  pass_count INTEGER NOT NULL DEFAULT 0,
  fail_count INTEGER NOT NULL DEFAULT 0,
  next_review_date TEXT,
  last_passed_date TEXT,
  updated_at TEXT NOT NULL,
  PRIMARY KEY (drill_type, topic)
);

CREATE TABLE interview_attempts (
  attempt_id TEXT PRIMARY KEY,
  drill_type TEXT NOT NULL,
  topic TEXT NOT NULL,
  question_id TEXT NOT NULL,
  question TEXT NOT NULL,
  score TEXT NOT NULL,
  feedback TEXT,
  evaluated_on TEXT NOT NULL,
  target_company TEXT,
  target_role TEXT,
  target_value_axis TEXT,
  root_question_id TEXT,
  parent_question TEXT,
  follow_up_depth INTEGER,
  follow_up_axis TEXT,
  stop_reason TEXT,
  created_at TEXT NOT NULL,
  FOREIGN KEY (drill_type, topic) REFERENCES interview_topic_progress (drill_type, topic)
);
CREATE INDEX idx_interview_attempts_topic ON interview_attempts (drill_type, topic, created_at);

CREATE TABLE interview_personal_questions (
  question_id TEXT PRIMARY KEY,
  drill_type TEXT NOT NULL,
  topic TEXT NOT NULL,
  enabled INTEGER NOT NULL,
  payload TEXT NOT NULL,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);
CREATE INDEX idx_interview_personal_questions_type ON interview_personal_questions (drill_type, enabled);
`;

/**
 * 면접 질문 출처와 그 기본값이다. 단계는 파일마다 한 번만 적용되므로 사용자가 끈 기본 출처가 되살아나지 않는다.
 * 공부 자료의 `study_sources` 와는 같은 발행처를 따로 켜고 끄고, 칸과 어댑터도 달라 표를 나눈다.
 */
const STEP_3 = `
CREATE TABLE interview_sources (
  source_key TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  source_class TEXT NOT NULL,
  usages_json TEXT NOT NULL,
  topics_json TEXT NOT NULL,
  url TEXT NOT NULL,
  feed_url TEXT,
  adapter TEXT NOT NULL,
  enabled INTEGER NOT NULL,
  note TEXT,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

INSERT INTO interview_sources
  (source_key, title, source_class, usages_json, topics_json, url, feed_url, adapter, enabled, created_at, updated_at)
SELECT column1, column2, column3, column4, column5, column6, column7, column8, 1,
       strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
FROM (VALUES
  ('spring-framework-docs', 'Spring Framework Reference', 'official-reference', '["answer-authority","coverage-map"]', '["java-spring"]', 'https://docs.spring.io/spring-framework/reference/', NULL, 'page'),
  ('postgresql-docs', 'PostgreSQL Documentation', 'official-reference', '["answer-authority","coverage-map"]', '["database"]', 'https://www.postgresql.org/docs/current/', NULL, 'page'),
  ('kubernetes-docs', 'Kubernetes Documentation', 'official-reference', '["answer-authority","coverage-map"]', '["operations","system-design"]', 'https://kubernetes.io/docs/concepts/', NULL, 'page'),
  ('opensearch-docs', 'OpenSearch Documentation', 'official-reference', '["answer-authority","coverage-map"]', '["database","ai-platform"]', 'https://docs.opensearch.org/latest/', NULL, 'page'),
  ('vllm-docs', 'vLLM Documentation', 'official-reference', '["answer-authority","coverage-map"]', '["operations","ai-platform"]', 'https://docs.vllm.ai/en/latest/', NULL, 'static'),
  ('mcp-specification', 'Model Context Protocol Specification', 'official-reference', '["answer-authority","coverage-map"]', '["system-design","ai-platform"]', 'https://modelcontextprotocol.io/specification/', NULL, 'page'),
  ('anthropic-engineering', 'Anthropic Engineering', 'engineering-practice', '["scenario-discovery"]', '["operations","system-design","ai-platform"]', 'https://www.anthropic.com/engineering', NULL, 'page'),
  ('toss-tech', '토스 tech', 'engineering-practice', '["scenario-discovery"]', '["java-spring","database","operations","system-design","ai-platform"]', 'https://toss.tech/tech', 'https://toss.tech/rss.xml', 'feed'),
  ('woowahan-tech', '우아한형제들 기술 블로그', 'engineering-practice', '["scenario-discovery"]', '["java-spring","database","operations","system-design"]', 'https://techblog.woowahan.com/', NULL, 'page'),
  ('naver-d2', '네이버 D2', 'engineering-practice', '["scenario-discovery"]', '["java-spring","database","cs","operations","system-design","ai-platform"]', 'https://d2.naver.com/home', 'https://d2.naver.com/d2.atom', 'feed'),
  ('line-engineering', 'LINE Engineering', 'engineering-practice', '["scenario-discovery"]', '["java-spring","database","operations","system-design","ai-platform"]', 'https://engineering.linecorp.com/ko', 'https://engineering.linecorp.com/ko/feed/', 'feed'),
  ('netflix-techblog', 'Netflix Technology Blog', 'engineering-practice', '["scenario-discovery"]', '["database","operations","system-design","ai-platform"]', 'https://netflixtechblog.com/', 'https://medium.com/feed/netflix-techblog', 'feed'),
  ('aws-architecture-blog', 'AWS Architecture Blog', 'engineering-practice', '["scenario-discovery"]', '["operations","system-design","ai-platform"]', 'https://aws.amazon.com/blogs/architecture/', 'https://aws.amazon.com/blogs/architecture/feed/', 'feed'),
  ('goto-conferences', 'GOTO Conferences', 'conference-talk', '["scenario-discovery"]', '["java-spring","database","cs","operations","system-design","ai-platform"]', 'https://www.youtube.com/@GOTO-', NULL, 'youtube'),
  ('devoxx', 'Devoxx', 'conference-talk', '["scenario-discovery"]', '["java-spring","cs","operations","system-design","ai-platform"]', 'https://www.youtube.com/@DevoxxForever', NULL, 'youtube'),
  ('system-design-primer', 'System Design Primer', 'open-source-guide', '["coverage-map"]', '["database","cs","operations","system-design"]', 'https://github.com/donnemartin/system-design-primer', NULL, 'static'),
  ('coding-interview-university', 'Coding Interview University', 'open-source-guide', '["coverage-map"]', '["cs","system-design"]', 'https://github.com/jwasham/coding-interview-university', NULL, 'static'),
  ('tech-interview-handbook', 'Tech Interview Handbook', 'open-source-guide', '["coverage-map"]', '["cs","system-design","behavioral"]', 'https://github.com/yangshun/tech-interview-handbook', NULL, 'static')
);
`;

/**
 * 원티드 상세를 하루 몇 건까지 다시 불렀는지 소스 행에 센다.
 * 공고 행의 detail_asked_at 은 마지막으로 상세를 물어본 시각이다.
 * 상태와 확인 시각과는 따로라, 응답이 없어도 다음 날 맨 앞으로 오지 않는다.
 */
const STEP_4 = `
ALTER TABLE position_sources ADD COLUMN detail_recheck_day TEXT;
ALTER TABLE position_sources ADD COLUMN detail_recheck_used INTEGER NOT NULL DEFAULT 0;
ALTER TABLE positions ADD COLUMN detail_asked_at TEXT;
`;

/**
 * 분석은 고치지 않고 더한다. 같은 공고 판의 유일 제약을 풀고 모델 칸을 더한다.
 * 옛 줄의 값과 유효 기간은 그대로 옮긴다.
 * 원티드 상세를 다시 부른 횟수 칸이 4단계이므로 이 옮기기는 5단계다.
 */
const STEP_5 = `
CREATE TABLE position_analyses_v5 (
  analysis_id TEXT PRIMARY KEY,
  position_id TEXT NOT NULL,
  position_version_id TEXT NOT NULL,
  candidate_context_version TEXT NOT NULL,
  contract_version INTEGER NOT NULL,
  created_by_analysis_run_id TEXT,
  analyzed_at TEXT NOT NULL,
  valid_until TEXT,
  company_tier_at_analysis INTEGER NOT NULL,
  decision TEXT NOT NULL,
  fit_score INTEGER NOT NULL,
  role_fit INTEGER NOT NULL,
  scope_upside INTEGER NOT NULL,
  company_opportunity INTEGER NOT NULL,
  constraints_score INTEGER NOT NULL,
  reason TEXT NOT NULL,
  details_json TEXT NOT NULL,
  next_actions_json TEXT NOT NULL,
  analyzed_model TEXT,
  analyzed_model_tier TEXT
);
INSERT INTO position_analyses_v5 (
  analysis_id, position_id, position_version_id, candidate_context_version,
  contract_version, created_by_analysis_run_id, analyzed_at, valid_until,
  company_tier_at_analysis, decision, fit_score, role_fit, scope_upside,
  company_opportunity, constraints_score, reason, details_json, next_actions_json,
  analyzed_model, analyzed_model_tier
)
SELECT
  analysis_id, position_id, position_version_id, candidate_context_version,
  contract_version, created_by_analysis_run_id, analyzed_at, valid_until,
  company_tier_at_analysis, decision, fit_score, role_fit, scope_upside,
  company_opportunity, constraints_score, reason, details_json, next_actions_json,
  NULL, NULL
FROM position_analyses;
DROP TABLE position_analyses;
ALTER TABLE position_analyses_v5 RENAME TO position_analyses;
CREATE INDEX idx_position_analyses_position ON position_analyses (position_id);
CREATE INDEX idx_position_analyses_lookup
  ON position_analyses (position_version_id, candidate_context_version, contract_version, analyzed_at);

ALTER TABLE position_analysis_runs ADD COLUMN analyzed_model TEXT;
ALTER TABLE position_analysis_runs ADD COLUMN analyzed_model_tier TEXT;
ALTER TABLE position_recommendation_runs ADD COLUMN previous_basis_json TEXT;
ALTER TABLE position_recommendation_runs ADD COLUMN save_nudge_shown INTEGER NOT NULL DEFAULT 0;
ALTER TABLE position_collection_runs ADD COLUMN relook_json TEXT;
`;

export const SCHEMA_STEPS: readonly string[] = [
  STEP_1,
  STEP_2,
  STEP_3,
  STEP_4,
  STEP_5,
];
