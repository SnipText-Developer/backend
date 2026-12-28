-- 웹에 로그인된 상태에서 크롬 확장을 로그인시키는 1분짜리 일회용 연결 코드 (#142, S2 명세 23·24번).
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
