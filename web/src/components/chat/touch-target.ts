/**
 * 휴대폰 폭에서 작은 단추의 누르는 영역을 44px 높이로 넓힌다. 보이는 크기는 그대로 두고 투명한 덧그림만 위아래로 늘린다.
 *
 * <p>Apple 과 WCAG 가 권하는 최소 누르는 높이가 44px 이다. 넓은 화면은 마우스로 누르므로 그대로 둔다.
 */
export const touchTarget =
  "relative max-md:after:absolute max-md:after:inset-x-0 max-md:after:top-1/2 max-md:after:h-11 max-md:after:-translate-y-1/2";
