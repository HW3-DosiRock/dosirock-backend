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

실제 배포에는 커밋 해시 태그 이미지(해당 커밋의 코드로 빌드한 이미지) 사용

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

IAM 역할(허용 작업을 미리 정해둔 AWS 자격)의 임시 권한으로 SSH 접근 범위 관리

실행 조건

- `main` 브랜치 Push와 이미지 발행 Job 성공
- Pull Request와 `dev` Push에서는 실행하지 않음

서버 사전 준비

- Ubuntu 서버에 Docker와 Compose 플러그인 설치, SSH 사용자에게 Docker 실행 권한 부여
- `dosirock.duckdns.org`의 DNS를 서버 공인 IP에 연결하고 80과 443 포트 허용
- 서버의 비밀번호 인증과 root 직접 로그인 비활성화, 관리자 공인 IP만 SSH 상시 허용
- `/home/ubuntu/dosirock/.env`에 `deploy.env.example`의 실제 서버 값 작성 후 파일 권한 `600` 적용
- DB 비밀번호와 JWT 및 이메일 인증 키는 서버용으로 각각 생성, Gmail은 앱 비밀번호 사용

필요한 Secrets

| 이름 | 내용 |
| --- | --- |
| `EC2_HOST` | 서버 도메인 또는 IP |
| `EC2_USER` | SSH 접속 사용자 |
| `EC2_SSH_KEY` | 접속용 개인키 전체 내용 |
| `EC2_HOST_KEY` | 호스트 이름을 포함한 SSH 서버 공개키 (`known_hosts` 형식, 서버 지문 대조 후 등록) |
| `AWS_ROLE_ARN` | GitHub OIDC로 사용할 배포 전용 IAM 역할 ARN |
| `EC2_SECURITY_GROUP_ID` | 배포할 EC2에 연결된 보안 그룹 ID |

서버 공개키는 EC2 시스템 로그의 지문과 대조한 뒤 등록하고, 배포 시 호스트 키 검사 유지

OIDC와 IAM 설정

- AWS IAM에 GitHub OIDC 공급자 등록, 대상은 `sts.amazonaws.com`. 이미 있으면 재사용
- 아래 두 정책의 `AWS_ACCOUNT_ID`, `SECURITY_GROUP_ID`를 실제 값으로 교체해 배포 전용 역할 구성. 장기 AWS 액세스 키 발급 불필요
- 리전은 `ap-northeast-2`, 역할 세션은 1시간. 배포 Job 제한 15분보다 길게 설정해 회수 단계의 자격 증명 여유 확보
- 배포 Job에만 `contents: read`와 `id-token: write` 부여

역할 신뢰 정책: 현재 저장소의 기본 OIDC 설정을 조회해 확인한 저장소 ID 포함 형식과 `main`만 허용

```json
{
  "Version": "2012-10-17",
  "Statement": [{
    "Effect": "Allow",
    "Principal": {
      "Federated": "arn:aws:iam::AWS_ACCOUNT_ID:oidc-provider/token.actions.githubusercontent.com"
    },
    "Action": "sts:AssumeRoleWithWebIdentity",
    "Condition": {
      "StringEquals": {
        "token.actions.githubusercontent.com:aud": "sts.amazonaws.com",
        "token.actions.githubusercontent.com:sub": "repo:HW3-DosiRock@351389712/dosirock-backend@1442695615:ref:refs/heads/main"
      }
    }
  }]
}
```

권한 정책: 변경은 지정한 보안 그룹으로 제한. 규칙 조회는 리소스 지정이 지원되지 않아 `*`를 사용하고 리전 제한

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": ["ec2:AuthorizeSecurityGroupIngress", "ec2:RevokeSecurityGroupIngress"],
      "Resource": "arn:aws:ec2:ap-northeast-2:AWS_ACCOUNT_ID:security-group/SECURITY_GROUP_ID"
    },
    {
      "Effect": "Allow",
      "Action": "ec2:DescribeSecurityGroupRules",
      "Resource": "*",
      "Condition": {"StringEquals": {"aws:RequestedRegion": "ap-northeast-2"}}
    }
  ]
}
```

IAM은 대상 보안 그룹의 변경 권한을 제한하며, TCP 22번과 러너(워크플로 실행용 가상머신) IP `/32`의 선택은 워크플로에서 수행. 저장소 이전이나 OIDC 설정 변경 시 신뢰 정책의 식별자 재확인. [GitHub OIDC 안내](https://docs.github.com/en/actions/how-tos/secure-your-work/security-harden-deployments/oidc-in-aws), [EC2 권한 명세](https://docs.aws.amazon.com/service-authorization/latest/reference/list_ec2.html)

SSH 접근 범위 설정

1. 관리자 공인 IPv4의 `/32`로 TCP 22번 허용 규칙 추가
2. 새 터미널에서 SSH 접속과 키 인증 확인 후 기존 SSH 연결 유지
3. EC2에 연결된 모든 보안 그룹의 22번 전체 공개 규칙 제거, IPv6를 사용하면 `::/0`도 확인
4. SSH 22번 전체 공개 규칙 제거 후 새 터미널에서 다시 접속해 관리자 IP 허용 확인
5. 관리자 IP가 바뀌면 AWS 콘솔에서 새 IP로 갱신

HTTP 80번과 HTTPS 443번의 외부 공개는 유지. 관리자 규칙에는 아래 배포 전용 설명을 사용하지 않음

### 배포 순서

1. 발행한 이미지와 같은 커밋의 배포 파일 확인과 Caddy 설정 검사
2. OIDC 임시 AWS 권한 획득과 배포 러너 공인 IPv4 확인
3. 이전 실행의 잔여 SSH 규칙 정리 후 이번 러너의 SSH 접속 임시 허용
4. SSH 호스트 키 검증 후 `docker-compose.yaml`, `Caddyfile`, `deploy.env.example` 서버 반영
5. 서버 설정 검사와 배포 이미지 다운로드
6. 서버 `.env`의 `APP_IMAGE_TAG` 갱신
7. DB와 앱 및 Caddy 실행
8. Caddy 설정 반영, 외부 HTTPS 헬스체크와 미사용 이미지 정리
9. 이번 실행의 SSH 규칙 회수와 임시 접속 파일 정리

### 동작 기준

- 서버 `.env`는 일반 파일로 준비. 다른 값은 유지하고 `APP_IMAGE_TAG`만 배포할 커밋 전체 해시로 갱신
- 최초 배포도 같은 절차로 실행. `docker compose up -d --wait --wait-timeout 120`으로 전체 서비스를 실행하고 DB 데이터와 인증서 유지
- Caddy 시작 직후의 설정 반영은 최대 5회 재시도, HTTPS 확인은 연결당 5초와 요청당 10초 제한 및 최대 120초의 재시도 시간 적용
- 정상 인증서와 HTTP `200` 확인, 인증서 검증 유지
- `main` 배포의 동시 실행 방지 유지

### 이미지 정리

- HTTPS 헬스체크 성공 후 서버에서 `docker image prune -af` 실행
- 컨테이너가 참조하는 이미지는 유지. 삭제한 이전 이미지는 롤백 시 Docker Hub에서 다시 다운로드
- 정리 실패는 경고로 표시하고 배포 성공 유지. 경고가 발생하면 서버 디스크 사용량과 정리 로그 확인

### 실패와 SSH 규칙 회수

- 설정 검사, 접속, 이미지 다운로드, 서비스 실행 또는 헬스체크 실패 시 워크플로 실패 처리
- 실패 시 자동 롤백이나 데이터 볼륨 삭제 미실행
- 규칙 생성 시도 후에는 실패와 취소에도 회수를 시도하고, 러너의 임시 접속 파일 정리
- 임시 규칙 설명: `gha:HW3-DosiRock/dosirock-backend:ci-main:실행번호:재실행번호`
- 전용 설명과 TCP 22번 및 `/32` 조건을 만족하는 규칙만 정리. 관리자 규칙 보존
- 규칙 ID를 받지 못해도 이번 실행 설명으로 재조회하고, 삭제 후 재조회로 회수 확인
- 조회 실패는 `회수 여부 미확인`, 규칙이 남으면 회수 실패로 Job 실패 처리
- `always()`도 Job 전체 시간 초과와 러너 강제 종료 시 회수를 보장하지 않음
- 다음 배포 전 정리와 아래 수동 절차로 보완하며, 그때까지 규칙이 남을 수 있음

#### 실패 위치 확인

- Actions의 `SSH 접속과 배포 파일 전송`, `서버 서비스 실행`, `HTTPS 헬스체크` 단계별 상태와 로그 확인
- 서버 실행 로그에 설정 검사, 이미지 다운로드, 태그 저장과 서비스 실행 및 Caddy 설정 반영의 진행 상황 표시
- 서버 작업 실패 시 `실패: 작업명 (종료 코드: 값)` 표시, 비밀값이나 전체 환경변수 출력 제외
- AWS 인증, 러너 IP 확인, 이전 규칙 정리, SSH 임시 허용과 회수도 독립 단계로 구분

#### SSH 규칙 회수 실패 시 확인

1. 서비스가 이미 갱신됐을 수 있으므로 HTTPS 헬스체크와 서버 상태부터 확인
2. EC2 콘솔의 해당 보안 그룹 인바운드 규칙에서 실패한 실행 번호와 재실행 번호의 설명 확인
3. 해당 설명의 TCP 22번 `/32` 규칙만 삭제하고 목록에서 사라졌는지 확인. 관리자 규칙과 80 및 443번 규칙 유지

### 상태 확인

서버의 `/home/ubuntu/dosirock`에서 실행

```bash
docker compose ps
docker compose logs --tail 100 app caddy
docker stats --no-stream
df -h
docker system df
curl --fail --connect-timeout 5 --max-time 10 https://dosirock.duckdns.org/api/health
```

### 수동 롤백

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
