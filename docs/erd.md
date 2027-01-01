# SNIPTEXT ERD (S1 대시보드 + S2 크롬 확장)

| 항목 | 내용 |
| --- | --- |
| 버전 | v0.9 (2026-11-22, S2 크롬 확장 반영) |
| v0.9 수정 (2026-11-23) | `refresh_tokens`에 인덱스 `idx_refresh_expires` (expires_at) 추가. 04:00 정리 배치가 만료된 토큰만 골라 지우기 위해서다 (#133, 아래 "04:00 배치 마이그레이션") |
| v0.8 대비 | `extension_link_codes` 추가(웹 → 확장 연결 코드, 3-8). 확장 재발급 토큰은 기존 `refresh_tokens`에 `client_type = EXTENSION`으로 저장(테이블 변경 없음, 설명만 보강). `templates.updated_at`이 확장 동기화(S2 27번) 버전 기준임을 명시. 04:00 배치에 만료된 연결 코드 정리 추가. 갤러리 카테고리 표시 이름 "고객 응대" → "고객응대"(저장 값 `CUSTOMER_SERVICE`는 그대로). 확장 팝업 최근 사용 개수 설명을 기능명세 기준으로 변경 |
| v0.7 → v0.8 | `users.plan_override` 삭제(플랜 구분 없음). `users.template_sort` 삭제(내 템플릿 정렬을 생성 순으로 고정). 템플릿 한도 50개·AI 하루 5회로 설계 메모 수정, 결제·구독 관련 "나중에 추가할 것" 삭제. `social_accounts.provider_user_id`를 `VARCHAR(255)`·`ascii_bin`으로 변경(구글 `sub` 규격). 모두 새 마이그레이션으로 반영 (아래 "마이그레이션" 참고) |
| v0.6 → v0.7 | 설명만 보강: `users.profile_image_url`(500자 초과 시 저장 안 함), `users.last_login_at`(가입도 로그인으로 기록), `refresh_tokens.revoked_at`(재사용 감지 시 계보 폐기), 설계 메모 "가입"(인가 코드 방식). 테이블·컬럼·인덱스 변경 없음 |
| v0.5 → v0.6 | 같은 갤러리 템플릿 여러 번 저장 허용 → `source_gallery_template_id`는 출처 기록·집계용으로만 사용, 인덱스를 `(source_gallery_template_id)` 하나로 변경. 테이블·컬럼 변경 없음 |
| v0.4 → v0.5 | `user_terms_agreements` 추가(약관 버전별 동의 기록), `users.terms_agreed_at` 삭제 |
| DB | MySQL 8.4 / JPA |
| 문자셋 | utf8mb4 |
| 시간 | 모든 시각 컬럼은 KST 기준 `DATETIME(6)` |
| 범위 | S1 대시보드, S2 크롬 확장. 결제·구독은 기획에서 제거됨 (2026-10-31). S3 랜딩(네이버 로그인·1:1 문의)은 보류 |

## 1. 관계도

```mermaid
erDiagram
    users ||--o{ social_accounts : "소셜 연결"
    users ||--o{ user_terms_agreements : "약관 동의"
    users ||--o{ refresh_tokens : "로그인 세션"
    users ||--o{ extension_link_codes : "확장 연결 (S2)"
    users ||--o{ templates : "보유"
    users ||--o{ ai_tone_daily_usages : "AI 사용량"
    gallery_templates |o--o{ templates : "갤러리에서 저장"
    users {
        BIGINT id PK "회원 ID"
        VARCHAR email UK "구글 이메일"
        VARCHAR nickname "구글 이름"
        VARCHAR profile_image_url "프로필 이미지"
        DATETIME last_login_at "마지막 로그인"
        DATETIME created_at
        DATETIME updated_at
        DATETIME deleted_at "탈퇴 시각"
    }
    user_terms_agreements {
        BIGINT id PK
        BIGINT user_id FK "회원"
        VARCHAR terms_type "SERVICE / PRIVACY"
        VARCHAR version "동의한 약관 버전 (예: v1)"
        DATETIME agreed_at "동의 시각"
    }
    social_accounts {
        BIGINT id PK
        BIGINT user_id FK "회원"
        VARCHAR provider "GOOGLE"
        VARCHAR provider_user_id "구글 계정 고유값"
        DATETIME created_at
    }
    refresh_tokens {
        BIGINT id PK
        BIGINT user_id FK "회원"
        VARCHAR client_type "WEB / EXTENSION"
        CHAR token_hash UK "토큰 해시 (원문 저장 안 함)"
        CHAR family_id "같은 로그인에서 이어진 토큰 묶음"
        DATETIME expires_at "만료 (14일)"
        DATETIME revoked_at "폐기 시각"
        DATETIME created_at
    }
    extension_link_codes {
        BIGINT id PK
        BIGINT user_id FK "회원"
        CHAR code_hash UK "연결 코드 해시 (원문 저장 안 함)"
        DATETIME expires_at "만료 (발급 + 1분)"
        DATETIME used_at "사용 시각 (한 번만)"
        DATETIME created_at
    }
    templates {
        BIGINT id PK "템플릿 ID"
        BIGINT user_id FK "주인"
        BIGINT source_gallery_template_id FK "갤러리에서 저장했으면 원본"
        VARCHAR title "이름 (50자)"
        VARCHAR shortcut "단축어 (입력 그대로)"
        VARCHAR shortcut_key "비교용 (정규화 + 소문자)"
        VARCHAR active_shortcut_key "휴지통 아니면 shortcut_key (중복 검사용)"
        TEXT content "본문 (암호화)"
        DATETIME last_used_at "최근 사용 (확장 팝업 최근 사용 목록)"
        DATETIME edited_at "제목·단축어·본문 수정 시각"
        DATETIME deleted_at "휴지통 이동 시각"
        DATETIME created_at
        DATETIME updated_at "모든 변경 (확장 동기화 버전 기준)"
    }
    gallery_templates {
        BIGINT id PK
        VARCHAR category "업무 / 영업 / 고객응대 / 개인"
        VARCHAR title
        VARCHAR shortcut "기본 단축어"
        TEXT content "본문 (공개, 암호화 안 함)"
        INT display_order "노출 순서"
        TINYINT is_published "공개 여부"
        VARCHAR slug UK "랜딩 상세 주소용"
        DATETIME created_at
        DATETIME updated_at
    }
    ai_tone_daily_usages {
        BIGINT id PK
        BIGINT user_id FK "회원"
        DATE usage_date "날짜 (KST)"
        INT used_count "그날 사용 횟수 (최대 5)"
        DATETIME updated_at
    }
```

## 2. 테이블 목록

| 테이블 | 설명 | 비고 |
| --- | --- | --- |
| `users` | 회원 |  |
| `social_accounts` | 소셜 로그인 연결 |  |
| `user_terms_agreements` | 약관 동의 기록 | 약관 종류·버전별 1행. 약관 본문은 DB에 두지 않음 |
| `refresh_tokens` | 재발급 토큰 (웹·확장) | Redis를 쓰면 이 테이블은 Redis로 대체 가능 |
| `extension_link_codes` | 확장 연결 코드 (S2) | 웹에 로그인된 상태에서 확장을 로그인시키는 1분짜리 일회용 코드 |
| `gallery_templates` | 갤러리 템플릿 | 운영자가 DB에 직접 등록. 공개 데이터라 암호화하지 않음 |
| `templates` | 내 템플릿 (휴지통 포함) |  |
| `ai_tone_daily_usages` | AI 톤 교정 일일 사용량 | 날짜별 1행이라 자정 리셋 배치가 필요 없음. 원문·결과는 저장하지 않음 |

## 3. 테이블 명세

### 3-1. `users` — 회원

| 컬럼 | 타입 | NULL | 기본값 | 키 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | BIGINT | N |  | PK | 회원 ID |
| `email` | VARCHAR(255) | N |  | UK | 구글 계정 이메일 |
| `nickname` | VARCHAR(50) | N |  |  | 구글 계정 이름 그대로 (앞뒤 공백 제거, 50자 초과 시 자름, 비어 있으면 이메일 앞부분) |
| `profile_image_url` | VARCHAR(500) | Y |  |  | 구글 프로필 이미지. 없거나 500자를 넘으면 저장하지 않음(null) → 닉네임 첫 글자 아바타 |
| `last_login_at` | DATETIME(6) | Y |  |  | 마지막 로그인 시각 (가입도 로그인으로 기록) |
| `created_at` | DATETIME(6) | N |  |  | 생성 시각 |
| `updated_at` | DATETIME(6) | N |  |  | 수정 시각 |
| `deleted_at` | DATETIME(6) | Y |  |  | 탈퇴 시각 (탈퇴 화면은 미정) |

- 유니크 `uk_users_email` (email)

### 3-2. `social_accounts` — 소셜 로그인 연결

| 컬럼 | 타입 | NULL | 기본값 | 키 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | BIGINT | N |  | PK | ID |
| `user_id` | BIGINT | N |  | FK | 회원 ID |
| `provider` | VARCHAR(20) | N |  |  | GOOGLE |
| `provider_user_id` | VARCHAR(255) | N |  |  | 구글 계정 고유값(ID 토큰의 sub). 대소문자를 구분하는 ASCII라 `ascii_bin` |
| `created_at` | DATETIME(6) | N |  |  | 연결 시각 |

- 유니크 `uk_social_provider_user` (provider, provider_user_id)
- 인덱스 `idx_social_user` (user_id)
- 외래키 `user_id` → `users.id` (삭제 시 CASCADE)

### 3-3. `refresh_tokens` — 재발급 토큰

> Redis를 쓰면 이 테이블은 Redis로 대체 가능

| 컬럼 | 타입 | NULL | 기본값 | 키 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | BIGINT | N |  | PK | ID |
| `user_id` | BIGINT | N |  | FK | 회원 ID |
| `client_type` | VARCHAR(20) | N |  |  | WEB(쿠키로 주고받음) / EXTENSION(응답 본문으로 주고받음, S2) |
| `token_hash` | CHAR(64) | N |  | UK | 토큰 원문 대신 SHA-256 해시 저장 |
| `family_id` | CHAR(36) | N |  |  | 재발급 계보. 이미 쓴 토큰이 다시 오면 계보 전체 폐기 |
| `expires_at` | DATETIME(6) | N |  |  | 만료 시각 |
| `revoked_at` | DATETIME(6) | Y |  |  | 폐기 시각 (로그아웃·교체·재사용 감지 시 계보 폐기) |
| `created_at` | DATETIME(6) | N |  |  | 발급 시각 |

- 유니크 `uk_refresh_token_hash` (token_hash)
- 인덱스 `idx_refresh_user` (user_id)
- 인덱스 `idx_refresh_family` (family_id)
- 인덱스 `idx_refresh_expires` (expires_at): 04:00 정리 배치가 만료된 토큰만 골라 지움
- 외래키 `user_id` → `users.id` (삭제 시 CASCADE)
- 정리 배치는 만료 시각이 지난 토큰만 지운다. 폐기됐지만 만료 전인 토큰은 재사용 감지(계보 폐기)에 쓰므로 남긴다
- 확장 토큰(S2): 연결 코드 교환(24번)마다 새 계보로 저장. 웹 세션과 계보가 달라 재발급이 서로 영향을 주지 않음. 단, 웹 토큰의 재사용(탈취 의심)이 감지되면 그 회원의 확장 토큰도 폐기
- 폐기 범위: 웹 로그아웃(4번)은 그 회원의 웹·확장 토큰 전체, 확장 로그아웃(26번)은 그 확장의 계보만
- 웹 재발급·로그아웃(3·4번)은 WEB 토큰만, 확장 재발급·로그아웃(25·26번)은 EXTENSION 토큰만 받음

### 3-4. `gallery_templates` — 갤러리 템플릿

> 운영자가 DB에 직접 등록. 공개 데이터라 암호화하지 않음

| 컬럼 | 타입 | NULL | 기본값 | 키 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | BIGINT | N |  | PK | 갤러리 템플릿 ID |
| `category` | VARCHAR(20) | N |  |  | WORK(업무) / SALES(영업) / CUSTOMER_SERVICE(고객응대) / PERSONAL(개인). 저장 값은 영문, 표시 이름은 서버 열거형 |
| `title` | VARCHAR(50) | N |  |  | 제목 |
| `shortcut` | VARCHAR(11) | N |  |  | 기본 단축어 (/ 포함) |
| `content` | TEXT | N |  |  | 본문 |
| `display_order` | INT | N | 0 |  | 노출 순서 |
| `is_published` | TINYINT(1) | N | 1 |  | 공개 여부 |
| `slug` | VARCHAR(100) | Y |  | UK | S3 랜딩 상세 페이지 주소용 이름 |
| `created_at` | DATETIME(6) | N |  |  | 생성 시각 |
| `updated_at` | DATETIME(6) | N |  |  | 수정 시각 |

- 유니크 `uk_gallery_slug` (slug)
- 인덱스 `idx_gallery_category` (is_published, category, display_order)

### 3-5. `templates` — 내 템플릿 (휴지통 포함)

| 컬럼 | 타입 | NULL | 기본값 | 키 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | BIGINT | N |  | PK | 템플릿 ID |
| `user_id` | BIGINT | N |  | FK | 회원 ID |
| `source_gallery_template_id` | BIGINT | Y |  | FK | 갤러리에서 저장한 경우 원본 ID. 출처 기록·집계용 (같은 원본 여러 번 저장 가능) |
| `title` | VARCHAR(50) | N |  |  | 이름. 앞뒤 공백 제거 후 1~50자 |
| `shortcut` | VARCHAR(11) | N |  |  | 표시용 단축어. / 포함, 입력한 대소문자 그대로 (/Quote) |
| `shortcut_key` | VARCHAR(11) | N |  |  | 비교용 단축어. NFC 정규화 + 소문자 (/quote) |
| `active_shortcut_key` | VARCHAR(11) (생성 컬럼) | Y |  |  | 생성 컬럼. 휴지통이면 NULL → 단축어 점유 해제 |
| `content` | TEXT | N |  |  | 본문 3000자. 서버에서 암호화해 저장 |
| `last_used_at` | DATETIME(6) | Y |  |  | 최근 사용 시각 → 확장 슬래시 팝업 "최근 사용" 목록 (S2 MINI-01, 개수는 화면 상수) |
| `edited_at` | DATETIME(6) | N |  |  | 제목·단축어·본문을 고친 시각. 사용 기록으로는 안 바뀜 |
| `deleted_at` | DATETIME(6) | Y |  |  | 휴지통 이동 시각. 30일 뒤 배치로 영구 삭제 |
| `created_at` | DATETIME(6) | N |  |  | 생성 시각 |
| `updated_at` | DATETIME(6) | N |  |  | 모든 변경(사용 기록·삭제·복구 포함) → 확장 동기화(S2 27번) 버전 기준. 대량 갱신 쿼리도 직접 넣어야 함 |

- 유니크 `uk_templates_user_active_shortcut` (user_id, active_shortcut_key)
- 인덱스 `idx_templates_user_deleted` (user_id, deleted_at)
- 인덱스 `idx_templates_user_updated` (user_id, updated_at): 확장 동기화 버전(가장 늦은 `updated_at`)을 한 번에 구함
- 인덱스 `idx_templates_gallery` (source_gallery_template_id): 외래키용 + 갤러리 템플릿별 저장 수 집계
- 인덱스 `idx_templates_deleted_at` (deleted_at)
- 외래키 `user_id` → `users.id` (삭제 시 CASCADE)
- 외래키 `source_gallery_template_id` → `gallery_templates.id` (삭제 시 SET NULL)

### 3-6. `ai_tone_daily_usages` — AI 톤 교정 일일 사용량

> 날짜별 1행이라 자정 리셋 배치가 필요 없음. 원문·결과는 저장하지 않음

| 컬럼 | 타입 | NULL | 기본값 | 키 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | BIGINT | N |  | PK | ID |
| `user_id` | BIGINT | N |  | FK | 회원 ID |
| `usage_date` | DATE | N |  |  | KST 기준 날짜 |
| `used_count` | INT | N | 0 |  | 그날 사용 횟수 |
| `updated_at` | DATETIME(6) | N |  |  | 수정 시각 |

- 유니크 `uk_ai_usage_user_date` (user_id, usage_date)
- 외래키 `user_id` → `users.id` (삭제 시 CASCADE)

### 3-7. `user_terms_agreements` — 약관 동의 기록

| 컬럼 | 타입 | NULL | 기본값 | 키 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | BIGINT | N |  | PK | ID |
| `user_id` | BIGINT | N |  | FK | 회원 ID |
| `terms_type` | VARCHAR(20) | N |  |  | SERVICE(이용약관) / PRIVACY(개인정보 수집·이용). 마케팅 동의가 생기면 MARKETING 추가 |
| `version` | VARCHAR(20) | N |  |  | 동의한 약관 버전 (예: v1). 현재 버전은 서버 설정값 |
| `agreed_at` | DATETIME(6) | N |  |  | 동의 시각 |

- 유니크 `uk_terms_user_type_version` (user_id, terms_type, version)
- 외래키 `user_id` → `users.id` (삭제 시 CASCADE)
- 가입 완료 시 SERVICE·PRIVACY 두 줄을 현재 버전으로 저장. 회원과 같은 트랜잭션
- 약관이 바뀌면 설정값의 버전만 올림. 로그인 때 "회원의 최신 동의 버전 < 현재 버전"이면 재동의 필요 (재동의 화면·API는 약관 변경이 생길 때 추가)

### 3-8. `extension_link_codes` — 확장 연결 코드 (S2)

> 웹(대시보드)에 로그인된 상태에서 확장을 로그인시키는 1분짜리 일회용 코드. 웹이 발급(23번)해 확장에 메시지로 넘기고, 확장이 토큰으로 교환(24번)한다. Redis를 쓰면 이 테이블은 Redis로 대체 가능

| 컬럼 | 타입 | NULL | 기본값 | 키 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | BIGINT | N |  | PK | ID |
| `user_id` | BIGINT | N |  | FK | 회원 ID |
| `code_hash` | CHAR(64) | N |  | UK | 연결 코드 원문 대신 SHA-256 해시 |
| `expires_at` | DATETIME(6) | N |  |  | 만료 시각 (발급 + 1분) |
| `used_at` | DATETIME(6) | Y |  |  | 사용 시각. 값이 있으면 다시 못 씀 |
| `created_at` | DATETIME(6) | N |  |  | 발급 시각 |

- 유니크 `uk_link_code_hash` (code_hash)
- 인덱스 `idx_link_code_user` (user_id)
- 외래키 `user_id` → `users.id` (삭제 시 CASCADE)
- 사용 처리는 `used_at IS NULL AND expires_at > 지금` 조건부 수정으로 한다. 같은 코드로 동시에 두 번 와도 하나만 성공
- 같은 회원이 여러 번 발급해도 이전 코드를 지우지 않음 (각자 1분 뒤 만료)
- 웹 로그아웃(4번) 때 그 회원의 안 쓴 코드(`used_at IS NULL`)를 삭제. 교환(24번)도 회원 행을 먼저 잠가 로그아웃과 순서를 정함
- 만료된 코드는 매일 04:00 배치로 삭제 (UT 뒤 추가. 1분 뒤에는 쓸 수 없으므로 남아 있어도 동작에 문제 없음)

## 4. 설계 메모

| 주제 | 내용 |
| --- | --- |
| 단축어 중복 | `(user_id, active_shortcut_key)` 유니크. 휴지통이면 생성 컬럼이 NULL이 되어 점유 해제. 정규화(NFC + 소문자)는 앱에서 하고 컬럼은 이진 비교. JPA에서는 생성 컬럼을 `insertable = false, updatable = false`로 매핑 |
| 정렬 | 내 템플릿은 생성 순(오래된 것 먼저)으로 고정 (기획 확정 11/1). `ORDER BY id`로 처리하며, `idx_templates_user_deleted (user_id, deleted_at)` 인덱스 끝에 기본키가 붙어 있어 따로 정렬하지 않음. 복구한 템플릿은 원래 자리로 돌아감 |
| 사용 기록 | 사용 횟수는 저장하지 않음(기획 확정). 복사·삽입 시 `last_used_at`만 갱신. 사용 통계는 분석 도구 이벤트로 확인 |
| 한도 검사 | 휴지통 제외 개수로 셈 (모든 사용자 50개). 생성·복구·갤러리 저장은 회원 행을 잠그고 검사 후 저장 |
| 한도 숫자 | 템플릿 50개·AI 하루 5회. 플랜 구분이 없어 DB에 두지 않고 서버 한 곳에서 관리 |
| AI 사용량 | 요청 시 `used_count < 5` 조건으로 1 올려 선점, AI 실패·타임아웃이면 1 되돌림 |
| 본문 암호화 | `templates.content`만 AES-GCM 암호화(JPA 변환기). DB 본문 검색은 하지 않음 |
| 상단 통합 검색 (DSH-09) | DB 변경 없음. 화면이 내 템플릿 전체 + 갤러리 전체를 받아서 검색 (본문 암호화 때문에 서버 검색 불가) |
| 카드 변수명 (MYT-05) | 컬럼 없음. 조회할 때 복호화한 본문에서 변수 정규식으로 뽑아 응답의 `variables`로 내려줌 |
| 카드 표시 변경 (MYT-05) | 최근 사용 시각은 카드에서 빠졌지만 `last_used_at`은 확장 슬래시 팝업 "최근 사용"(S2 MINI-01) 기준이라 유지 |
| 확장 로그인 (S2) | 확장에는 로그인 화면이 없음. 웹이 연결 코드를 발급(23번)해 확장에 메시지로 넘기고, 확장이 교환(24번)해 `refresh_tokens`에 EXTENSION 토큰을 받음. 코드는 해시만 저장하고 1분 안에 한 번만 사용 |
| 확장 동기화 (S2) | 버전 = 회원 템플릿(휴지통 포함)의 가장 늦은 `updated_at` + 휴지통 제외 개수. 바뀌었으면 전체 목록(최대 50개)을 내려줌. 변경분만 보내지 않으므로 삭제 기록 테이블이 필요 없음. 휴지통 영구 삭제는 목록에 영향이 없어 버전이 바뀌지 않아도 됨 |
| 확장 검색 (S2) | DB 변경 없음. 확장이 받은 목록으로 화면에서 검색 (대시보드 통합 검색과 같은 이유) |
| 가입 | 구글 로그인(인가 코드 교환 → ID 토큰 검증) → (처음 온 사용자) 약관 동의 화면 → 동의 시 회원 생성 + 소셜 계정 연결 + 약관 동의 기록 저장(한 트랜잭션). 동의 전에는 회원 정보를 저장하지 않음 |
| 탈퇴 (화면 미정) | 템플릿·토큰·AI 사용량 삭제. 약관 동의 기록 보존 기간은 탈퇴 정책 정할 때 같이 결정 |
| 시간대 | KST로 저장하므로 서버(JVM)와 DB 접속 시간대를 `Asia/Seoul`로 고정해야 함 |
| PostgreSQL로 바꾸면 | 단축어 유니크를 부분 인덱스(`WHERE deleted_at IS NULL`)로, `DATETIME(6)`→`TIMESTAMP`, `TINYINT(1)`→`BOOLEAN`. 나머지 구조 동일 |

## 5. 배치 작업

| 시각 (KST) | 작업 |
| --- | --- |
| 매일 00:10 | 휴지통 30일 지난 템플릿 영구 삭제 |
| 매일 04:00 | 만료된 재발급 토큰 정리, 만료된 확장 연결 코드 정리 (연결 코드는 S2, UT 뒤 추가) |

- 모든 배치는 셰드락으로 잠가 서버 여러 대(배포 중 겹치는 컨테이너 포함)에서도 한 번만 돈다. 잠금 행은 `shedlock` 테이블에 배치 이름마다 1행이고, 잠금 시각은 DB 시각(UTC)으로 넣고 비교한다 (`V202611240039__create_shedlock.sql`, 아래 DDL)
- 테스트에서는 스케줄 실행만 끄고(`SNIPTEXT_SCHEDULING_ENABLED=false`) 잠금은 그대로 쓴다
- 00:10 배치는 `idx_templates_deleted_at`으로 대상 회원을 찾은 뒤, 회원마다 따로 트랜잭션을 열어 회원 행을 잠그고 `idx_templates_user_deleted`로 지운다. 삭제 시각으로 여러 회원의 행을 한 번에 지우면 복구와 교착이 나기 때문이다 (#81)

## 6. 확정 사항과 나중에 추가할 것

| 항목 | 결정 | ERD 반영 |
| --- | --- | --- |
| 변수 타입 | 텍스트만 | 변수 테이블 없음, 본문에서 파싱 |
| 갤러리 저장 | 같은 템플릿 여러 번 저장 가능, 저장됨 표시 없음, 저장할 때마다 한도 한 칸 (기획 확정 10/17) | 유니크 제약 없음 |
| 템플릿 이름 | 50자 | `templates.title` VARCHAR(50) |
| 카테고리·태그 | 내 템플릿에는 없음 | 컬럼 없음 |
| 닉네임 | 구글 이름 그대로 | `users.nickname` |
| 약관 동의 | 첫 로그인 직후 필수 동의 1개 (마케팅은 필요해지면 추가) | `user_terms_agreements`에 약관 종류·버전별 기록 (팀 리뷰 반영) |
| 약관 본문·관리자 페이지 | 이번 범위 아님 | 본문은 랜딩의 버전별 정적 페이지(예: `/terms/v1`). 관리자 페이지가 생기면 그때 약관 테이블 추가 |
| 갤러리 출처 | 유지 (출처 기록·집계용) | `templates.source_gallery_template_id`. 내용은 복사만 하고 동기화하지 않음. 저장 수는 이 컬럼으로 집계 (`save_count` 컬럼 두지 않음) |
| 사용 횟수 | 제거 | `use_count` 없음, `last_used_at`만 유지 |
| 결제·구독 | 기획에서 제거 (2026-10-31) | 구독·결제 테이블 없음, `users.plan_override` 삭제 |
| 템플릿 한도 | 모든 사용자 50개 | 컬럼 없음 (서버 설정값) |
| AI 톤 교정 | 모든 사용자 하루 5회 | `ai_tone_daily_usages` 그대로 (한도 숫자만 변경) |
| 내 템플릿 정렬 | 생성 순 고정 (정렬 드롭다운 삭제, 11/1) | `users.template_sort` 삭제 |
| 확장 로그인 방식 (S2) | 웹 로그인 + 일회용 연결 코드 (확장에 로그인 화면 없음) | `extension_link_codes` 추가 |
| 확장 로그아웃 범위 (S2) | 확장 로그아웃은 확장만, 웹 로그아웃은 확장까지 (기능명세 EXT-02·DSH-07) | `refresh_tokens` 그대로 (폐기 범위만 다름) |
| 확장 동기화 (S2) | 바뀌었을 때만 전체 목록 (같은 브라우저는 즉시, 다른 기기는 1분 이내) | 컬럼 없음. `templates.updated_at` + `idx_templates_user_updated` 사용 |
| 갤러리 카테고리 표시 이름 | "고객응대" (기획 표기, 11/22) | 저장 값 `CUSTOMER_SERVICE` 그대로. 서버 열거형 표시 이름만 변경 |

### 마이그레이션

`plan_override`·`template_sort`는 이미 병합된 초기 마이그레이션(`V202610241618__init_schema.sql`)에 있으므로 그 파일은 고치지 않고 새 파일로 삭제합니다.

```sql
-- V{yyyyMMddHHmm}__drop_users_plan_override_and_template_sort.sql
ALTER TABLE users
    DROP COLUMN plan_override,
    DROP COLUMN template_sort;
```

- 개발용 시드(`R__dev_seed_users.sql`)에서 두 컬럼을 넣는 부분이 있으면 그것도 같이 지워야 합니다. 플라이웨이는 버전 마이그레이션(컬럼 삭제)을 모두 끝낸 뒤 반복 실행 시드를 돌리므로, 시드를 그대로 두면 새로 만드는 DB(테스트컨테이너 포함)에서 실패합니다. 같은 PR에서 함께 고칩니다.

구글 `sub`는 대소문자를 구분하는 ASCII 최대 255자입니다. 초기 마이그레이션의 `VARCHAR(100)`과 기본 정렬 규칙(대소문자 구분 안 함)으로는 맞지 않아 새 파일로 바꿉니다.

```sql
-- V202610311700__widen_social_provider_user_id.sql
ALTER TABLE social_accounts
    MODIFY provider_user_id VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
        COMMENT '구글 계정 고유값(ID 토큰의 sub, 대소문자 구분)';
```

### S2 마이그레이션

새 테이블 하나만 추가합니다. 기존 테이블은 바뀌지 않습니다.

```sql
-- V202612261400__create_extension_link_codes.sql
CREATE TABLE extension_link_codes (
    id                           BIGINT NOT NULL AUTO_INCREMENT COMMENT 'ID',
    user_id                      BIGINT NOT NULL COMMENT '회원 ID',
    code_hash                    CHAR(64) NOT NULL COMMENT '연결 코드 원문 대신 SHA-256 해시',
    expires_at                   DATETIME(6) NOT NULL COMMENT '만료 시각 (발급 + 1분)',
    used_at                      DATETIME(6) NULL COMMENT '사용 시각. 값이 있으면 다시 못 씀',
    created_at                   DATETIME(6) NOT NULL COMMENT '발급 시각',
    PRIMARY KEY (id),
    UNIQUE KEY uk_link_code_hash (code_hash),
    KEY idx_link_code_user (user_id),
    CONSTRAINT fk_link_code_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '확장 연결 코드';
```

- UT용 갤러리 템플릿 27개는 스키마 변경이 아니라 데이터 마이그레이션(`V{yyyyMMddHHmm}__insert_gallery_templates.sql`)으로 넣습니다. 출시 전 서버에 있던 개발용 샘플 갤러리는 이 마이그레이션에서 지웁니다.

### 04:00 배치 마이그레이션

만료된 재발급 토큰을 인덱스로 찾아 나눠 지우기 위해 인덱스만 추가합니다 (#133).

```sql
-- V202611251400__add_refresh_tokens_expires_index.sql
ALTER TABLE refresh_tokens
    ADD INDEX idx_refresh_expires (expires_at);
```

## 부록. DDL (MySQL 8.4)

```sql
-- SNIPTEXT ERD - MySQL 8.4 / v0.9 (2026-11-22, S2 확장 연결 코드 추가까지 반영한 최종 모양)
-- 시간 컬럼은 모두 KST 기준. 결제·구독은 기획에서 제거됨

-- 회원
CREATE TABLE users (
    id                           BIGINT NOT NULL AUTO_INCREMENT COMMENT '회원 ID',
    email                        VARCHAR(255) NOT NULL COMMENT '구글 계정 이메일',
    nickname                     VARCHAR(50) NOT NULL COMMENT '구글 계정 이름 그대로 (앞뒤 공백 제거, 50자 초과 시 자름, 비어 있으면 이메일 앞부분)',
    profile_image_url            VARCHAR(500) NULL COMMENT '구글 프로필 이미지. 없으면 닉네임 첫 글자 아바타',
    last_login_at                DATETIME(6) NULL COMMENT '마지막 로그인 시각',
    created_at                   DATETIME(6) NOT NULL COMMENT '생성 시각',
    updated_at                   DATETIME(6) NOT NULL COMMENT '수정 시각',
    deleted_at                   DATETIME(6) NULL COMMENT '탈퇴 시각 (탈퇴 화면은 미정)',
    PRIMARY KEY (id),
    UNIQUE KEY uk_users_email (email)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '회원';

-- 소셜 로그인 연결
CREATE TABLE social_accounts (
    id                           BIGINT NOT NULL AUTO_INCREMENT COMMENT 'ID',
    user_id                      BIGINT NOT NULL COMMENT '회원 ID',
    provider                     VARCHAR(20) NOT NULL COMMENT 'GOOGLE',
    provider_user_id             VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '구글 계정 고유값(ID 토큰의 sub, 대소문자 구분)',
    created_at                   DATETIME(6) NOT NULL COMMENT '연결 시각',
    PRIMARY KEY (id),
    UNIQUE KEY uk_social_provider_user (provider, provider_user_id),
    KEY idx_social_user (user_id),
    CONSTRAINT fk_social_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '소셜 로그인 연결';

-- 약관 동의 기록 : 어떤 회원이 어떤 약관의 어느 버전에 동의했는지. 약관 본문은 랜딩의 버전별 정적 페이지
CREATE TABLE user_terms_agreements (
    id                           BIGINT NOT NULL AUTO_INCREMENT COMMENT 'ID',
    user_id                      BIGINT NOT NULL COMMENT '회원 ID',
    terms_type                   VARCHAR(20) NOT NULL COMMENT 'SERVICE(이용약관) / PRIVACY(개인정보 수집·이용). 마케팅 동의가 생기면 MARKETING 추가',
    version                      VARCHAR(20) NOT NULL COMMENT '동의한 약관 버전 (예: v1). 현재 버전은 서버 설정값',
    agreed_at                    DATETIME(6) NOT NULL COMMENT '동의 시각',
    PRIMARY KEY (id),
    UNIQUE KEY uk_terms_user_type_version (user_id, terms_type, version),
    CONSTRAINT fk_terms_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '약관 동의 기록';

-- 재발급 토큰 : Redis를 쓰면 이 테이블은 Redis로 대체 가능
CREATE TABLE refresh_tokens (
    id                           BIGINT NOT NULL AUTO_INCREMENT COMMENT 'ID',
    user_id                      BIGINT NOT NULL COMMENT '회원 ID',
    client_type                  VARCHAR(20) NOT NULL COMMENT 'WEB / EXTENSION',
    token_hash                   CHAR(64) NOT NULL COMMENT '토큰 원문 대신 SHA-256 해시 저장',
    family_id                    CHAR(36) NOT NULL COMMENT '재발급 계보. 이미 쓴 토큰이 다시 오면 계보 전체 폐기',
    expires_at                   DATETIME(6) NOT NULL COMMENT '만료 시각',
    revoked_at                   DATETIME(6) NULL COMMENT '폐기 시각 (로그아웃·교체)',
    created_at                   DATETIME(6) NOT NULL COMMENT '발급 시각',
    PRIMARY KEY (id),
    UNIQUE KEY uk_refresh_token_hash (token_hash),
    KEY idx_refresh_user (user_id),
    KEY idx_refresh_family (family_id),
    KEY idx_refresh_expires (expires_at),
    CONSTRAINT fk_refresh_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '재발급 토큰';

-- 확장 연결 코드 (S2) : 1분짜리 일회용 코드. Redis를 쓰면 이 테이블은 Redis로 대체 가능
CREATE TABLE extension_link_codes (
    id                           BIGINT NOT NULL AUTO_INCREMENT COMMENT 'ID',
    user_id                      BIGINT NOT NULL COMMENT '회원 ID',
    code_hash                    CHAR(64) NOT NULL COMMENT '연결 코드 원문 대신 SHA-256 해시',
    expires_at                   DATETIME(6) NOT NULL COMMENT '만료 시각 (발급 + 1분)',
    used_at                      DATETIME(6) NULL COMMENT '사용 시각. 값이 있으면 다시 못 씀',
    created_at                   DATETIME(6) NOT NULL COMMENT '발급 시각',
    PRIMARY KEY (id),
    UNIQUE KEY uk_link_code_hash (code_hash),
    KEY idx_link_code_user (user_id),
    CONSTRAINT fk_link_code_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '확장 연결 코드';

-- 갤러리 템플릿 : 운영자가 DB에 직접 등록. 공개 데이터라 암호화하지 않음
CREATE TABLE gallery_templates (
    id                           BIGINT NOT NULL AUTO_INCREMENT COMMENT '갤러리 템플릿 ID',
    category                     VARCHAR(20) NOT NULL COMMENT 'WORK(업무) / SALES(영업) / CUSTOMER_SERVICE(고객응대) / PERSONAL(개인)',
    title                        VARCHAR(50) NOT NULL COMMENT '제목',
    shortcut                     VARCHAR(11) NOT NULL COMMENT '기본 단축어 (/ 포함)',
    content                      TEXT NOT NULL COMMENT '본문',
    display_order                INT NOT NULL DEFAULT 0 COMMENT '노출 순서',
    is_published                 TINYINT(1) NOT NULL DEFAULT 1 COMMENT '공개 여부',
    slug                         VARCHAR(100) NULL COMMENT 'S3 랜딩 상세 페이지 주소용 이름',
    created_at                   DATETIME(6) NOT NULL COMMENT '생성 시각',
    updated_at                   DATETIME(6) NOT NULL COMMENT '수정 시각',
    PRIMARY KEY (id),
    UNIQUE KEY uk_gallery_slug (slug),
    KEY idx_gallery_category (is_published, category, display_order)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '갤러리 템플릿';

-- 내 템플릿 (휴지통 포함)
CREATE TABLE templates (
    id                           BIGINT NOT NULL AUTO_INCREMENT COMMENT '템플릿 ID',
    user_id                      BIGINT NOT NULL COMMENT '회원 ID',
    source_gallery_template_id   BIGINT NULL COMMENT '갤러리에서 저장한 경우 원본 ID (출처 기록·집계용, 같은 원본 여러 번 가능)',
    title                        VARCHAR(50) NOT NULL COMMENT '이름. 앞뒤 공백 제거 후 1~50자',
    shortcut                     VARCHAR(11) NOT NULL COMMENT '표시용 단축어. / 포함, 입력한 대소문자 그대로 (/Quote)',
    shortcut_key                 VARCHAR(11) COLLATE utf8mb4_bin NOT NULL COMMENT '비교용 단축어. NFC 정규화 + 소문자 (/quote)',
    active_shortcut_key          VARCHAR(11) COLLATE utf8mb4_bin GENERATED ALWAYS AS (IF(deleted_at IS NULL, shortcut_key, NULL)) STORED COMMENT '생성 컬럼. 휴지통이면 NULL → 단축어 점유 해제',
    content                      TEXT NOT NULL COMMENT '본문 3000자. 서버에서 암호화해 저장',
    last_used_at                 DATETIME(6) NULL COMMENT '최근 사용 시각 → 확장 슬래시 팝업 최근 사용 목록 (S2)',
    edited_at                    DATETIME(6) NOT NULL COMMENT '제목·단축어·본문을 고친 시각. 사용 기록으로는 안 바뀜',
    deleted_at                   DATETIME(6) NULL COMMENT '휴지통 이동 시각. 30일 뒤 배치로 영구 삭제',
    created_at                   DATETIME(6) NOT NULL COMMENT '생성 시각',
    updated_at                   DATETIME(6) NOT NULL COMMENT '모든 변경(사용 기록·삭제·복구 포함) → 확장 동기화 버전 기준',
    PRIMARY KEY (id),
    UNIQUE KEY uk_templates_user_active_shortcut (user_id, active_shortcut_key),
    KEY idx_templates_user_deleted (user_id, deleted_at),
    KEY idx_templates_user_updated (user_id, updated_at),
    KEY idx_templates_gallery (source_gallery_template_id),
    KEY idx_templates_deleted_at (deleted_at),
    CONSTRAINT fk_templates_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_templates_gallery FOREIGN KEY (source_gallery_template_id) REFERENCES gallery_templates (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '내 템플릿 (휴지통 포함)';

-- AI 톤 교정 일일 사용량 : 날짜별 1행이라 자정 리셋 배치가 필요 없음. 원문·결과는 저장하지 않음
CREATE TABLE ai_tone_daily_usages (
    id                           BIGINT NOT NULL AUTO_INCREMENT COMMENT 'ID',
    user_id                      BIGINT NOT NULL COMMENT '회원 ID',
    usage_date                   DATE NOT NULL COMMENT 'KST 기준 날짜',
    used_count                   INT NOT NULL DEFAULT 0 COMMENT '그날 사용 횟수',
    updated_at                   DATETIME(6) NOT NULL COMMENT '수정 시각',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_usage_user_date (user_id, usage_date),
    CONSTRAINT fk_ai_usage_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'AI 톤 교정 일일 사용량';
```

```sql
-- 배치 잠금 (셰드락). 배치 이름마다 1행, 시각은 UTC (V202611240039__create_shedlock.sql)
CREATE TABLE shedlock (
    name                         VARCHAR(64) NOT NULL COMMENT '배치 이름 (@SchedulerLock name)',
    lock_until                   DATETIME(3) NOT NULL COMMENT '잠금이 풀리는 시각 (UTC)',
    locked_at                    DATETIME(3) NOT NULL COMMENT '잠근 시각 (UTC)',
    locked_by                    VARCHAR(255) NOT NULL COMMENT '잠근 서버 (호스트 이름)',
    PRIMARY KEY (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '배치 잠금 (셰드락)';
```
