package com.chatsystem.user;

import com.chatsystem.desktop.DesktopWindow;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.desktop.theme.ThemeManager;
import com.chatsystem.user.controller.UserShellController;
import com.chatsystem.user.service.SpamReportService;
import com.chatsystem.user.service.UserAuthService;
import com.chatsystem.user.service.mock.MockSpamReportService;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.stage.Stage;

public final class UserApplication extends Application {
    private static final Object AUTH_SERVICE_KEY = new Object();

    private static SpamReportService spamReportService = new MockSpamReportService();

    public static SpamReportService getSpamReportService() {
        return spamReportService;
    }

    public static void setSpamReportService(SpamReportService service) {
        spamReportService = Objects.requireNonNull(service);
    }
    /** Creates the offline UI preview without a real authentication service. */
    public static ViewNavigator createNavigator() throws IOException {
        return createNavigator(Optional.empty());
    }

    public static ViewNavigator createNavigator(UserAuthService authService) throws IOException {
        return createNavigator(Optional.of(authService));
    }

    public static Optional<UserAuthService> getAuthService(ViewNavigator navigator) {
        return Optional.ofNullable((UserAuthService) navigator.getRoot().getProperties().get(AUTH_SERVICE_KEY));
    }

    private static ViewNavigator createNavigator(Optional<UserAuthService> authService) throws IOException {
        FXMLLoader loader = new FXMLLoader(Objects.requireNonNull(UserApplication.class.getResource(
                "/com/chatsystem/user/fxml/shell.fxml")));
        Parent shell = loader.load();
        UserShellController controller = loader.getController();
        ViewNavigator navigator = new ViewNavigator(shell, controller.getViewHost(), new ThemeManager());
        authService.ifPresent(service -> navigator.getRoot().getProperties().put(AUTH_SERVICE_KEY, service));
        controller.connect(navigator);
        navigator.reset(UserViews.SIGN_IN);
        return navigator;
    }

    @Override
    public void start(Stage stage) throws IOException {
        ViewNavigator navigator = Boolean.getBoolean("chatsystem.mock")
                ? createNavigator()
                : createNavigator(new UserAuthService(ClientConfig.fromSystemPropertiesOrDefaults()));
        DesktopWindow.show(stage, "WhatsUp", navigator);
    }

    public static void main(String[] args) {
        launch(args);
    }
}
