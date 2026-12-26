agent_delegate 나 agent_delegate_steps 로 다른 에이전트에게 맡긴 것을 멈춘다.
subtask_id 를 주면 그 하위 작업과 그 뒤에 이어지는 하위 작업을 그만두고 같은 일의 나머지는 계속 돈다.
result 가 STOPPED 면 멈췄고 ALREADY_ENDED 면 이미 끝난 것이다.
APPROVED_RUNNING 은 사용자가 승인한 작업이 돌고 있어 멈추지 못한 것이다. 같은 일을 새로 맡기지 않고 진행 중이라고 알린다.
execution_id 를 주면 그 실행 하나를 멈추고 그 뒤의 상태를 돌려준다.
그 실행이 다시 맡긴 실행은 멈추지 않는다.
이미 끝난 실행은 끝난 상태를 그대로 돌려준다.
중지를 요청했는데 아직 RUNNING 이면 stop_requested 가 true 이고, 결과는 agent_status 로 다시 읽는다.
stop_requested 가 없는 RUNNING 은 멈추지 못한 것이다.
