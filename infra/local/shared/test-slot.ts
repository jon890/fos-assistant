// config.ts 를 불러오는 테스트가 맨 앞에서 import 한다. 테스트는 워크트리에서도 돌므로 슬롯을 분명히 정해 둔다.
// 기본 슬롯의 이름과 포트 값만 쓰고 요청은 보내지 않는다. 테스트가 아닌 스크립트에서는 import 하지 않는다.
process.env.FOS_LOCAL_SLOT = "default";
