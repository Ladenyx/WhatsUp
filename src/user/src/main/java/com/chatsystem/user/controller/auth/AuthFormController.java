package com.chatsystem.user.controller.auth;

import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewNavigator;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

/** Shared presentation helpers for the authentication screens. */
abstract class AuthFormController implements ViewController {
    ViewNavigator navigator;

    @Override
    public final void onEnter(ViewNavigator navigator, View view) {
        this.navigator = navigator;
        enter();
    }

    abstract void enter();

    final void go(View view) {
        navigator.reset(view);
    }

    static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    static void showMessage(Label label, String message) {
        label.setText(message);
        show(label, !message.isBlank());
    }

    static void updateProgress(Label counter, HBox progressBar, int currentStep, int totalSteps) {
        counter.setText("Bước " + currentStep + " / " + totalSteps);
        var segments = progressBar.getChildren();
        for (int i = 0; i < segments.size(); i++) {
            var classes = segments.get(i).getStyleClass();
            if (i < currentStep) {
                if (!classes.contains("active")) {
                    classes.add("active");
                }
            } else {
                classes.remove("active");
            }
        }
    }

    static long secondsUntil(java.time.Instant deadline) {
        return deadline == null ? 0 : Math.max(0, (long) Math.ceil(java.time.Duration.between(java.time.Instant.now(), deadline).toMillis() / 1000.0));
    }

    static java.time.Instant retryAt(com.chatsystem.desktop.async.LoadFailure failure) {
        if (failure.cause() instanceof com.chatsystem.desktop.client.ApiClientException error) {
            return error.retryAfter().map(wait -> java.time.Instant.now().plus(wait)).orElse(null);
        }
        return null;
    }

    static void passwordRules(String password, Label length, Label upper, Label lower, Label digit, Label symbol) {
        rule(length, "8–128 ký tự", password.length() >= 8 && password.length() <= 128);
        rule(upper, "Có chữ hoa", com.chatsystem.common.domain.AccountInputErrors.upper(password));
        rule(lower, "Có chữ thường", com.chatsystem.common.domain.AccountInputErrors.lower(password));
        rule(digit, "Có chữ số", com.chatsystem.common.domain.AccountInputErrors.digit(password));
        rule(symbol, "Có ký tự đặc biệt", com.chatsystem.common.domain.AccountInputErrors.symbol(password));
    }

    private static void rule(Label label, String text, boolean met) {
        label.setGraphic(null);
        label.setText((met ? "✓ " : "○ ") + text);
        label.setAccessibleText(text + (met ? ": đã đạt" : ": chưa đạt"));
        label.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("met"), met);
    }

    static void bridge(PasswordField password, TextField visible, Button toggle) {
        Node hiddenIcon = toggle.getGraphic();
        FontIcon shownIcon = new FontIcon(Feather.EYE);
        shownIcon.setIconSize(16);
        shownIcon.setMouseTransparent(true);
        visible.textProperty().bindBidirectional(password.textProperty());
        toggle.setOnAction(event -> {
            boolean reveal = !visible.isVisible();
            show(password, !reveal);
            show(visible, reveal);
            toggle.setGraphic(reveal ? shownIcon : hiddenIcon);
            toggle.setText(reveal ? "Ẩn" : "Hiện");
            toggle.setAccessibleText(reveal ? "Ẩn mật khẩu" : "Hiện mật khẩu");
        });
    }
}
