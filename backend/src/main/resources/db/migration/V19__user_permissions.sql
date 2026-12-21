-- Phase 2-A: 세부 권한(RBAC) 테이블
CREATE TABLE user_permissions (
    user_id INTEGER NOT NULL,
    permission TEXT NOT NULL,
    PRIMARY KEY (user_id, permission),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

-- 기존 모든 계정에 하위 호환 기본 권한 부여
-- KOREADER_SYNC는 신규 기능용 권한이므로 하위 호환성을 위해 기본 부여에서 제외한다.
INSERT INTO user_permissions (user_id, permission)
SELECT id, 'FILE_DOWNLOAD' FROM users
UNION ALL
SELECT id, 'PAGE_STREAMING' FROM users
UNION ALL
SELECT id, 'OPDS_ACCESS' FROM users
UNION ALL
SELECT id, 'CHANGE_PASSWORD' FROM users
UNION ALL
SELECT id, 'BOOKMARK_EDIT' FROM users;
