package com.chatsystem.admin.navigation;

import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.desktop.navigation.ViewInput;
import java.util.Objects;

public final class AdminViewInputs {
    private AdminViewInputs() {
    }

    public record CreateUser(Runnable onSaved) implements ViewInput {
    }

    public record EditUser(String userId, AdminUserDetailDto detail, Runnable onSaved) implements ViewInput {
        public EditUser {
            Objects.requireNonNull(userId, "userId");
        }

        public EditUser(String userId) {
            this(userId, null, null);
        }
    }

    public record ConfirmAction(
            Action action,
            String userId,
            AdminUserDetailDto detail,
            Runnable onConfirmed,
            java.util.function.Supplier<java.util.concurrent.CompletableFuture<?>> operation
    ) implements ViewInput {
        public ConfirmAction {
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(userId, "userId");
        }

        public ConfirmAction(Action action, String userId, AdminUserDetailDto detail, Runnable onConfirmed) {
            this(action, userId, detail, onConfirmed, null);
        }

        public ConfirmAction(Action action, String userId) {
            this(action, userId, null, null, null);
        }
    }

    public enum Action {
        LOCK_USER, LOCK_REPORTED_USER, UNLOCK_USER, SOFT_DELETE_USER, RESET_PASSWORD, RESTORE_USER
    }
}
