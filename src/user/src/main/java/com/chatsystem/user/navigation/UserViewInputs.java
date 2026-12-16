package com.chatsystem.user.navigation;

import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.common.dto.messaging.ConversationSummaryDto;
import com.chatsystem.common.dto.ai.AiAssistResponse;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

public final class UserViewInputs {
    private UserViewInputs() {
    }

    public record DirectChat(String userId) implements ViewInput {
        public DirectChat {
            Objects.requireNonNull(userId, "userId");
        }
    }

    public record MessageLocation(String conversationId, String messageId) implements ViewInput {
        public MessageLocation {
            Objects.requireNonNull(conversationId, "conversationId");
            Objects.requireNonNull(messageId, "messageId");
        }
    }

    public record CreateGroup(List<String> preselectedUserIds) implements ViewInput {
        public CreateGroup {
            preselectedUserIds = List.copyOf(preselectedUserIds);
        }
    }

    public record Conversation(ConversationSummaryDto summary, Runnable clearHistory,
                               Runnable findMessages, Runnable selectMessages,
                               Runnable reportSpam, Consumer<UUID> revealMessage) implements ViewInput {
        public Conversation(ConversationSummaryDto summary, Runnable clearHistory,
                            Runnable findMessages, Runnable selectMessages,
                            Runnable reportSpam) {
            this(summary, clearHistory, findMessages, selectMessages, reportSpam, null);
        }

        public Conversation(ConversationSummaryDto summary, Runnable clearHistory,
                            Runnable findMessages, Runnable selectMessages) {
            this(summary, clearHistory, findMessages, selectMessages, null, null);
        }

        public Conversation {
            Objects.requireNonNull(summary, "summary");
            Objects.requireNonNull(clearHistory, "clearHistory");
            Objects.requireNonNull(findMessages, "findMessages");
            Objects.requireNonNull(selectMessages, "selectMessages");
        }
    }

    public record MessageSearch(String conversationId, Consumer<String> revealMessage) implements ViewInput {
        public MessageSearch {
            Objects.requireNonNull(conversationId, "conversationId");
            Objects.requireNonNull(revealMessage, "revealMessage");
        }
    }

    public record ReportSpam(String conversationId, List<String> selectedMessageIds) implements ViewInput {
        public ReportSpam {
            Objects.requireNonNull(conversationId, "conversationId");
            selectedMessageIds = List.copyOf(selectedMessageIds);
        }
    }

    public record AiAssistant(String conversationId, AiMode mode, String draft,
                              Consumer<String> useSuggestion,
                              Supplier<CompletableFuture<AiAssistResponse>> load,
                              BooleanSupplier isCurrent) implements ViewInput {
        public AiAssistant(String conversationId, AiMode mode, String draft, Consumer<String> useSuggestion) {
            this(conversationId, mode, draft, useSuggestion, null, () -> true);
        }
        public AiAssistant(String conversationId, AiMode mode) {
            this(conversationId, mode, "");
        }

        public AiAssistant(String conversationId, AiMode mode, String draft) {
            this(conversationId, mode, draft, suggestion -> {});
        }

        public AiAssistant {
            Objects.requireNonNull(conversationId, "conversationId");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(draft, "draft");
            Objects.requireNonNull(useSuggestion, "useSuggestion");
            Objects.requireNonNull(isCurrent, "isCurrent");
        }
    }

    public enum AiMode {
        REFINE, RECOMMEND
    }

    public record RegisteredUser(String username) implements ViewInput {
        public RegisteredUser {
            Objects.requireNonNull(username, "username");
        }
    }

    public record AuthTransition(com.chatsystem.common.dto.auth.LoginResponse response, String username) implements ViewInput {
        @Override public String toString() { return "AuthTransition[redacted]"; }
    }

    public enum SignInNotice implements ViewInput { EMAIL_VERIFIED, PASSWORD_CHANGED, REQUEST_EXPIRED }
    public record ForgotUsername(String username) implements ViewInput {}

    public record SignInReason(String message) implements ViewInput {}
    public record ProfileNotice(String message) implements ViewInput {}
    public record ProfileEmailVerification(
            com.chatsystem.common.dto.profile.EmailChangeChallengeResponse challenge,
            Consumer<com.chatsystem.common.dto.profile.ProfileData> onVerified,
            Runnable onCancel, Consumer<String> onFailure) implements ViewInput {}

    public enum RegistrationStep implements ViewInput { EMAIL, PROFILE, EXPIRED }

    public record RegistrationVerification(
            com.chatsystem.common.dto.auth.RegistrationChallengeResponse challenge,
            Consumer<com.chatsystem.common.dto.auth.VerifyRegistrationResponse> onVerified,
            Runnable changeEmail, Runnable cancel,
            Consumer<com.chatsystem.common.dto.auth.RegistrationChallengeResponse> onChallengeChanged) implements ViewInput {
        public RegistrationVerification(com.chatsystem.common.dto.auth.RegistrationChallengeResponse challenge,
                Consumer<com.chatsystem.common.dto.auth.VerifyRegistrationResponse> onVerified, Runnable changeEmail, Runnable cancel) {
            this(challenge, onVerified, changeEmail, cancel, ignored -> {});
        }
        @Override public String toString() { return "RegistrationVerification[redacted]"; }
    }

    public enum VerifyEmail implements ViewInput {
        SIGN_UP, ADMIN_CREATED_ACCOUNT, CHANGE_EMAIL
    }

    public enum E2eeKeySetup implements ViewInput {
        SET_UP, RECOVER
    }
}
