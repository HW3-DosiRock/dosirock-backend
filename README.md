# DosiRock Backend

> 냉장고 속 재료로 준비하는 일주일 도시락, `도시의 돌멩이` 백엔드 레포지토리

<br>

## 서비스 소개

도시의 돌멩이는 냉장고에 있는 재료와 먹고 싶은 재료를 바탕으로,  
직장인의 월요일부터 금요일까지 도시락 한 끼 구성을 제안하는 서비스

먼저 사용할 재료를 반영한 AI 주간 메뉴 추천부터 상세 레시피,  
부족 재료 확인과 조리 완료 후 재고 관리까지 연결

### 이번주 레시피 (AI Recipe)

냉장고 재료와 사용자 조건을 기반으로 한 주간 도시락 구성 및 AI 레시피 제공

### 냉장고 (Refrigerator)

재료별 최종 보유량과 보유 여부 및 소비기한 관리

### 마이페이지 (My Page)

사용자 프로필, 설정 관리, 도시락 준비 현황 및 기타 정보 확인

<br>

## 기술 스택

* Language: Java 17
* Framework: Spring Boot 4.1.2, Spring Web MVC, Spring Validation
* Security: Spring Security, JWT (jjwt)
* Persistence: Spring Data JPA, PostgreSQL, Flyway
* Mail: Spring Mail (Gmail SMTP)
* Scheduling: Spring Scheduling (일일 가격 수집)
* AI: OpenAI API
* External API: aT 농수산물 가격 API (JSON), KAPE 축산물 가격 API (XML)
* HTTP Client: RestClient, Jackson (JSON, XML)
* API Docs: SpringDoc OpenAPI / Swagger
* Test: JUnit 5, AssertJ, Mockito
* Build: Gradle
* Deploy: GitHub Actions, Docker / Docker Compose, AWS EC2, Caddy, DuckDNS
* Client: iOS, SwiftUI

<br>

## 프로젝트 구조

### 아키텍처

**기능별 패키지 구조와 레이어드 아키텍처 적용**

기능 단위로 패키지를 구성하고, 각 기능 내부에서 요청 처리, 비즈니스 로직, 데이터 접근 책임 분리

| 구성 요소 | 역할 |
|---|---|
| `Controller` | HTTP 요청 수신, 요청 DTO 검증, Service 호출 및 응답 반환 |
| `Service` | 비즈니스 흐름 처리, 도메인 객체 활용 및 트랜잭션 관리 |
| `Domain` | 엔티티와 도메인 상태, 핵심 규칙 관리 |
| `Repository` | 데이터베이스 조회, 저장 등 영속성 처리 |
| `DTO` | API 요청, 응답 데이터 전달 |

### 설계 원칙

* Controller의 비즈니스 로직 및 Repository 직접 호출 제외
* Service를 통한 비즈니스 흐름 및 트랜잭션 관리
* Entity와 API 요청, 응답 DTO 분리
* Entity의 API 응답 직접 반환 제외
* 외부 API 호출, 응답 변환과 서비스 내부 비즈니스 로직 분리

### 패키지 구성

```text
com.dosirock
│
├── auth                        # 이메일 인증, 회원가입, 로그인
│
├── user                        # 사용자 프로필 및 설정
│
├── ingredient                  # 서비스 재료 및 관리 기준
│
├── inventory                   # 냉장고 재고
│
├── idempotency                 # 중복 요청 방지와 이전 성공 응답 반환
│
├── mealplan                    # 주간 도시락 제안 및 확정
│
├── recipe                      # AI 상세 레시피
│
├── cooking                     # 조리 완료 및 재고 반영
│
├── price                       # 가격 수집 및 예상 비용 계산
│
├── external                    # 외부 API 연동
│   ├── ai
│   ├── at
│   └── kape
│
├── global                      # 공통 설정
│   ├── config
│   ├── exception
│   ├── health
│   ├── response
│   ├── security
│   └── validation
│
└── DosiRockApplication
```

각 기능 패키지 내부의 공통 구성

```text
inventory
├── controller
├── service
├── domain
├── repository
└── dto
```

### 패키지 역할

| 패키지 | 역할 |
|---|---|
| `auth` | 이메일 인증 코드, 약관 동의, 회원가입, 로그인, JWT, 비밀번호 재설정 |
| `user` | 사용자 프로필, 외식 한 끼 기준 비용 등 설정, 회원 탈퇴 |
| `ingredient` | 재료 ID, 이름, 분류, 단위, 관리 방식, 외부 가격 매핑 |
| `inventory` | 재료 등록과 최종 보유량 저장, 보유 여부 관리와 삭제 |
| `idempotency` | 요청 키와 성공 응답 저장, 동일 요청의 이전 응답 반환 및 만료 기록 정리 |
| `mealplan` | 추천 조건, 주간 한 끼 구성, 요일별 교체 및 계획 확정 |
| `recipe` | 메뉴별 AI 상세 레시피 생성, 저장, 조회 |
| `cooking` | 조리 완료 처리, 사용량 차감 및 도시락 통계 |
| `price` | 가격 이력, 기준 수량, 단위 변환, 예상 비용, 변동률 계산 |
| `external` | AI, aT, KAPE API 호출 및 외부 응답 변환 |
| `global` | 공통 설정, 응답 형식, 예외 처리 및 검증 |

<br>

## 주요 기능

### 계정 (Account)

**이메일 인증 기반 회원가입과 로그인**

* 약관 동의
* 6자리 이메일 인증 코드 발송 및 확인
* 비밀번호와 닉네임 설정
* 로그인 및 로그아웃
* 비밀번호 찾기의 인증 코드 발송 및 재설정
* 회원 탈퇴 및 사용자 데이터 삭제

### 이번주 레시피 (AI Recipe)

**냉장고 재료를 활용한 월~금 1인분 도시락 구성**

* 먼저 사용할 재료 선택
* 이번 주 먹고 싶은 재료 선택
* 국물 메뉴 포함 여부 설정
* 보유량과 사용 우선순위를 반영한 AI 주간 메뉴 제안
* 한그릇형, 반찬형, 국물 포함형의 한 끼 구성
* 밥을 제외한 기본 1~3개 요리 구성
* 메뉴 수를 채우기 위한 불필요한 반찬 추가 제외
* 주간 추천 단계에서 메뉴 구성, 재료별 필요량, 메뉴별 및 하루 총 예상 조리 시간 생성
* 보유하지 않은 재료의 메뉴 활용 허용 및 주간 추가 재료 8종 이내 제한
* 요일 선택을 통한 날짜별 도시락 구성 조회
* 선택한 요일의 한 끼 구성 교체
* 다시 제안 횟수 제한 및 남은 횟수 안내
* 주간 전체 사용량을 반영한 부족 재료 목록 제공
* 주간 계획 확정
* 매주 토요일 00:00, 한국 시간 기준 대상 주를 다음 월~금으로 전환
* 사용자 요청 시에만 제안 생성, 서버의 계획 자동 생성 제외

**메뉴별 AI 상세 레시피**

* 사용자가 선택한 메뉴의 상세 레시피 생성
* 주간 계획의 재료, 필요량을 반영한 상세 조리 순서 제공
* 재료별 필요량, 보유량, 부족량 표시
* 생성한 레시피 재조회

**조리 완료 및 재고 반영**

* 실제 조리 완료 시 사용 재료의 재고 차감
* 계획 제안, 교체, 확정 단계의 실제 재고 차감 제외
* 재고 부족 시 보유한 만큼 차감하고 `0`에서 중단
* 음수 재고 및 자동 보충 제외

### 냉장고 (Refrigerator)

**재료 특성에 따른 보유 정보 관리**

* 서비스 재료 목록에서 선택하여 냉장고 등록
* 수량 관리 재료의 최종 보유량 등록과 수정
* 기본 재료의 보유 여부 전환
* 재료별 보관 기준을 기본값으로 표시하고 사용자가 입력한 소비기한 저장
* 기한이 지난 재료를 포함해 소비기한이 7일 뒤까지인 재료의 사용 우선순위 안내
* 구매 재료의 최종 보유 정보 일괄 저장과 같은 요청 재전송의 중복 처리 방지
* 냉장고 재료 삭제
* 실제 재고와 주간 계획상의 사용 예정량 구분

### 마이페이지 (My Page)

**사용자 정보와 도시락 준비 현황 관리**

* 사용자 프로필 및 비밀번호 변경
* 외식 한 끼 기준 비용 설정
* 조리 완료 기록에 따른 도시락 준비 횟수 집계
* 외식 기준 비용과 도시락 재료비를 비교한 예상 절약액 제공
* 앱 정보 및 가격 데이터 안내

<br>

## 가격 데이터 및 비용 계산

시세와 절약 정보는 메뉴 선택을 돕는 보조 정보로 제공

### 가격 출처

| 방식 | 출처 | 개수 | 사용 가격 |
|---|---|---|---|
| API 자동 수집 | aT 최근일자 도소매가격정보 | 28 | 소매 평균가격 |
| API 자동 수집 | KAPE 일자별 축산물소비자가격 정보 | 8 | 소비자 평균가격 |
| 서버 등록 | KAMIS 가공식품 소매가격 CSV | 6 | 조사일 평균가 |
| 서버 등록 | 쿠팡 대표 상품 판매가 직접 조사 | 16 | 제품 전체 판매가격 |

aT 소매 가격을 제공하지 않는 품목은 직접 조사 기준가격으로 등록

<br>

## 네이밍 컨벤션

| 분류 | 패턴 | 예시 |
|---|---|---|
| 패키지 | 소문자 도메인명 | `inventory` |
| 테이블 | 복수형 스네이크 케이스 | `email_verifications` |
| Controller | `[기능]Controller` | `InventoryController` |
| Service | `[기능]Service` | `MealPlanService` |
| Repository | `[도메인]Repository` | `InventoryItemRepository` |
| Entity | 도메인명 | `InventoryItem` |
| Request DTO | `[기능]Request` | `CreateMealPlanRequest` |
| Response DTO | `[기능]Response` | `MealPlanResponse` |
| 외부 API Client | `[제공처, 기능]Client` | `KapePriceClient` |
| 설정 클래스 | `[기능]Config` | `SchedulingConfig` |

DTO 클래스명에 `Dto` 접미사 미사용

화면의 영문 표시명과 서버 패키지명 구분, 서버 패키지는 기능, 도메인 기준 명명

<br>

## 브랜치 전략

`main`, `dev`, 작업 브랜치 기반 운영

| 브랜치 | 역할 |
|---|---|
| `main` | 배포 가능한 안정 브랜치 |
| `dev` | 기능 통합 및 iOS 연동 확인 브랜치 |
| `feat/{도메인}-{이슈번호}-{기능명}` | 기능 개발 |
| `fix/{도메인}-{이슈번호}-{기능명}` | 버그 수정 |
| `refactor/{도메인}-{이슈번호}-{기능명}` | 리팩토링 |
| `test/{도메인}-{이슈번호}-{기능명}` | 테스트 작업 |
| `chore/{이슈번호}-{설명}` | 빌드 및 설정 변경 |
| `docs/{이슈번호}-{설명}` | 문서 수정 |

이슈 번호가 없는 작업은 번호 생략

### 예시

```text
feat/auth-3-email-verification
feat/inventory-15-stock-management
fix/cooking-23-duplicate-deduction

chore/1-init-project
docs/readme-update
```

<br>

## 커밋 컨벤션

```text
type: 제목 (#이슈번호)

본문 (선택): 무엇을, 왜 변경했는지 설명
```

* 하나의 커밋에 하나의 논리적인 변경 단위 반영
* 이슈가 있는 작업에만 이슈 번호 표기
* 제목은 변경 내용을 파악할 수 있도록 간결하게 작성

### 커밋 타입

| Type | 설명 | 예시 |
|---|---|---|
| `feat` | 새로운 기능 추가 | `feat: 주간 도시락 추천 API 추가 (#8)` |
| `fix` | 버그 수정 | `fix: 재고 중복 차감 오류 수정 (#15)` |
| `refactor` | 동작 변경 없는 코드 구조 개선 | `refactor: 가격 계산 로직 분리` |
| `docs` | 문서 수정 | `docs: README 업데이트` |
| `style` | 포맷, 들여쓰기 등 코드 스타일 정리 | `style: import 정리` |
| `test` | 테스트 추가 및 수정 | `test: 주간 재료 사용량 검증 테스트 추가` |
| `chore` | 빌드, 의존성, 환경 설정 변경 | `chore: Swagger 의존성 추가` |
| `revert` | 이전 커밋 되돌리기 | `revert: 가격 수집 스케줄 변경 되돌림` |

### 예시

```text
feat: 요일별 도시락 구성 교체 API 추가 (#12)

다른 요일의 계획을 유지하면서 선택한 요일의 한 끼 구성을 변경하도록 구현

- 기존 추천 조건을 반영한 대체 메뉴 생성
- 변경 후 주간 사용량 및 부족 재료 재계산
```

<br>

## Issue / PR 규칙

### Issue

```text
[Tag] 제목
```

* 주요 기능, 버그, 리팩토링 단위로 생성
* Labels 및 담당자 지정
* 작업 목적 / 상세 내용 / 체크리스트 / 참고 사항 포함
* 단순 오타, 문서 수정 등 작은 작업은 Issue 생략 가능

### PR

```text
[Tag] 제목
```

* 기능 개발 PR의 대상 브랜치: `dev`
* 배포 반영 PR의 대상 브랜치: `main`
* Labels 및 담당자 지정
* 관련 이슈 / 변경 목적 / 작업 내용 / 확인 결과 포함
* 관련 이슈가 있으면 `Closes #번호` 연결
* 셀프 리뷰 및 빌드, 관련 테스트 확인 후 직접 병합
* Reviewer는 검토가 필요한 경우에만 지정

<br>

## 환경 설정

* API 인증키, DB 접속정보 등 민감정보의 서버 환경변수 관리
* aT와 KAPE는 공공데이터 인증키 `DATA_API_KEY` 공유, OpenAI는 `OPENAI_API_KEY` 사용
* 로컬 `.env` 및 실제 비밀값의 Git 추적 제외
* 값이 없는 `.env.example`을 통한 필요한 환경변수 목록 공유
* Spring Boot 설정에서 환경변수 참조
* iOS 앱에 외부 AI, 공공데이터 API 인증키 포함 제외
* 외부 API 호출의 백엔드 서버 일원화

<br>

## 배포

`main` 브랜치 Push 기준 자동 배포

1. GitHub Actions에서 빌드, 테스트 수행
2. 커밋 해시 태그 이미지 발행과 `latest` 태그 적용
3. OIDC와 IAM 역할로 배포 러너 IP의 SSH 접속 허용
4. SSH 호스트 키 확인 후 배포 파일과 커밋 해시 태그 이미지 반영
5. Docker Compose 서비스 실행과 HTTPS 헬스체크, SSH 임시 허용 회수

| 항목 | 구성                              |
|---|---------------------------------|
| 이미지 저장소 | Docker Hub                      |
| 서버 | AWS EC2 (Docker Compose)        |
| 데이터베이스 | EC2 PostgreSQL 컨테이너 + 볼륨        |
| 도메인 | `dosirock.duckdns.org`          |
| HTTPS | Caddy 리버스 프록시, 공인 인증서 자동 발급과 갱신 |
| DB 마이그레이션 | 앱 시작 시 Flyway 실행                |

서버 준비와 배포 절차, 필요한 Secrets는 `docs/ci-cd.md` 참조

iOS App Transport Security 기준 충족을 위한 HTTPS 도메인 구성
