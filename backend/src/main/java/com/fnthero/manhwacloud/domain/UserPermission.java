package com.fnthero.manhwacloud.domain;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

public enum UserPermission {
    FILE_DOWNLOAD,
    PAGE_STREAMING,
    OPDS_ACCESS,
    KOREADER_SYNC,
    CHANGE_PASSWORD,
    BOOKMARK_EDIT;

    /**
     * 신규 일반 사용자(USER) 및 기존 계정에 부여되는 하위 호환 기본 권한 집합.
     * KOREADER_SYNC는 신규 기능용으로 기본 부여에서 제외한다.
     */
    public static final Set<UserPermission> DEFAULT_PERMISSIONS = Collections.unmodifiableSet(
            EnumSet.of(
                    FILE_DOWNLOAD,
                    PAGE_STREAMING,
                    OPDS_ACCESS,
                    CHANGE_PASSWORD,
                    BOOKMARK_EDIT
            )
    );
}
