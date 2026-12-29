/**
 * 맡긴 구매의 마지막 선택 카드다(docs/features/connectors/purchase-flow/design.md 의 「선택과 미리 읽기」, 「화면과 서버의 계약」).
 * 서버가 봉인한 후보, 미리 읽은 조건, 합계와 청구액만 그린다. 화면은 후보와 옵션 번호, 수량, 포인트 사용액, 카드 번호만 보내고
 * 서버가 같은 개정의 값으로 다시 확인한다.
 *
 * 화면과 라우트는 이 파일에서만 가져간다. 맡은 일은 `last-choice/` 의 파일마다 나눠 두고 여기에는 밖에서 쓰는 이름만 둔다. 서버와 같은 개수
 * 한도는 `last-choice/limits.ts` 가 갖는다. Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */

export type {
  ChoiceCandidate,
  ChoiceComparison,
  ChoiceRecommendation,
  LastChoice,
} from "./last-choice/contract.ts";
export { liveStage, personStage } from "./last-choice/stage.ts";
export {
  hasSelectableOptions,
  missingOptionText,
  needsOptionStep,
  prefilledOptions,
  selectableOption,
  variantGroups,
} from "./last-choice/options.ts";
export {
  candidateShipping,
  candidateTotal,
  orderShipping,
  shipped,
} from "./last-choice/shipping.ts";
export {
  chargeOf,
  combinationOf,
  shownTotal,
  totalOf,
  unread,
  type ChoicePick,
} from "./last-choice/combination.ts";
export {
  initialPick,
  pointsBlocked,
  pointsLimit,
  readPoints,
  usablePoints,
} from "./last-choice/points.ts";
export {
  commitBlocked,
  cardWarning,
  commitLabel,
  PREPARE_LEFT,
  partlyBuyable,
  partlyNote,
  partlyRead,
  pointsOver,
  changedTotals,
  changeWarning,
  shippingWarning,
  totalName,
  totalUnread,
} from "./last-choice/commit.ts";
export {
  nameBesideShowtime,
  showtimeNames,
  showtimeText,
  showtimeTitle,
  unpriced,
} from "./last-choice/showtimes.ts";
export { won } from "./last-choice/won.ts";
export { safeLastChoice } from "./last-choice/read-choice.ts";
export {
  safeCommitBody,
  safeConfirmBody,
  safePreviewBody,
} from "./last-choice/request-body.ts";
