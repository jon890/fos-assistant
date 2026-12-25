// Node 테스트가 읽는 런타임 모듈이라 별칭을 쓰지 못한다(rule-59).
// oxlint-disable-next-line no-restricted-imports
import { withParticle } from "../korean-particle.ts";
import type {
  ChoiceCandidate,
  ChoiceRecommendation,
  ChoiceVariant,
} from "./contract.ts";

/** 후보의 옵션을 묶음 이름별로 나눈다. 차례는 처음 나온 차례다 */
export function variantGroups(candidate: ChoiceCandidate) {
  const groups = new Map<string, ChoiceVariant[]>();
  for (const option of candidate.options)
    groups.set(option.group, [...(groups.get(option.group) ?? []), option]);
  return [...groups].map(([name, values]) => ({ name, values }));
}

/** 묶음마다 값이 둘 이상이면 옵션 단계에서 사람이 사진을 보고 고른다. 하나뿐이거나 없으면 후보 카드에서 바로 조건을 읽는다(스펙 REQ11) */
export function needsOptionStep(candidate: ChoiceCandidate): boolean {
  return variantGroups(candidate).some((group) => group.values.length > 1);
}

export function selectableOption(option: ChoiceVariant): boolean {
  return !option.soldOut && option.extraKrw !== undefined;
}

/** 옵션 묶음마다 추가 금액을 확인한 값이 있어야 가격을 계산할 수 있다. */
export function hasSelectableOptions(candidate: ChoiceCandidate): boolean {
  return variantGroups(candidate).every((group) =>
    group.values.some(selectableOption),
  );
}

/**
 * 옵션 단계를 열 때 미리 골라 둘 옵션이다. 묶음 이름마다 옵션 번호를 준다. 값이 하나뿐인 묶음은 그 값을, 추천한 후보는 추천한 옵션을 고른다.
 * 추천한 옵션 가운데 하나라도 고를 수 없거나 이 후보의 묶음과 맞지 않으면 추천은 쓰지 않는다. 사람이 단추를 누르기 전에는 서버로 보내지 않는다.
 */
export function prefilledOptions(
  candidate: ChoiceCandidate,
  recommendation: ChoiceRecommendation | undefined,
): Record<string, string> {
  const picked: Record<string, string> = {};
  for (const { name, values } of variantGroups(candidate))
    if (values.length === 1 && selectableOption(values[0]))
      picked[name] = values[0].id;
  if (recommendation?.candidateId !== candidate.id) return picked;
  const options = candidate.options.filter((option) =>
    recommendation.optionIds.includes(option.id),
  );
  const usable =
    options.length === recommendation.optionIds.length &&
    options.every(selectableOption) &&
    new Set(options.map((option) => option.group)).size === options.length;
  if (usable) for (const option of options) picked[option.group] = option.id;
  return picked;
}

/** 아직 고르지 않은 옵션 묶음을 알리는 글이다. 모두 골랐으면 `null` 이다 */
export function missingOptionText(
  candidate: ChoiceCandidate,
  picked: Readonly<Record<string, string>>,
): string | null {
  const missing = variantGroups(candidate).filter(
    ({ name, values }) =>
      !values.some(
        (option) => option.id === picked[name] && selectableOption(option),
      ),
  );
  return missing.length === 0
    ? null
    : `${withParticle(missing.map((group) => group.name).join(", "), "을", "를")} 골라 주세요`;
}
