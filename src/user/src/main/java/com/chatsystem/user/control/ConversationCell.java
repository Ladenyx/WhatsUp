package com.chatsystem.user.control;

import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.common.dto.messaging.ConversationSummaryDto;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.desktop.mock.model.MockConversation;
import com.chatsystem.desktop.mock.model.MockMessage;
import com.chatsystem.user.messaging.ConversationCatalog;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import javafx.animation.Timeline;
import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.OverrunStyle;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/** Reusable Conversation item with Avatar, Presence and Badge states. */
public final class ConversationCell<T> extends ListCell<T> {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(MockData.DISPLAY_ZONE);

    public record Item(String title, String preview, Instant time, int unread, boolean encrypted, boolean online, String status) {}
    private final Function<T, Item> presentation;
    private final ConversationAvatar avatar = new ConversationAvatar();
    private final Label name = new Label();
    private final Label preview = new Label();
    private final Label time = new Label();
    private final Label unread = new Label();
    private final HBox row;
    private final Predicate<T> isTyping;
    private final HBox typingPill = new HBox(3);
    private final Timeline pulse = TypingIndicatorRow.addTypingDots(typingPill, 2.2);

    public ConversationCell(ConversationCatalog catalog) {
        this(value -> {
            MockConversation chat = (MockConversation) value;
            var messages = catalog.messagesFor(chat.id());
            MockMessage last = messages.isEmpty() ? null : messages.getLast();
            return new Item(chat.title(), last == null ? "Chưa có tin nhắn" : last.state() == MockMessage.State.RECALLED
                    ? "Tin nhắn đã thu hồi" : last.text(), last == null ? null : last.sentAt(), chat.unreadCount(),
                    chat.encrypted(), catalog.isOnline(chat), catalog.statusText(chat));
        }, ignored -> false);
    }

    public static ConversationCell<ConversationSummaryDto> live() {
        return live(id -> false);
    }

    public static ConversationCell<ConversationSummaryDto> live(Predicate<UUID> isTyping) {
        return new ConversationCell<>(chat -> new Item(chat.title(),
                chat.lastMessagePreview() == null ? (chat.lastMessageAt() == null ? "Chưa có tin nhắn" : "Tin nhắn mã hóa") : chat.lastMessagePreview(),
                chat.lastMessageAt(), chat.unreadCount(), chat.encrypted(), chat.peerPresence() == PresenceStatus.ONLINE,
                chat.encrypted() ? chat.memberCount() + " thành viên · Mã hóa đầu cuối"
                        : chat.peerPresence() == PresenceStatus.ONLINE ? "Đang hoạt động" : "Ngoại tuyến"),
                chat -> isTyping.test(chat.id()));
    }

    private ConversationCell(Function<T, Item> presentation, Predicate<T> isTyping) {
        this.isTyping = isTyping;
        this.presentation = presentation;
        getStyleClass().add("conversation-cell");
        setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        // Let the viewport size the cell so a long preview never creates a horizontal scrollbar.
        setPrefWidth(0);

        name.getStyleClass().add("chat-row-name");
        name.setTextOverrun(OverrunStyle.ELLIPSIS);
        preview.getStyleClass().add("chat-caption");
        preview.setTextOverrun(OverrunStyle.ELLIPSIS);
        preview.setMinWidth(0);
        preview.visibleProperty().bind(typingPill.visibleProperty().not());
        typingPill.getStyleClass().add("chat-sidebar-typing-pill");
        typingPill.setAlignment(Pos.CENTER);
        typingPill.setMaxSize(USE_PREF_SIZE, USE_PREF_SIZE);
        typingPill.setMouseTransparent(true);
        typingPill.setVisible(false);
        typingPill.managedProperty().bind(typingPill.visibleProperty());
        sceneProperty().addListener(obs -> updatePulse());
        visibleProperty().addListener(obs -> updatePulse());
        var previewLine = new StackPane(preview, typingPill);
        previewLine.getStyleClass().add("chat-preview-line");
        previewLine.setAlignment(Pos.CENTER_LEFT);
        VBox text = new VBox(2, name, previewLine);
        text.setMinWidth(0);
        text.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(text, Priority.ALWAYS);

        time.getStyleClass().add("chat-time");
        unread.getStyleClass().add("chat-unread");
        VBox metadata = new VBox(4, time, unread);
        metadata.setAlignment(Pos.CENTER_RIGHT);
        metadata.setMinWidth(40);

        row = new HBox(12, avatar, text, metadata);
        row.setMinWidth(0);
        row.prefWidthProperty().bind(Bindings.createDoubleBinding(
                () -> Math.max(0, getWidth() - snappedLeftInset() - snappedRightInset()),
                widthProperty(), paddingProperty()));
        row.setAlignment(Pos.CENTER_LEFT);
        unread.managedProperty().bind(unread.visibleProperty());
    }

    private void updatePulse() {
        if (typingPill.isVisible() && isVisible() && getScene() != null) pulse.play();
        else pulse.stop();
    }

    @Override
    protected void updateItem(T value, boolean empty) {
        super.updateItem(value, empty);
        typingPill.setVisible(!empty && value != null && isTyping.test(value));
        updatePulse();
        if (empty || value == null) { setGraphic(null); setAccessibleText(null); return; }
        Item chat = presentation.apply(value);
        avatar.show(chat.title(), chat.encrypted(), chat.online());
        name.setText(chat.title());
        name.getStyleClass().setAll("label", "chat-row-name");
        if (chat.unread() > 0) name.getStyleClass().add("chat-row-unread");
        preview.setText(chat.preview().replaceAll("\\s+", " "));
        time.setText(chat.time() == null ? "" : TIME.format(chat.time()));
        unread.setText(Integer.toString(chat.unread()));
        unread.setVisible(chat.unread() > 0);
        setAccessibleText(chat.title() + ", " + chat.status());
        setGraphic(row);
    }
}
