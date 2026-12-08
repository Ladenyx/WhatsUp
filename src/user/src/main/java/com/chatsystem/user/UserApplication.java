package com.chatsystem.user;

import com.chatsystem.desktop.DesktopWindow;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.user.service.UserChatService;
import com.chatsystem.user.e2ee.LocalKeyStore;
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
    private static boolean liveMode;
    private static UserChatService chatService;

    public static boolean isLiveMode() { return liveMode; }
    public static UserChatService getChatService() { return chatService; }
    public static UserChatService newChatSession(UserAuthService auth) {
        closeChatSession();
        chatService = new UserChatService(auth.config(), auth.sessionStore(), LocalKeyStore.defaultRoot());
        return chatService;
    }
    public static void closeChatSession() {
        if (chatService != null) chatService.close();
        chatService = null;
    }
    public static void signOut() {
        if (chatService != null) chatService.logout();
        chatService = null;
    }

    @Override public void stop() { closeChatSession(); }
    private static final Object AUTH_SERVICE_KEY = new Object();

    private static SpamReportService spamReportService = new MockSpamReportService();

    public static SpamReportService getSpamReportService() {
        return spamReportService;
    }

    public static void setSpamReportService(SpamReportService service) {
        spamReportService = Objects.requireNonNull(service);
    }
    /** Creates a navigator using the configured live or preview mode. */
    public static ViewNavigator createNavigator() throws IOException {
        return createNavigator(isLiveMode()
                ? Optional.of(new UserAuthService(ClientConfig.fromSystemPropertiesOrDefaults())) : Optional.empty());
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
        navigator.currentViewProperty().addListener((observable, old, view) -> {
            if ((UserViews.SIGN_IN.equals(view) || UserViews.FORGOT_PASSWORD.equals(view)) && chatService != null
                    && authService.map(auth -> auth.sessionStore() == chatService.session()).orElse(false)) {
                closeChatSession();
            }
        });
        navigator.reset(UserViews.SIGN_IN);
        return navigator;
    }

    @Override
    public void start(Stage stage) throws IOException {
        configureClient();
        ViewNavigator navigator = Boolean.getBoolean("chatsystem.mock")
                ? createNavigator()
                : createNavigator(new UserAuthService(ClientConfig.fromSystemPropertiesOrDefaults()));
        DesktopWindow.show(stage, "WhatsUp", navigator);
    }

    public static void configureClient() {
        liveMode = !Boolean.getBoolean("chatsystem.mock");
    }

    public static void main(String[] args) {
        configureClient();
        launch(args);
    }
}
