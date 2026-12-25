대화의 결과물에 쓸 파일을 저장한다.
conversation_id는 비우면 지금 대화에 쓴다.
다른 대화에 쓰려면 그 대화 UUID를 넣는다.
path에는 폴더 안 상대 경로를 준다.
content로 html 또는 css 본문을 쓰거나 source_url로 png, jpg, jpeg, gif, webp 이미지를 가져온다.
두 방식은 하나만 쓰며 파일 하나는 5MB를 넘을 수 없다.
실행 공간의 파일은 content에 본문을 넣는다.
source_url에 file 주소는 넣지 않는다.
같은 path는 새 내용으로 바뀐다.
HTML에는 title에 짧은 한국어 제목, description에 한 줄 설명을 붙인다.
사용자의 파일 공간(내 파일)에 그 제목으로 보인다.
