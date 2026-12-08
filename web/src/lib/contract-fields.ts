/**
 * 계약 스키마의 칸 가운데 화면 타입에 같은 이름이 없는 칸이다. 모두 있으면 `never` 다.
 *
 * <p>사건 종류나 상태를 아는 값으로 좁혀 읽는 화면 타입은 생성 타입을 그대로 쓰지 않는다. 그런 타입 옆에
 * `const x: ContractFieldsCovered<계약, 화면> = {}` 를 두면 계약의 칸 이름이 바뀌거나 칸이 늘 때 타입 검사가 실패한다.
 */
export type ContractFieldsCovered<Contract, Screen> = Record<
  Exclude<keyof Contract, keyof Screen>,
  never
>;
