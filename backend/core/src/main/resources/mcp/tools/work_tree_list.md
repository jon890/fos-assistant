요청자의 작업 보드(맡긴 일, 할 일, 승인할 일, 로그인할 일, 답할 질문)를 찾는다.

진행을 물으면 먼저 지시의 "지금 맡았거나 챙기는 일" 을 보고, 거기 없는 끝난 일이나 넘친 작업이 필요할 때 부른다.

column 은 waiting(사람 차례), running(진행 중), finished(끝남) 가운데 하나이고 없으면 모두다.

query 는 제목에 든 글이다.

from, to(YYYY-MM-DD)는 끝난 작업의 범위이고 기본은 오늘까지 14일, 한 번에 31일까지다.

작업마다 key, column, kind, title, 지금 단계 한 줄(line)이나 끝난 상태(state)와 날(day)을 최근 것부터 30개 주고 넘친 수를 more 에 준다.

단계와 결과는 key 로 work_tree_read 를 부른다.

할 일만 볼 때는 follow_up_list 를 쓴다.

isError 면 읽지 못한 것이다.

읽었다고 말하지 않는다.
