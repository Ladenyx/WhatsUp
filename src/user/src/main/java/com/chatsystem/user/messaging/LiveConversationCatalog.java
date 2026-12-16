package com.chatsystem.user.messaging;

import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.dto.messaging.ConversationSummaryDto;
import com.chatsystem.common.dto.messaging.MessageDto;
import com.chatsystem.desktop.mock.model.MockConversation;
import com.chatsystem.desktop.mock.model.MockMessage;
import com.chatsystem.desktop.mock.model.MockUser;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Live adapter exposing decrypted local messages and conversation summaries from {@code DirectChatWorkspace}
 * to {@code HttpSpamReportService} and {@code SpamReportController} without mocking IDs or fetching history.
 */
public final class LiveConversationCatalog implements ConversationCatalog {
    private final Supplier<UUID> currentUserIdSupplier;
    private final Supplier<String> currentUserFullNameSupplier;
    private final Supplier<Collection<ConversationSummaryDto>> conversationsSupplier;
    private final Supplier<UUID> activeConversationIdSupplier;
    private final Supplier<Collection<MessageDto>> activeMessagesSupplier;
    private final Function<MessageDto, Optional<String>> readableTextResolver;
    private final Function<UUID, String> senderDisplayNameResolver;

    public LiveConversationCatalog(
            Supplier<UUID> currentUserIdSupplier,
            Supplier<String> currentUserFullNameSupplier,
            Supplier<Collection<ConversationSummaryDto>> conversationsSupplier,
            Supplier<UUID> activeConversationIdSupplier,
            Supplier<Collection<MessageDto>> activeMessagesSupplier,
            Function<MessageDto, Optional<String>> readableTextResolver,
            Function<UUID, String> senderDisplayNameResolver) {
        this.currentUserIdSupplier = Objects.requireNonNull(currentUserIdSupplier, "currentUserIdSupplier");
        this.currentUserFullNameSupplier = Objects.requireNonNull(currentUserFullNameSupplier, "currentUserFullNameSupplier");
        this.conversationsSupplier = Objects.requireNonNull(conversationsSupplier, "conversationsSupplier");
        this.activeConversationIdSupplier = Objects.requireNonNull(activeConversationIdSupplier, "activeConversationIdSupplier");
        this.activeMessagesSupplier = Objects.requireNonNull(activeMessagesSupplier, "activeMessagesSupplier");
        this.readableTextResolver = Objects.requireNonNull(readableTextResolver, "readableTextResolver");
        this.senderDisplayNameResolver = Objects.requireNonNull(senderDisplayNameResolver, "senderDisplayNameResolver");
    }

    @Override
    public List<MockConversation> conversations() {
        Collection<ConversationSummaryDto> summaries = conversationsSupplier.get();
        if (summaries == null || summaries.isEmpty()) {
            return List.of();
        }
        return summaries.stream()
                .filter(Objects::nonNull)
                .map(summary -> new MockConversation(
                        summary.id().toString(),
                        summary.title(),
                        summary.type() == ConversationType.GROUP
                                ? MockConversation.Kind.GROUP
                                : MockConversation.Kind.DIRECT,
                        summary.peerUserId() == null ? List.of() : List.of(summary.peerUserId().toString()),
                        summary.unreadCount()))
                .toList();
    }

    @Override
    public List<MockMessage> messagesFor(String conversationId) {
        UUID activeId = activeConversationIdSupplier.get();
        if (conversationId == null || activeId == null || !conversationId.equals(activeId.toString())) {
            return List.of();
        }
        Collection<MessageDto> activeMessages = activeMessagesSupplier.get();
        if (activeMessages == null || activeMessages.isEmpty()) {
            return List.of();
        }
        return activeMessages.stream()
                .filter(m -> m != null && m.conversationId() != null
                        && conversationId.equals(m.conversationId().toString())
                        && m.senderUserId() != null
                        && m.state() != MessageDeliveryState.RECALLED
                        && m.recalledAt() == null)
                .flatMap(m -> readableTextResolver.apply(m)
                        .filter(text -> !text.isEmpty())
                        .map(text -> new MockMessage(
                                m.id().toString(),
                                m.conversationId().toString(),
                                m.senderUserId().toString(),
                                text,
                                m.createdAt(),
                                MockMessage.State.valueOf(m.state().name())))
                        .stream())
                .toList();
    }

    @Override
    public MockUser user(String id) {
        String resolvedName = null;
        if (id != null && !id.isBlank()) {
            if (id.equals(currentUserId())) {
                resolvedName = currentUserFullNameSupplier.get();
            }
            if (resolvedName == null || resolvedName.isBlank()) {
                try {
                    resolvedName = senderDisplayNameResolver.apply(UUID.fromString(id));
                } catch (IllegalArgumentException ignored) {
                    resolvedName = null;
                }
            }
        }
        String displayName = (resolvedName == null || resolvedName.isBlank()) ? "Thành viên" : resolvedName;
        String safeId = id == null ? "" : id;
        return new MockUser(safeId, safeId, displayName, "", "", Optional.empty(),
                MockUser.Gender.UNSPECIFIED, MockUser.Role.USER, MockUser.Status.ACTIVE,
                MockUser.Presence.OFFLINE, Instant.EPOCH, Optional.empty());
    }

    @Override
    public String currentUserId() {
        UUID current = currentUserIdSupplier.get();
        return current == null ? "" : current.toString();
    }
}
