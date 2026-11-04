# CI / CD

빌드, 테스트 검증과 개발 흐름 자동화를 위한 GitHub Actions 구성

- Docker 이미지 발행과 EC2 배포는 이후 배포 이슈에서 `ci.yaml`에 추가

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
- `main`은 이후 추가할 배포 Job이 중간에 끊기지 않도록 취소 제외

실패 처리

- Gradle 빌드 또는 테스트 실패 시 GitHub Actions 실패 처리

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

- `ci.yaml`: Gradle 빌드, 테스트 검증
- `close-issues-on-dev-merge.yaml`: `dev` 병합 시 연결 이슈 종료
