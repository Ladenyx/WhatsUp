package com.chatsystem.user.control;

import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.desktop.mock.model.MockMessage;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.dto.messaging.MessageReactionDto;
import java.time.Instant;
import java.util.List;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.SVGPath;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

/** The reusable history row, with incoming, outgoing and selection variants. */
public final class ChatMessageRow extends HBox {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(MockData.DISPLAY_ZONE);
    private static final PseudoClass MENU_OPEN = PseudoClass.getPseudoClass("menu-open");
    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");

    public record Message(String id, String text, Instant sentAt, MessageDeliveryState state) {}
    private final Message message;
    private final boolean outgoing;
    private final Label metadata;
    private final HBox metaRow;
    private final CheckBox selectionBox;
    private final Consumer<Boolean> onToggleSelect;
    private boolean updatingSelection;

    public ChatMessageRow(MockMessage message, String sender, boolean outgoing) {
        this(message, sender, outgoing, null);
    }

    public ChatMessageRow(MockMessage message, String sender, boolean outgoing, Consumer<Button> onMoreAction) {
        this(message, sender, outgoing, onMoreAction, false, false, null);
    }

    public ChatMessageRow(MockMessage message, String sender, boolean outgoing,
                          Consumer<Button> onMoreAction,
                          boolean selectionMode, boolean selected,
                          Consumer<Boolean> onToggleSelect) {
        this(new Message(message.id(), message.text(), message.sentAt(), MessageDeliveryState.valueOf(message.state().name())),
                sender, outgoing, onMoreAction, selectionMode, selected, onToggleSelect);
    }

    public ChatMessageRow(Message message, String sender, boolean outgoing, Consumer<Button> onMoreAction,
                          boolean selectionMode, boolean selected, Consumer<Boolean> onToggleSelect) {
        this(message, sender, outgoing, onMoreAction, selectionMode, selected, onToggleSelect, List.of(), null);
    }

    public ChatMessageRow(Message message, String sender, boolean outgoing, Consumer<Button> onMoreAction,
                          boolean selectionMode, boolean selected, Consumer<Boolean> onToggleSelect,
                          List<MessageReactionDto> reactions, Consumer<String> onSelectReaction) {
        this(message, sender, outgoing, onMoreAction, selectionMode, selected, onToggleSelect,
                reactions, onSelectReaction, null);
    }

    public ChatMessageRow(Message message, String sender, boolean outgoing, Consumer<Button> onMoreAction,
                          boolean selectionMode, boolean selected, Consumer<Boolean> onToggleSelect,
                          List<MessageReactionDto> reactions, Consumer<String> onSelectReaction,
                          Consumer<Button> onReactAction) {
        this.message = message;
        this.outgoing = outgoing;
        this.onToggleSelect = onToggleSelect;
        setMinWidth(0);
        setSpacing(8);
        setAlignment(Pos.CENTER_LEFT);
        getStyleClass().addAll("chat-message-row", outgoing ? "is-outgoing" : "is-incoming");
        boolean recalled = message.state() == MessageDeliveryState.RECALLED;
        VBox content = new VBox(4);
        content.setMinWidth(0);
        content.maxWidthProperty().bind(widthProperty().multiply(0.80));
        content.setAlignment(outgoing ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT);

        if (!outgoing && !recalled) {
            Label author = new Label(sender);
            author.getStyleClass().addAll("chat-caption", "chat-message-author");
            content.getChildren().add(author);
        }
        Label bubble = new Label(recalled ? "Tin nhắn đã được thu hồi"
                : message.text());
        bubble.setWrapText(true);
        bubble.setMinWidth(0);
        bubble.setMinHeight(Region.USE_PREF_SIZE);
        bubble.maxWidthProperty().bind(widthProperty().multiply(0.66));
        bubble.getStyleClass().add("chat-bubble");
        bubble.getStyleClass().add(recalled ? "chat-bubble-unavailable"
                : outgoing ? "chat-bubble-outgoing" : "chat-bubble-incoming");

        Node messageContent = bubble;
        if (!selectionMode && onMoreAction != null) {
            Button moreButton = new Button();
            moreButton.getStyleClass().add("chat-message-more");
            moreButton.setGraphic(FontIcon.of(Feather.MORE_VERTICAL, 15));
            moreButton.setMinWidth(Region.USE_PREF_SIZE);
            moreButton.setAccessibleText("Thao tác tin nhắn");
            moreButton.setTooltip(new Tooltip("Thao tác tin nhắn"));
            moreButton.setOnAction(event -> onMoreAction.accept(moreButton));

            HBox bubbleWithMore;
            if (!recalled && onReactAction != null) {
                Button reactButton = new Button();
                reactButton.getStyleClass().addAll("chat-message-more", "chat-message-react");
                reactButton.setGraphic(FontIcon.of(Feather.SMILE, 15));
                reactButton.setMinWidth(Region.USE_PREF_SIZE);
                reactButton.setAccessibleText("Thả cảm xúc");
                reactButton.setTooltip(new Tooltip("Thả cảm xúc"));
                reactButton.setOnAction(event -> onReactAction.accept(reactButton));
                bubbleWithMore = outgoing
                        ? new HBox(4, moreButton, reactButton, bubble)
                        : new HBox(4, bubble, reactButton, moreButton);
            } else {
                bubbleWithMore = outgoing ? new HBox(8, moreButton, bubble) : new HBox(8, bubble, moreButton);
            }
            bubbleWithMore.setAlignment(outgoing ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT);
            bubbleWithMore.setMinWidth(0);
            messageContent = bubbleWithMore;
        }
        if (outgoing) {
            content.getChildren().add(messageContent);
        } else {
            Label avatar = new Label(ConversationAvatar.initials(sender));
            avatar.getStyleClass().add("chat-message-avatar");
            avatar.setMinWidth(Region.USE_PREF_SIZE);
            avatar.setAccessibleText(sender);
            HBox incomingRow = new HBox(8, avatar, messageContent);
            incomingRow.setAlignment(Pos.BOTTOM_LEFT);
            incomingRow.setMinWidth(0);
            content.getChildren().add(incomingRow);
        }
        if (!recalled && !reactions.isEmpty()) {
            var bar = new FlowPane(4, 3);
            bar.setAlignment(outgoing ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT);
            bar.getStyleClass().add("chat-reaction-bar");
            for (var reaction : reactions) {
                Node icon = reactionGraphic(reaction.emoji(), 13);
                Label count = new Label(Integer.toString(reaction.count()));
                count.getStyleClass().add("chat-reaction-count");
                HBox chipBody = new HBox(4, icon, count);
                chipBody.setAlignment(Pos.CENTER);
                Button chip = new Button();
                chip.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
                chip.setGraphic(chipBody);
                chip.setFocusTraversable(false);
                chip.setAccessibleText(reaction.emoji() + " " + reaction.count());
                chip.getStyleClass().add("chat-reaction-chip");
                if (reaction.reactedByMe()) chip.getStyleClass().add("is-reacted");
                chip.setDisable(selectionMode || onSelectReaction == null);
                chip.setOnAction(event -> onSelectReaction.accept(reaction.emoji()));
                bar.getChildren().add(chip);
            }
            VBox.setMargin(bar, new Insets(-2, 0, 0, 0));
            content.getChildren().add(bar);
        }
        String status = outgoing && !recalled ? " · " + deliveryLabel(message.state()) : "";
        metadata = new Label(TIME.format(message.sentAt()) + status);
        metadata.setWrapText(true);
        metadata.getStyleClass().addAll("chat-caption", "chat-message-meta");
        if (outgoing && message.state() == MessageDeliveryState.READ) {
            metadata.getStyleClass().add("chat-receipt-read");
        }
        metaRow = new HBox(8, metadata);
        metaRow.setAlignment(outgoing ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT);
        content.getChildren().add(metaRow);

        if (selectionMode && onToggleSelect != null) {
            CheckBox checkBox = new CheckBox();
            checkBox.setId("select-" + message.id());
            checkBox.getStyleClass().add("chat-message-checkbox");
            checkBox.setMinWidth(Region.USE_PREF_SIZE);
            checkBox.setAccessibleText("Chọn tin nhắn");
            checkBox.setSelected(selected);
            this.selectionBox = checkBox;
            getStyleClass().add("is-selectable");
            pseudoClassStateChanged(SELECTED, selected);

            checkBox.setOnAction(event -> {
                if (updatingSelection) {
                    return;
                }
                boolean nowSelected = checkBox.isSelected();
                pseudoClassStateChanged(SELECTED, nowSelected);
                onToggleSelect.accept(nowSelected);
            });
            setOnMouseClicked(event -> {
                if (event.getButton() == MouseButton.PRIMARY && !isInsideNode(event.getTarget(), checkBox)) {
                    checkBox.fire();
                    event.consume();
                }
            });
            getChildren().add(checkBox);
        } else {
            this.selectionBox = null;
            if (selectionMode && !outgoing) {
                Region checkboxPlaceholder = new Region();
                checkboxPlaceholder.setMinWidth(20);
                checkboxPlaceholder.setPrefWidth(20);
                checkboxPlaceholder.setMaxWidth(20);
                getChildren().add(checkboxPlaceholder);
            }
        }

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        if (outgoing) {
            getChildren().add(spacer);
            getChildren().add(content);
        } else {
            getChildren().add(content);
            getChildren().add(spacer);
        }
    }

    public String messageId() {
        return message.id();
    }

    public boolean isOutgoing() {
        return outgoing;
    }

    public void setMenuOpen(boolean open) {
        pseudoClassStateChanged(MENU_OPEN, open);
    }

    public void setRetryAction(Runnable onRetry) {
        metaRow.getChildren().setAll(metadata);
        if (onRetry == null) {
            return;
        }
        Button retry = new Button("Gửi lại");
        retry.setAccessibleText("Gửi lại tin nhắn");
        retry.getStyleClass().addAll("chat-outline", "chat-retry-btn");
        retry.setOnAction(event -> onRetry.run());
        metaRow.getChildren().add(retry);
    }

    public void setSelected(boolean selected) {
        if (selectionBox == null) {
            return;
        }
        updatingSelection = true;
        try {
            selectionBox.setSelected(selected);
            pseudoClassStateChanged(SELECTED, selected);
        } finally {
            updatingSelection = false;
        }
    }

    private static boolean isInsideNode(Object target, Node ancestor) {
        if (!(target instanceof Node current)) {
            return false;
        }
        while (current != null) {
            if (current == ancestor) {
                return true;
            }
            current = current.getParent();
        }
        return false;
    }

    /** Renders a reaction emoji glyph, keeping hearts vibrant red across platforms. */
    public static Node reactionGraphic(String emoji, double size) {
        if ("❤️".equals(emoji)) {
            SVGPath shape = new SVGPath();
            shape.setContent("M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3"
                    + "c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5"
                    + "c0 3.78-3.4 6.86-8.55 11.54L12 21.35z");
            Region heart = new Region();
            heart.setShape(shape);
            double height = Math.round(size * 0.92);
            heart.setMinSize(size, height);
            heart.setPrefSize(size, height);
            heart.setMaxSize(size, height);
            heart.setMouseTransparent(true);
            heart.getStyleClass().add("chat-reaction-heart-shape");
            return heart;
        }
        Label icon = new Label(emoji);
        icon.getStyleClass().add("chat-reaction-emoji");
        return icon;
    }

    private static String deliveryLabel(MessageDeliveryState state) {
        return switch (state) {
            case PENDING -> "Đang chờ";
            case FAILED -> "Đang chờ / Thử lại";
            case STORED -> "Đã lưu";
            case DELIVERED -> "Đã nhận";
            case READ -> "Đã xem";
            case RECALLED -> "";
        };
    }
}
