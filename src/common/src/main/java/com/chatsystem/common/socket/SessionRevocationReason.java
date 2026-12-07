package com.chatsystem.common.socket;

/** Reason carried inside a {@code session.revoked} Socket event before the TCP socket closes. */
public enum SessionRevocationReason {
    ADMIN_NEW_LOGIN,
    ACCOUNT_LOCKED,
    ACCOUNT_DELETED,
    PASSWORD_CHANGED,
    LOGOUT
}
