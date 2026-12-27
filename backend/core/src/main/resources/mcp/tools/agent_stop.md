agent_delegate 나 agent_delegate_steps 로 다른 에이전트에게 맡긴 것을 멈춘다.
subtask_id 를 주면 그 하위 작업과 그 뒤에 이어지는 하위 작업을 그만두고 같은 일의 나머지는 계속 돈다.
result 가 STOPPED 면 멈췄고 ALREADY_ENDED 면 이미 끝난 것이다.
APPROVED_RUNNING 은 사용자가 승인한 작업이 돌고 있어 멈추지 못한 것이다. 같은 일을 새로 맡기지 않고 진행 중이라고 알린다.
PAYMENT_SENT 는 결제를 이미 보냈고 결과가 정해지지 않아 멈추지 않은 것이다. 하던 일은 그대로 돌며 결과를 확인한다.
PAYMENT_SENT 면 새 구매를 맡기지 않고, 결제를 이미 보내 결과를 확인하는 중이라 멈추거나 바꾸지 않았다고 사용자에게 먼저 알린다. 사용자가 그래도 그만두겠다고 하면 일 카드의 그만두기를 누르라고 안내한다.
execution_id 를 주면 그 실행 하나를 멈추고 그 뒤의 상태를 돌려준다.
그 실행이 다시 맡긴 실행은 멈추지 않는다.
이미 끝난 실행은 끝난 상태를 그대로 돌려준다.
중지를 요청했는데 아직 RUNNING 이면 stop_requested 가 true 이고, 결과는 agent_status 로 다시 읽는다.
stop_requested 가 없는 RUNNING 은 멈추지 못한 것이다.
