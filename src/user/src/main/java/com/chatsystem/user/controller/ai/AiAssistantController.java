package com.chatsystem.user.controller.ai;

import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.navigation.UserViewInputs;
import com.chatsystem.user.UserApplication;
import com.chatsystem.desktop.async.LoadFailure;
import com.chatsystem.common.dto.ai.AiAssistResponse;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.layout.HBox;
import java.util.List;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

public final class AiAssistantController implements ViewController {
    private static final PseudoClass REFINE = PseudoClass.getPseudoClass("refine");
    private static final List<String> REPLY_EXAMPLES = List.of(
            "Mình đã hiểu rồi, cảm ơn bạn nhé.",
            "Mình sẽ xem lại và phản hồi bạn sớm.",
            "Cảm ơn bạn đã cập nhật. Mình sẽ kiểm tra phần này nhé.");

    @FXML private Label heading;
    @FXML private VBox suggestions;
    @FXML private Label privacy;

    private ViewNavigator navigator;
    private CompletableFuture<AiAssistResponse> pending;
    private long generation;
    private boolean active;

    @Override
    public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        this.navigator = navigator;
        active = true;
        if (!(input instanceof UserViewInputs.AiAssistant preview)) {
            heading.setText(view.title());
            return;
        }

        String draft = preview.draft().strip();
        boolean refine = preview.mode() == UserViewInputs.AiMode.REFINE && !draft.isEmpty();
        heading.setText(refine ? "Viết lại bản nháp" : "Gợi ý trả lời");

        privacy.setVisible(preview.load() != null);
        privacy.setManaged(preview.load() != null);
        suggestions.pseudoClassStateChanged(REFINE, refine);
        if (preview.load() != null) { load(preview); return; }
        if (UserApplication.isLiveMode()) {
            showFailure(new IllegalStateException("Mở trợ lý AI từ hội thoại đang chọn."), preview);
            return;
        }
        showOptions(refine ? draftExamples(draft) : REPLY_EXAMPLES, preview);
    }

    @Override
    public void onLeave() {
        active = false;
        generation++;
        if (pending != null) pending.cancel(true);
        navigator = null;
    }

    private void load(UserViewInputs.AiAssistant input) {
        if (!input.isCurrent().getAsBoolean()) { close(); return; }
        long expected = ++generation;
        var spinner = new ProgressIndicator(); spinner.setPrefSize(18, 18);
        var loading = new Label("Đang tạo gợi ý..."); loading.getStyleClass().add("chat-caption");
        suggestions.getChildren().setAll(new HBox(8, spinner, loading));
        try { pending = input.load().get(); }
        catch (RuntimeException failure) { showFailure(failure, input); return; }
        pending.whenComplete((response, error) -> Platform.runLater(() -> {
            if (!active || expected != generation) return;
            if (!input.isCurrent().getAsBoolean()) { close(); return; }
            if (error != null) { showFailure(error, input); return; }
            if (!response.mode().name().equals(input.mode().name())) {
                showFailure(new IllegalStateException("Kết quả AI không đúng chế độ yêu cầu."), input);
                return;
            }
            showOptions(response.suggestions(), input);
        }));
    }

    private void showFailure(Throwable error, UserViewInputs.AiAssistant input) {
        var cause = error;
        while (cause.getCause() != null && (cause instanceof java.util.concurrent.CompletionException
                || cause instanceof java.util.concurrent.ExecutionException)) cause = cause.getCause();
        var message = new Label(cause instanceof java.util.concurrent.TimeoutException
                ? "AI phản hồi quá chậm. Bạn vẫn có thể soạn tin thủ công."
                : LoadFailure.fromThrowable(error).message());
        message.setId("aiError"); message.setWrapText(true);
        message.getStyleClass().addAll("chat-caption", "chat-selection-warning");
        suggestions.getChildren().setAll(message);
        if (input.load() != null) {
            var retry = new Button("Thử lại"); retry.setId("aiRetry"); retry.getStyleClass().add("chat-outline");
            retry.setOnAction(event -> load(input)); suggestions.getChildren().add(retry);
        }
    }

    private void showOptions(List<String> examples, UserViewInputs.AiAssistant preview) {
        var options = examples.stream()
                .map(example -> option(example, preview))
                .toList();
        suggestions.getChildren().setAll(options.stream().map(AiAssistantController::optionRow).toList());
        Platform.runLater(() -> { if (active && preview.isCurrent().getAsBoolean()) options.getFirst().requestFocus(); });
    }

    private static List<String> draftExamples(String draft) {
        int first = draft.codePointAt(0);
        String sentence = Character.toString(Character.toUpperCase(first))
                + draft.substring(Character.charCount(first));
        return List.of(sentence, "Chào bạn,\n" + sentence, sentence + "\nCảm ơn bạn nhé.");
    }

    private Button option(String example, UserViewInputs.AiAssistant preview) {
        var option = new Button(example);
        option.getStyleClass().add("chat-ai-option");
        option.setAccessibleText("Dùng gợi ý " + example);
        option.setWrapText(true);
        option.setMaxWidth(Double.MAX_VALUE);
        option.setOnAction(event -> {
            boolean current = active && preview.isCurrent().getAsBoolean();
            close();
            if (current) preview.useSuggestion().accept(example);
        });
        return option;
    }

    private static StackPane optionRow(Button option) {
        var insert = new FontIcon(Feather.CORNER_DOWN_LEFT);
        insert.setIconSize(16);
        insert.setMouseTransparent(true);
        insert.getStyleClass().add("chat-ai-insert");
        StackPane.setAlignment(insert, Pos.CENTER_RIGHT);
        StackPane.setMargin(insert, new Insets(0, 12, 0, 0));
        var row = new StackPane(option, insert);
        row.getStyleClass().add("chat-ai-option-row");
        return row;
    }

    @FXML
    private void close() {
        if (navigator != null) navigator.closePopover();
    }
}
