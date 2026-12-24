# rule-42

긴 함수는 분리 후보로 표시한다.

검사: [MethodLength](../../backend/config/checkstyle/checkstyle.xml), [max-lines-per-function](../../oxlint.config.ts)

책임을 나눌 후보를 드러낸다. Java와 화면 코드는 밀도가 달라 상한이 다르다.
숫자와 빈 줄 계산은 각 설정이 갖고 모두 warning으로만 보인다.
