package com.chatsystem.user.control;

import java.util.List;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.util.Duration;

/** One incoming bubble shared by everyone typing in the open conversation. */
public final class TypingIndicatorRow extends HBox {
    private final HBox avatars = new HBox();
    private final Label author = new Label();
    private final Timeline pulse;
    private List<String> names = List.of();

    public TypingIndicatorRow() {
        getStyleClass().addAll("chat-message-row", "is-incoming", "chat-typing-row");
        setAccessibleRole(AccessibleRole.TEXT);
        setMouseTransparent(true);
        avatars.getStyleClass().add("chat-typing-avatars");
        author.getStyleClass().addAll("chat-caption", "chat-message-author");
        author.setMinWidth(0);
        var bubble = new HBox(5);
        bubble.getStyleClass().addAll("chat-bubble", "chat-bubble-incoming", "chat-typing-bubble");
        bubble.setAlignment(Pos.CENTER);
        bubble.setMaxWidth(USE_PREF_SIZE);
        pulse = addTypingDots(bubble, 3);
        var content = new VBox(4, author, bubble);
        content.setMinWidth(0);
        setAlignment(Pos.BOTTOM_LEFT);
        getChildren().addAll(avatars, content);
    }

    static Timeline addTypingDots(HBox container, double radius) {
        var pulse = new Timeline();
        for (int i = 0; i < 3; i++) {
            var dot = new Circle(radius);
            dot.getStyleClass().add("chat-typing-dot");
            container.getChildren().add(dot);
            int delay = i * 180;
            pulse.getKeyFrames().addAll(
                    new KeyFrame(Duration.millis(delay), new KeyValue(dot.opacityProperty(), 0.45)),
                    new KeyFrame(Duration.millis(delay + 180), new KeyValue(dot.opacityProperty(), 1)),
                    new KeyFrame(Duration.millis(delay + 360), new KeyValue(dot.opacityProperty(), 0.45)));
        }
        pulse.getKeyFrames().add(new KeyFrame(Duration.millis(1080)));
        pulse.setCycleCount(Timeline.INDEFINITE);
        return pulse;
    }

    public void showTypists(List<String> people, boolean group) {
        if (names.equals(people) && author.isVisible() == group) return;
        names = List.copyOf(people);
        String caption = String.join(", ", names.stream().limit(2).toList());
        if (names.size() > 2) caption += " +" + (names.size() - 2);
        setAccessibleText("Đang nhập: " + caption);
        author.setText(group ? caption : "");
        author.setVisible(group);
        author.setManaged(group);
        avatars.getChildren().clear();
        names.stream().limit(group ? 3 : 1).forEach(name -> {
            var avatar = new Label(ConversationAvatar.initials(name));
            avatar.getStyleClass().add("chat-message-avatar");
            avatars.getChildren().add(avatar);
        });
    }

    public void start() { pulse.play(); }
    public void stop() { pulse.stop(); }
}
