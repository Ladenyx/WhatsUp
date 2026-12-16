package com.chatsystem.server.spam;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.AuthenticatedSession;

final class SpamAccess {
    private SpamAccess() {}
    static void require(AuthenticatedSession session, SessionScope scope) {
        if (session == null || !session.isActiveAccountAndSession()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Phiên không còn hợp lệ.");
        }
        if (session.scope() != scope || (scope == SessionScope.ADMIN_APP && session.role() != UserRole.ADMIN)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Không có quyền thực hiện thao tác này.");
        }
    }
}
