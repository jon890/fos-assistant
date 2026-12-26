# 배포 묶음 이미지(fos-assistant-bundle)다. build context 는 scripts/ci/release/release-bundle.ts 가 채운 디렉터리다.
# 실행용 이미지가 아니다. 받는 쪽은 docker create 뒤 docker cp 로 꺼내고 start/run 하지 않는다.
FROM scratch
COPY . /
CMD ["/none"]
