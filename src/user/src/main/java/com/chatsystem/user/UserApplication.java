package com.chatsystem.user;

import com.chatsystem.desktop.DesktopWindow;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.user.service.UserChatService;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.desktop.theme.ThemeManager;
import com.chatsystem.user.controller.UserShellController;
import com.chatsystem.user.service.SpamReportService;
import com.chatsystem.user.service.mock.MockSpamReportService;
import java.io.IOException;
import java.util.Objects;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.stage.Stage;

public final class UserApplication extends Application {
    private static boolean liveMode;
    private static UserChatService chatService;

    public static boolean isLiveMode() { return liveMode; }
    public static UserChatService getChatService() { return chatService; }
    public static UserChatService newChatSession() {
        closeChatSession();
        chatService = new UserChatService(ClientConfig.fromSystemPropertiesOrDefaults());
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

    private static SpamReportService spamReportService = new MockSpamReportService();

    public static SpamReportService getSpamReportService() {
        return spamReportService;
    }

    public static void setSpamReportService(SpamReportService service) {
        spamReportService = Objects.requireNonNull(service);
    }
    public static ViewNavigator createNavigator() throws IOException {
        FXMLLoader loader = new FXMLLoader(Objects.requireNonNull(UserApplication.class.getResource(
                "/com/chatsystem/user/fxml/shell.fxml")));
        Parent shell = loader.load();
        UserShellController controller = loader.getController();
        ViewNavigator navigator = new ViewNavigator(shell, controller.getViewHost(), new ThemeManager());
        controller.connect(navigator);
        navigator.reset(UserViews.SIGN_IN);
        return navigator;
    }

    @Override
    public void start(Stage stage) throws IOException {
        DesktopWindow.show(stage, "WhatsUp", createNavigator());
    }

    public static void configureClient() {
        liveMode = !Boolean.getBoolean("chatsystem.mock");
    }

    public static void main(String[] args) {
        configureClient();
        launch(args);
    }
}
