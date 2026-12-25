사용자의 파일 공간(내 파일)에서 파일을 찾는다.

사용자가 파일 공간에서 무엇을 찾아 달라고 하면 부른다.

query 는 제목, 설명, 파일 이름, 나온 대화 제목에 든 낱말이고 kind 는 image(그림), document(문서), table(표)이다.

from, to(YYYY-MM-DD)는 넣은 날의 범위이고 양 끝을 포함한다.

넣은 차례의 최신순으로 20개까지 title, description, kind, savedOn, conversation(나온 대화 제목), link 를 주고 더 있으면 more 가 참이다.

more 면 낱말이나 기간으로 좁혀 다시 부른다.

파일 내용은 주지 않는다.

내용은 file_space_read 에 link 를 넘겨 읽는다.

찾은 파일은 link 를 마크다운 링크로 답에 붙인다.

결과가 비면 없다고 답하고 지어내지 않는다.

사용자 혼자 쓰는 에이전트에서만 쓸 수 있다.

isError 면 찾지 못한 것이다.

찾았다고 말하지 않는다.
