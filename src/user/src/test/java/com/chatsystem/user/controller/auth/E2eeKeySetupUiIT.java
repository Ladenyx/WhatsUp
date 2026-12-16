package com.chatsystem.user.controller.auth;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.dto.e2ee.E2eeModels.BackupStatus;
import com.chatsystem.common.dto.e2ee.E2eeModels.Replaced;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.desktop.theme.ThemeManager.Mode;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.navigation.UserViewInputs.E2eeKeySetup;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.CheckBox;
import javafx.scene.control.TextField;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Run separately from UserApplicationTest, which shuts down the JavaFX toolkit. */
@EnabledIfSystemProperty(named = "chatsystem.uiTests", matches = "true")
class E2eeKeySetupUiIT {
    @BeforeAll
    static void startJavaFx() throws Exception {
        var ready = new CompletableFuture<Void>();
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            ready.complete(null);
        });
        ready.get(10, TimeUnit.SECONDS);
    }

    @AfterAll
    static void stopJavaFx() {
        Platform.exit();
    }

    @Test
    void replacementTimeUsesVietnamDateAcrossMidnight() {
        var old = new Replaced(1, Instant.parse("2026-12-16T18:30:00Z"));
        var status = new BackupStatus(null, List.of(old), true, List.of());
        assertTrue(KeySetupController.describe(status).contains("17/12/2026 01:30"));
    }

    @Test
    void chooserOpensBothModesAndSkipOrCancelPreservesThePreviousPage() throws Exception {
        try (var window = openWindow(1024, 640)) {
            onFx(() -> {
                var navigator = window.navigator();
                var root = navigator.getRoot();
                navigator.navigate(UserViews.CONTACTS);
                var host = assertInstanceOf(StackPane.class, node(root, "viewHost"));
                Node contactsPage = host.getChildren().getFirst();

                navigator.navigate(UserViews.E2EE_KEY_SETUP);
                assertShowing(root, "choices");
                button(root, "keyCreate").fire();
                assertShowing(root, "codeForm");
                assertShowing(root, "confirmationGroup");
                button(root, "keyCancel").fire();
                assertEquals(UserViews.CONTACTS, navigator.currentViewProperty().get());
                assertSame(contactsPage, host.getChildren().getFirst());

                navigator.navigate(UserViews.E2EE_KEY_SETUP);
                button(root, "keyRestore").fire();
                assertShowing(root, "codeForm");
                assertFalse(node(root, "confirmationGroup").isVisible());
                assertFalse(node(root, "confirmationGroup").isManaged());
                button(root, "keyCancel").fire();
                assertEquals(UserViews.CONTACTS, navigator.currentViewProperty().get());

                navigator.navigate(UserViews.E2EE_KEY_SETUP);
                button(root, "keySkip").fire();
                assertEquals(UserViews.CONTACTS, navigator.currentViewProperty().get());
                assertTrue(navigator.canGoBackProperty().get());
                return null;
            });
        }
    }

    @Test
    void setupGeneratesReadOnly128BitsAndRequiresConfirmation() throws Exception {
        try (var window = openWindow(1280, 720)) {
            onFx(() -> {
                var navigator = window.navigator();
                var root = navigator.getRoot();
                navigator.navigate(UserViews.E2EE_KEY_SETUP, E2eeKeySetup.SET_UP);
                var generated = assertInstanceOf(TextField.class, assertShowing(root, "generatedCode"));
                assertFalse(generated.isEditable());
                assertTrue(generated.getText().matches("[0-9A-F]{4}(-[0-9A-F]{4}){7}"));
                var submit = button(root, "keySubmit");
                assertTrue(submit.isDisabled());
                assertInstanceOf(CheckBox.class, assertShowing(root, "savedCode")).fire();
                assertFalse(submit.isDisabled());
                submit.fire();
                assertEquals("", generated.getText());
                assertTrue(notice(root).contains("Không lưu dữ liệu"));
                assertFinished(root, submit);
                button(root, "keyCancel").fire();
                navigator.navigate(UserViews.E2EE_KEY_SETUP, E2eeKeySetup.SET_UP);
                assertTrue(button(root, "keySubmit").isManaged());
                return null;
            });
        }
    }

    @Test
    void recoveryRejectsPinAcceptsPasteAndCancelFallsBackToConversations() throws Exception {
        try (var window = openWindow(1024, 640)) {
            onFx(() -> {
                var navigator = window.navigator();
                var root = navigator.getRoot();
                navigator.reset(UserViews.E2EE_KEY_SETUP, E2eeKeySetup.RECOVER);
                assertFalse(navigator.canGoBackProperty().get());
                assertFalse(node(root, "confirmationGroup").isManaged());
                var submit = button(root, "keySubmit");
                var code = field(root, "recoveryCode");
                code.setText("654321");
                assertTrue(submit.isDisabled());
                code.setText("z".repeat(32));
                assertTrue(submit.isDisabled());
                code.setText("abcd-0123-4567-89ab-cdef-0123-4567-89ab");
                assertFalse(submit.isDisabled());
                submit.fire();
                assertTrue(notice(root).contains("Không lưu dữ liệu"));
                assertEquals("", code.getText());
                assertFinished(root, submit);
                button(root, "keyCancel").fire();
                assertEquals(UserViews.CONVERSATIONS, navigator.currentViewProperty().get());
                return null;
            });
        }
    }

    @Test
    void navigatingAwayClearsGeneratedAndEnteredCodes() throws Exception {
        try (var window = openWindow(1024, 640)) {
            onFx(() -> {
                var navigator = window.navigator();
                var root = navigator.getRoot();
                navigator.navigate(UserViews.E2EE_KEY_SETUP, E2eeKeySetup.SET_UP);
                var generated = assertInstanceOf(TextField.class, node(root, "generatedCode"));
                assertTrue(navigator.goBack());
                assertEquals("", generated.getText());
                navigator.navigate(UserViews.E2EE_KEY_SETUP, E2eeKeySetup.RECOVER);
                var entered = field(root, "recoveryCode");
                entered.setText("a".repeat(32));
                navigator.navigate(UserViews.CONTACTS);
                assertEquals("", entered.getText());
                return null;
            });
        }
    }

    @Test
    void profileKeysTabOpensTheSharedSetupAndRecoveryForms() throws Exception {
        try (var window = openWindow(1024, 640)) {
            onFx(() -> {
                var navigator = window.navigator();
                for (String id : new String[]{"openKeys", "openKeySetupScreen"}) {
                    var profile = navigator.showModal(UserViews.PROFILE).getDialogPane();
                    var tabs = assertInstanceOf(javafx.scene.control.TabPane.class, profile.getContent());
                    tabs.getSelectionModel().select(2);
                    profile.applyCss();
                    profile.layout();
                    assertEquals("Chưa thiết lập", assertInstanceOf(Label.class, node(profile, "deviceStatusLabel")).getText());
                    button(profile, id).fire();
                    assertEquals(UserViews.E2EE_KEY_SETUP, navigator.currentViewProperty().get());
                    assertShowing(navigator.getRoot(), id.equals("openKeys") ? "generatedCode" : "recoveryCode");
                    button(navigator.getRoot(), "keyCancel").fire();
                }
                return null;
            });
        }
    }

    @Test
    void previewsLayOutInBothThemesAtDesktopAndCompactSizes() throws Exception {
        for (int width : new int[]{1280, 1024}) {
            int height = width == 1280 ? 720 : 640;
            try (var window = openWindow(width, height)) {
                for (Mode theme : Mode.values()) {
                    var navigator = window.navigator();
                    var root = navigator.getRoot();
                    String variant = width + "x" + height + "-" + (theme == Mode.LIGHT ? "light" : "dark");

                    onFx(() -> {
                        navigator.themes().setMode(theme);
                        navigator.navigate(UserViews.CONVERSATIONS);
                        navigator.navigate(UserViews.E2EE_KEY_SETUP);
                        assertLayout(root, "keyCreate", "keyRestore", "keySkip");
                        return null;
                    });
                    capture(window.stage(), "U-SCR-06-choose-" + variant);
                    onFx(() -> {
                        navigator.navigate(UserViews.E2EE_KEY_SETUP, E2eeKeySetup.SET_UP);
                        assertLayout(root, "generatedCode", "savedCode", "copyCodeButton", "keySubmit", "keyCancel");
                        return null;
                    });
                    capture(window.stage(), "U-SCR-06-setup-" + variant);
                    onFx(() -> {
                        navigator.navigate(UserViews.E2EE_KEY_SETUP, E2eeKeySetup.RECOVER);
                        assertLayout(root, "recoveryCode", "keySubmit", "keyCancel");
                        return null;
                    });
                    capture(window.stage(), "U-SCR-06-recovery-" + variant);
                }
            }
        }
    }

    private static void assertLayout(Parent root, String... ids) {
        root.applyCss();
        root.layout();
        node(root, "keySetupView");
        for (String id : ids) {
            var node = assertShowing(root, id);
            var bounds = node.localToScene(node.getBoundsInLocal());
            assertTrue(bounds.getWidth() > 0 && bounds.getHeight() > 0, "Empty layout for " + id);
            assertTrue(bounds.getMinX() >= -1 && bounds.getMaxX() <= root.getScene().getWidth() + 1,
                    () -> id + " is outside the horizontal viewport: " + bounds);
        }
    }

    private static void assertFinished(Parent root, Button submit) {
        assertTrue(submit.isDisabled());
        assertFalse(submit.isVisible());
        assertFalse(submit.isManaged());
        assertEquals("Quay lại", button(root, "keyCancel").getText());
    }

    private static String notice(Parent root) {
        return assertInstanceOf(Label.class, node(root, "notice")).getText();
    }

    private static Node assertShowing(Parent root, String id) {
        Node node = node(root, id);
        for (Node current = node; current != null; current = current.getParent()) {
            assertTrue(current.isVisible(), id + " must be showing");
        }
        return node;
    }

    private static Node node(Parent root, String id) {
        var node = root.lookup("#" + id);
        if (node == null) {
            // A newly attached ScrollPane needs its skin before its content is in the scene graph.
            root.applyCss();
            root.layout();
            node = root.lookup("#" + id);
        }
        assertNotNull(node, id);
        return node;
    }

    private static Button button(Parent root, String id) {
        return assertInstanceOf(Button.class, assertShowing(root, id), id);
    }

    private static PasswordField field(Parent root, String id) {
        return assertInstanceOf(PasswordField.class, node(root, id), id);
    }

    private static TestWindow openWindow(int width, int height) throws Exception {
        return onFx(() -> {
            var navigator = UserApplication.createNavigator();
            var stage = new Stage();
            stage.setScene(new Scene(navigator.getRoot(), width, height));
            stage.show();
            ((javafx.scene.control.TextInputControl) navigator.getRoot().lookup("#authSignInUsername")).setText("demo_user");
            ((javafx.scene.control.TextInputControl) navigator.getRoot().lookup("#authSignInPassword")).setText("Preview@123");
            button(navigator.getRoot(), "authSignInSubmit").fire();
            assertEquals(UserViews.CONVERSATIONS, navigator.currentViewProperty().get());
            return new TestWindow(navigator, stage);
        });
    }

    private static void capture(Stage stage, String name) throws Exception {
        if (!Boolean.getBoolean("chatsystem.capture")) {
            return;
        }
        var rendered = new CompletableFuture<WritableImage>();
        onFx(() -> {
            stage.getScene().snapshot(result -> {
                rendered.complete(result.getImage());
                return null;
            }, null);
            return null;
        });
        var image = rendered.get(10, TimeUnit.SECONDS);
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        var pixels = new int[width * height];
        image.getPixelReader().getPixels(0, 0, width, height, PixelFormat.getIntArgbInstance(), pixels, 0, width);
        var output = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        output.setRGB(0, 0, width, height, pixels, 0, width);
        Path directory = Path.of("target", "screenshots");
        Files.createDirectories(directory);
        assertTrue(ImageIO.write(output, "png", directory.resolve(name + ".png").toFile()));
    }

    private static <T> T onFx(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(15, TimeUnit.SECONDS);
    }

    private record TestWindow(ViewNavigator navigator, Stage stage) implements AutoCloseable {
        @Override
        public void close() throws Exception {
            onFx(() -> {
                try {
                    navigator.close();
                } finally {
                    stage.close();
                }
                return null;
            });
        }
    }
}
