# CI / CD

빌드, 테스트 검증과 Docker 이미지 발행, EC2 배포 및 개발 흐름 자동화를 위한 GitHub Actions 구성

## CI

실행 대상

- `dev`, `main` 대상 Pull Request 생성 및 변경
- `dev`, `main` 브랜치 Push

실행 환경

- Java 17
- PostgreSQL 15
- 실행 종료 시 폐기되는 테스트 전용 PostgreSQL 데이터베이스

실행 명령

```bash
./gradlew build --no-daemon
```

DB 접속 환경변수

`application.yaml`에 DB 기본값이 없어 워크플로가 직접 주입 (실행이 끝나면 임시 DB와 함께 폐기되는 공개 테스트 값)

```text
DB_URL=jdbc:postgresql://localhost:5432/dosirock_test
DB_USERNAME=postgres
DB_PASSWORD=postgres
```

중복 실행 취소

- `dev`와 Pull Request는 새 Push가 오면 이전 실행 취소
- `main`은 이미지 발행 및 배포가 중간에 끊기지 않도록 취소 제외

실패 처리

- Gradle 빌드 또는 테스트 실패 시 GitHub Actions 실패 처리

## 이미지 발행

실행 조건

- `main` 브랜치 Push와 빌드 및 테스트 Job 성공
- Pull Request와 `dev` Push에서는 실행하지 않음

레지스트리와 이미지

- Docker Hub 공개 저장소 `chaei388/dosirock-backend`
- EC2의 x86 아키텍처에 맞춘 `linux/amd64` 이미지

태그

| 태그 | 용도 |
| --- | --- |
| 커밋 전체 해시 | 실제 배포 버전 지정과 이전 앱 이미지 수동 롤백 |
| `latest` | 최근 발행 이미지 표시 |

필요한 Secrets

```text
DOCKERHUB_USERNAME
DOCKERHUB_TOKEN
```

- 계정 비밀번호 대신 Read & Write 권한의 Docker Hub Access Token 사용

빌드 캐시

- GitHub Actions 레이어 캐시 재사용을 통한 재빌드 시간 단축
- 캐시 범위는 `dosirock-backend`로 지정

실패 처리

- 빌드나 테스트 실패 시 이미지 발행 생략
- 로그인, 이미지 빌드 또는 업로드 실패 시 GitHub Actions 실패 처리

## EC2 배포

실행 조건

- `main` 브랜치 Push와 이미지 발행 Job 성공
- Pull Request와 `dev` Push에서는 실행하지 않음

서버 사전 준비

- Ubuntu 서버에 Docker와 Compose 플러그인 설치, SSH 사용자에게 Docker 실행 권한 부여
- `dosirock.duckdns.org`의 DNS를 서버 공인 IP에 연결하고 80과 443 포트 허용
- 서버의 비밀번호 인증과 root 직접 로그인 비활성화, 배포 러너의 SSH 접속 허용
- `/home/ubuntu/dosirock/.env`에 `deploy.env.example`의 실제 서버 값 작성 후 파일 권한 `600` 적용
- DB 비밀번호와 JWT 및 이메일 인증 키는 서버용으로 각각 생성, Gmail은 앱 비밀번호 사용

필요한 Secrets

| 이름 | 내용 |
| --- | --- |
| `EC2_HOST` | 서버 도메인 또는 IP |
| `EC2_USER` | SSH 접속 사용자 |
| `EC2_SSH_KEY` | 접속용 개인키 전체 내용 |
| `EC2_HOST_KEY` | 접속할 호스트 이름에 대응하는 사전 확인된 `known_hosts` 형식의 서버 키 |

호스트 키는 EC2 콘솔 등 신뢰할 수 있는 경로에서 확인한 지문과 대조한 뒤 등록. 배포 중 새로 조회한 키를 그대로 신뢰하거나 호스트 키 검사를 끄지 않음

배포 순서

1. 발행한 이미지와 같은 커밋의 배포 파일 확인과 Caddy 설정 검사
2. SSH 호스트 키 검증 후 `docker-compose.yaml`, `Caddyfile`, `deploy.env.example` 서버 반영
3. 기존 서버 `.env`의 필수 설정 검사와 해당 커밋 이미지 다운로드
4. `.env`의 다른 값은 유지하고 `APP_IMAGE_TAG`만 배포할 커밋 전체 해시로 갱신
5. `docker compose up -d --wait --wait-timeout 120`으로 DB와 앱 및 Caddy 실행
6. Caddy 설정 재적용과 외부 HTTPS 헬스체크
7. 정상 배포 후 서버의 미사용 이미지 정리

- 서버 `.env`는 일반 파일로 준비하며 예시 파일로 덮어쓰지 않음
- 최초 배포도 같은 절차로 실행, 기존 컨테이너는 변경된 구성에 따라 갱신하고 DB 데이터와 인증서 유지
- Caddy 시작 직후의 설정 반영은 최대 5회 재시도, HTTPS 확인은 연결당 5초와 요청당 10초 제한 및 최대 120초의 재시도 시간 적용
- 정상 인증서와 HTTP `200` 확인, 인증서 검증을 생략하는 옵션 사용 제외
- 설정 검사, 접속, 이미지 다운로드, 서비스 실행 또는 헬스체크 실패 시 워크플로 실패 처리
- 워크플로 실패 시 자동 롤백이나 데이터 볼륨 삭제를 수행하지 않으며 러너(워크플로 실행용 가상머신)의 임시 SSH 파일 정리
- 이미지 정리는 HTTPS 헬스체크 성공 후 서버에서 `docker image prune -af` 실행. 컨테이너가 참조하는 이미지와 DB 데이터 및 인증서는 유지하며, 삭제한 이전 이미지는 롤백 시 Docker Hub에서 다시 다운로드
- 이미지 정리 실패는 경고로 표시하고 배포 성공 유지. 경고가 발생하면 서버 디스크 사용량과 정리 로그 확인

실패 위치 확인

- Actions의 `SSH 접속과 배포 파일 전송`, `서버 서비스 실행`, `HTTPS 헬스체크` 단계별 상태와 로그 확인
- 서버 실행 로그에 설정 검사, 이미지 다운로드, 태그 저장과 서비스 실행 및 Caddy 설정 반영의 진행 상황 표시
- 서버 작업 실패 시 `실패: 작업명 (종료 코드: 값)` 표시, 비밀값이나 전체 환경변수 출력 제외

상태 확인

서버의 `/home/ubuntu/dosirock`에서 실행

```bash
docker compose ps
docker compose logs --tail 100 app caddy
docker stats --no-stream
df -h
docker system df
curl --fail --connect-timeout 5 --max-time 10 https://dosirock.duckdns.org/api/health
```

수동 롤백

서버 `.env`의 `APP_IMAGE_TAG`를 이전에 정상 동작한 커밋 전체 해시로 변경한 뒤 실행

```bash
docker compose config --quiet
docker compose pull app
docker compose up -d --wait --wait-timeout 120
curl --fail --connect-timeout 5 --max-time 10 https://dosirock.duckdns.org/api/health
```

롤백은 앱 이미지 교체 범위이며, Flyway로 적용한 DB 변경을 되돌리지 않음

## dev 병합 시 이슈 종료

실행 조건

- `dev` 대상 Pull Request 병합
- PR 본문의 종료 키워드와 연결된 이슈 자동 종료

PR 본문 작성 예시

```text
Closes #1
```

사용 가능한 종료 키워드

```text
Closes #1
Fixes #1
Resolves #1
```

여러 이슈 종료 예시

```text
Closes #1
Closes #2
```

자동 종료 제외 조건

- Pull Request를 병합하지 않고 닫은 경우
- 종료 키워드를 PR 제목이나 댓글에만 작성한 경우
- PR 본문에 종료 키워드가 없는 경우
- 이미 종료된 이슈인 경우

적용 조건

- 이슈 종료 워크플로가 저장소 기본 브랜치인 `main`에 반영된 이후 동작

## Workflow 파일

```text
.github/workflows/
├─ ci.yaml
└─ close-issues-on-dev-merge.yaml
```

- `ci.yaml`: Gradle 빌드와 테스트 검증, `main` Push의 이미지 발행과 EC2 배포
- `close-issues-on-dev-merge.yaml`: `dev` 병합 시 연결 이슈 종료
