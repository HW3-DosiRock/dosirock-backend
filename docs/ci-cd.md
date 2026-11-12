# CI / CD

빌드, 테스트 검증과 Docker 이미지 발행 및 개발 흐름 자동화를 위한 GitHub Actions 구성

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
- `main`은 이미지 발행이 중간에 끊기지 않도록 취소 제외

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

- `ci.yaml`: Gradle 빌드와 테스트 검증, `main` Push의 Docker 이미지 발행
- `close-issues-on-dev-merge.yaml`: `dev` 병합 시 연결 이슈 종료
