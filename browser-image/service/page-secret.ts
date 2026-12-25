// 비밀 칸이 보이는지와, 누르면 안 되는 주소로 제출하는 양식인지 정한다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageSecret = ({ submittableAddress, parts, traits }) => {
  const { dom, visible } = parts;
  const { kindOf, labelOf, reasonOf, formAction } = traits;

  // 비밀 칸은 그 칸만 막는다. 같은 양식의 약관이나 단추, 숫자 단추를 다룰지는 비서가 화면을 보고 정한다(사용자 결정 2026-12-24)
  const hasSecret = Array.from(
    document.querySelectorAll("input,select,textarea"),
  ).some((field) => {
    const kind = kindOf(field);
    return (
      visible(field) && reasonOf(field, kind, labelOf(field, kind)) === "secret"
    );
  });
  // 스크립트로 처리하는 양식에는 웹 목적지가 없다. 실제로 이동할 때에는 서비스가 다시 검사한다.
  const protectedAction = (address) =>
    /^https?:/i.test(address) && !submittableAddress(address);
  const protectedTarget = (el) => {
    const form = dom.get(el, "form");
    return (
      !!form &&
      (protectedAction(formAction(form)) ||
        (dom.has(el, "formaction") && protectedAction(el.formAction)))
    );
  };

  return { hasSecret, protectedTarget };
};
