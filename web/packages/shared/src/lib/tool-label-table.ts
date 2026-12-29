/**
 * 도구 이름마다 도는 줄과 끝난 줄의 사람 말 문장 표다. 고르는 규칙은 `tool-label.ts` 가 갖는다.
 *
 * <p>이 파일은 다른 모듈을 부르지 않는다. 단위 테스트가 `node --test` 로 직접 불러서다.
 */

export type Label = { running: string; done: string };

export const LABELS: Record<string, Label> = {
  terminal: { running: "작업하고 있어요", done: "작업을 했어요" },
  read_file: { running: "파일을 읽고 있어요", done: "파일을 읽었어요" },
  write_file: { running: "파일을 쓰고 있어요", done: "파일을 썼어요" },
  patch: { running: "파일을 고치고 있어요", done: "파일을 고쳤어요" },
  search_files: { running: "파일에서 찾고 있어요", done: "파일에서 찾았어요" },
  skill_view: {
    running: "스킬 안내를 읽고 있어요",
    done: "스킬 안내를 읽었어요",
  },
  vision_analyze: { running: "사진을 보고 있어요", done: "사진을 봤어요" },
  web_search: { running: "검색하고 있어요", done: "검색했어요" },
  web_extract: {
    running: "웹 페이지를 읽고 있어요",
    done: "웹 페이지를 읽었어요",
  },
  product_page_read: {
    running: "상품 페이지를 읽고 있어요",
    done: "상품 페이지를 읽었어요",
  },
  artifact_write: {
    running: "결과물을 저장하고 있어요",
    done: "결과물을 저장했어요",
  },
  file_space_put: {
    running: "파일 공간에 넣고 있어요",
    done: "파일 공간에 넣었어요",
  },
  file_space_search: {
    running: "파일 공간에서 찾고 있어요",
    done: "파일 공간에서 찾았어요",
  },
  file_space_read: {
    running: "파일 공간의 파일을 읽고 있어요",
    done: "파일 공간의 파일을 읽었어요",
  },
  file_space_send: {
    running: "파일을 내 메일로 보내고 있어요",
    done: "파일을 내 메일로 보내기를 시도했어요",
  },
  task_knowledge_read: {
    running: "작업 지식을 읽고 있어요",
    done: "작업 지식을 읽었어요",
  },
  task_knowledge_write: {
    running: "개인 요령을 정리하고 있어요",
    done: "개인 요령을 정리했어요",
  },
  task_knowledge_result: {
    running: "요령을 써 본 결과를 확인하고 있어요",
    done: "요령을 써 본 결과를 확인했어요",
  },
  memory_read: { running: "기억을 떠올리고 있어요", done: "기억을 떠올렸어요" },
  memory_search: { running: "기억을 찾고 있어요", done: "기억을 찾았어요" },
  memory_remember: { running: "기억해 두고 있어요", done: "기억해 뒀어요" },
  memory_set_kinds: {
    running: "기억의 종류를 바꾸고 있어요",
    done: "기억의 종류를 바꿨어요",
  },
  // 바로 남기거나 제안으로 남긴다. 둘 다 맞게 읽히도록 쓴다.
  knowledge_write: {
    running: "지식을 정리하고 있어요",
    done: "지식을 정리했어요",
  },
  knowledge_archive: {
    running: "끝난 지식을 정리하고 있어요",
    done: "끝난 지식을 정리했어요",
  },
  // 대체는 제안만 남긴다. 바꾼 것처럼 읽히지 않게 쓴다.
  memory_link: {
    running: "기억을 서로 잇고 있어요",
    done: "기억을 서로 이었어요",
  },
  // 사용자가 시킨 것은 바로 적고 스스로 판단한 것은 제안한다. 둘 다 맞게 읽히도록 쓴다.
  follow_up_propose: {
    running: "할 일을 남기고 있어요",
    done: "할 일을 남겼어요",
  },
  follow_up_list: { running: "할 일을 보고 있어요", done: "할 일을 봤어요" },
  // 작업 보드의 대기, 진행 중, 완료 작업을 읽기만 한다. 바꾸지 않는다.
  work_tree_list: {
    running: "작업 보드를 보고 있어요",
    done: "작업 보드를 봤어요",
  },
  work_tree_read: {
    running: "작업 진행을 자세히 보고 있어요",
    done: "작업 진행을 자세히 봤어요",
  },
  // 제안을 대화에서 시작한 것으로 내릴 때도 쓰고, 대상이 여럿이거나 사람이 시키지 않은 실행이면 끝내지 않는다. 끝낸 것처럼 읽히지 않게 쓴다.
  follow_up_done: {
    running: "할 일 상태를 확인하고 있어요",
    done: "할 일 상태를 확인했어요",
  },
  // 승인 카드 없이 바로 지운다. 거절되면 줄 머리 글이 실패로 바뀐다.
  memory_forget: {
    running: "기억을 지우고 있어요",
    done: "기억 지우기를 마쳤어요",
  },
  // 되돌릴 수 없으면 바꾸지 않는다. 늘 되돌린 것처럼 읽히지 않게 쓴다.
  memory_undo: {
    running: "기억을 되돌리고 있어요",
    done: "기억 되돌리기를 마쳤어요",
  },
  user_profile_read: {
    running: "프로필을 읽고 있어요",
    done: "프로필을 읽었어요",
  },
  user_profile_update: {
    running: "프로필을 고치고 있어요",
    done: "프로필 고치기를 마쳤어요",
  },
  account_list: {
    running: "저장한 계좌를 보고 있어요",
    done: "저장한 계좌를 봤어요",
  },
  // 저장, 이름표 고치기, 카드 띄우기를 함께 한다. 카드만 띄운 때 저장한 것처럼 읽히지 않게 쓴다.
  account_save: {
    running: "계좌를 확인하고 있어요",
    done: "계좌를 확인했어요",
  },
  // 카드만 띄운다. 보기와 지우기는 사용자가 카드에서 한다.
  account_card: {
    running: "계좌 카드를 준비하고 있어요",
    done: "계좌 카드를 준비했어요",
  },
  content_draft_preview: {
    running: "원고 미리보기를 만들고 있어요",
    done: "원고 미리보기를 만들었어요",
  },
  // 저장을 시작만 한다. 결과는 임시저장 카드가 보인다. 저장한 것처럼 읽히지 않게 쓴다.
  content_draft_save: {
    running: "임시저장을 시작하고 있어요",
    done: "임시저장을 시작했어요",
  },
  approval_resume: {
    running: "승인한 작업을 이어 가고 있어요",
    done: "승인한 작업을 이어 갔어요",
  },
  // 아래부터는 켜는 도구 묶음(toolset)과 Control Plane MCP 의 나머지 도구다.
  // 빠진 도구는 `test/repo/tool-label-coverage.test.ts` 가 도구를 등록하는 곳과 대조해 잡는다.
  process_manage: {
    running: "실행 중인 작업을 살피고 있어요",
    done: "실행 중인 작업을 살폈어요",
  },
  execute_code: {
    running: "코드를 실행하고 있어요",
    done: "코드를 실행했어요",
  },
  skills_list: {
    running: "스킬 목록을 보고 있어요",
    done: "스킬 목록을 봤어요",
  },
  // fos-ctx 가 늘 막는 도구다. 고친 것처럼 읽히지 않게 쓴다.
  skill_manage: {
    running: "스킬 고치기를 시도하고 있어요",
    done: "스킬 고치기를 시도했어요",
  },
  attachment_inspect: {
    running: "사진 원본을 보고 있어요",
    done: "사진 원본을 봤어요",
  },
  list_media_observations: {
    running: "사진 관찰 기록을 읽고 있어요",
    done: "사진 관찰 기록을 읽었어요",
  },
  record_media_observation: {
    running: "사진 관찰을 남기고 있어요",
    done: "사진 관찰을 남겼어요",
  },
  image_generate: {
    running: "그림을 만들고 있어요",
    done: "그림을 만들었어요",
  },
  video_generate: {
    running: "영상을 만들고 있어요",
    done: "영상을 만들었어요",
  },
  xai_video_edit: { running: "영상을 고치고 있어요", done: "영상을 고쳤어요" },
  xai_video_extend: {
    running: "영상을 늘이고 있어요",
    done: "영상을 늘였어요",
  },
  browser_exec: {
    running: "브라우저를 다루고 있어요",
    done: "브라우저를 다뤘어요",
  },
  browser_cdp: {
    running: "브라우저를 다루고 있어요",
    done: "브라우저를 다뤘어요",
  },
  browser_dialog: {
    running: "브라우저 창에 답하고 있어요",
    done: "브라우저 창에 답했어요",
  },
  browser_vault: {
    running: "브라우저 로그인 정보를 쓰고 있어요",
    done: "브라우저 로그인 정보를 썼어요",
  },
  computer_use: {
    running: "화면을 조작하고 있어요",
    done: "화면을 조작했어요",
  },
  cronjob_manage: {
    running: "예약 실행을 다루고 있어요",
    done: "예약 실행을 다뤘어요",
  },
  task_list: { running: "예약 작업을 보고 있어요", done: "예약 작업을 봤어요" },
  task_read: {
    running: "예약 작업의 내용을 읽고 있어요",
    done: "예약 작업의 내용을 읽었어요",
  },
  task_create: {
    running: "예약 작업을 만들고 있어요",
    done: "예약 작업을 만들었어요",
  },
  task_update: {
    running: "예약 작업을 고치고 있어요",
    done: "예약 작업을 고쳤어요",
  },
  task_set_state: {
    running: "예약 작업의 상태를 바꾸고 있어요",
    done: "예약 작업의 상태를 바꿨어요",
  },
  // 이름이 겹치거나 없으면 지우지 않고 끝난다. 지웠다고 단정하지 않는다.
  task_delete: {
    running: "예약 작업을 지우고 있어요",
    done: "예약 작업 지우기를 마쳤어요",
  },
  todo_list: {
    running: "작업 목록을 정리하고 있어요",
    done: "작업 목록을 정리했어요",
  },
  clarify: { running: "되묻고 있어요", done: "되물었어요" },
  text_to_speech: {
    running: "음성으로 바꾸고 있어요",
    done: "음성으로 바꿨어요",
  },
  session_search: {
    running: "지난 대화를 찾고 있어요",
    done: "지난 대화를 찾았어요",
  },
  // 찾지 못했을 수도 있고, 읽기도 찾는 일의 한 걸음이라 두 도구가 한 문장을 쓴다.
  conversation_search: {
    running: "지난 대화를 찾아보고 있어요",
    done: "지난 대화를 찾아봤어요",
  },
  conversation_read: {
    running: "지난 대화를 찾아보고 있어요",
    done: "지난 대화를 찾아봤어요",
  },
  discord: { running: "Discord 를 쓰고 있어요", done: "Discord 를 썼어요" },
  discord_admin: {
    running: "Discord 를 관리하고 있어요",
    done: "Discord 를 관리했어요",
  },
  delegate_task: {
    running: "도우미에게 맡기고 있어요",
    done: "도우미에게 맡겼어요",
  },
  agent_list: {
    running: "맡길 에이전트를 찾고 있어요",
    done: "맡길 에이전트를 찾았어요",
  },
  agent_delegate: {
    running: "다른 에이전트에게 맡기고 있어요",
    done: "다른 에이전트에게 맡겼어요",
  },
  agent_delegate_steps: {
    running: "일을 나눠 맡기고 있어요",
    done: "일을 나눠 맡겼어요",
  },
  agent_report: {
    running: "한 일을 보고하고 있어요",
    done: "한 일을 보고했어요",
  },
  ask_user: {
    running: "질문 카드를 올리고 있어요",
    done: "질문 카드를 올렸어요",
  },
  agent_ask_answer: {
    running: "맡은 에이전트에게 답을 전하고 있어요",
    done: "맡은 에이전트에게 답을 전했어요",
  },
  agent_status: {
    running: "맡긴 일을 확인하고 있어요",
    done: "맡긴 일을 확인했어요",
  },
  agent_stop: {
    running: "맡긴 일을 멈추고 있어요",
    done: "맡긴 일을 멈췄어요",
  },
  content_draft_write: { running: "원고를 쓰고 있어요", done: "원고를 썼어요" },
  content_draft_read: {
    running: "원고를 읽고 있어요",
    done: "원고를 읽었어요",
  },
  content_draft_image: {
    running: "원고에 그림을 넣고 있어요",
    done: "원고에 그림을 넣었어요",
  },
  connector_list: {
    running: "연결한 서비스를 확인하고 있어요",
    done: "연결한 서비스를 확인했어요",
  },
  task_suggestion_check: {
    running: "제안할 일을 확인하고 있어요",
    done: "제안할 일을 확인했어요",
  },
  connection_resume: {
    running: "이어서 할 일을 정하고 있어요",
    done: "이어서 할 일을 정했어요",
  },
  browser_tabs: {
    running: "브라우저 탭을 보고 있어요",
    done: "브라우저 탭을 봤어요",
  },
  browser_page_read: {
    running: "브라우저 화면을 읽고 있어요",
    done: "브라우저 화면을 읽었어요",
  },
  browser_page_screenshot: {
    running: "브라우저 화면을 사진으로 보고 있어요",
    done: "브라우저 화면을 사진으로 봤어요",
  },
  // 닫기, 열기, 쓰기가 아닌 누르기는 승인 없이 바로 한다(profile-browser-sync 「두 번째 PR 쓰기 판정과 승인 없는 동작」).
  browser_tab_close: {
    running: "브라우저 탭을 닫고 있어요",
    done: "브라우저 탭을 닫았어요",
  },
  browser_page_open: {
    running: "브라우저에서 주소로 이동하고 있어요",
    done: "브라우저에서 주소로 이동했어요",
  },
  browser_tab_open: {
    running: "브라우저에 탭을 열고 있어요",
    done: "브라우저에 탭을 열었어요",
  },
  service_connect: {
    running: "서비스 연결 화면을 열고 있어요",
    done: "서비스 연결 화면을 열었어요",
  },
  // 사용자의 브라우저는 하나라 한 건씩 쓴다. 앞에 선 수는 detail 로 온다(multi-task-card 「브라우저 차례(PR3)」).
  browser_turn_wait: {
    running: "브라우저 차례를 기다리고 있어요",
    done: "브라우저 차례를 기다렸어요",
  },
  // 로그인 화면을 만난 비서가 서버에 알린다. 서버가 화면을 다시 보고 로그인 카드를 띄운다(in-chat-login 「PR9 비서의 로그인 알림」).
  browser_login_needed: {
    running: "로그인이 필요한지 확인하고 있어요",
    done: "로그인이 필요하다고 알렸어요",
  },
  browser_secret_fill: {
    running: "저장한 로그인 값을 넣고 있어요",
    done: "로그인 값 입력 결과를 확인했어요",
  },
  // 간편인증 화면을 만난 비서가 서버에 카드를 요청한다(chat-service-connection 「PR8 간편인증 카드」).
  browser_simple_auth_request: {
    running: "간편인증 화면을 확인하고 있어요",
    done: "간편인증 카드를 요청했어요",
  },
  // 브라우저가 받은 파일을 「내 파일」 에 넣는다(browser-files 「비서 도구」).
  browser_file_save: {
    running: "받은 파일을 저장하고 있어요",
    done: "받은 파일을 저장했어요",
  },
  // 사용자의 파일을 지금 화면의 파일 칸에 넣는다(browser-files 「올리기」).
  browser_file_upload: {
    running: "사이트에 파일을 올리고 있어요",
    done: "사이트에 파일을 올렸어요",
  },
  // 비서가 진행할 수 없는 화면이나 결제 화면을 사람에게 넘긴다(agent-browser 「사람에게 화면 넘기기」). 옛 이름 payment_handoff 는 서버가 받지 않아 이름표를 두지 않는다
  browser_handoff: {
    running: "화면을 넘기고 있어요",
    done: "화면을 넘겼어요",
  },
  // 결제 결과 확인에 읽은 주문 내역을 서버에 알린다(payment-handoff 「비서가 부르는 도구」).
  payment_orders_report: {
    running: "주문 내역을 확인하고 있어요",
    done: "주문 내역을 확인했어요",
  },
  browser_page_click: {
    running: "브라우저 화면에서 누르고 있어요",
    done: "브라우저 화면에서 눌렀어요",
  },
  // 화면 조작은 승인 없이 바로 한다. 사람에게 넘긴 때는 넘기기 카드가 따로 보인다.
  browser_page_act: {
    running: "화면을 조작하고 있어요",
    done: "화면을 조작했어요",
  },
  tool_search: { running: "쓸 도구를 찾고 있어요", done: "쓸 도구를 찾았어요" },
  tool_describe: {
    running: "도구 설명을 읽고 있어요",
    done: "도구 설명을 읽었어요",
  },
  tool_call: { running: "찾은 도구를 쓰고 있어요", done: "찾은 도구를 썼어요" },
};
