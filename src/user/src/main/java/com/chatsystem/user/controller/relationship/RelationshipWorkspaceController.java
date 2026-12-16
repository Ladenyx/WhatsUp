package com.chatsystem.user.controller.relationship;

import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.service.UserRelationshipService;
import javafx.fxml.FXML;

/** Non-visual composition: starts session presence at workspace entry, without modifying chat/auth controllers. */
public final class RelationshipWorkspaceController implements ViewController {
    @FXML private ViewController chatContentController;

    @Override
    public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        if (UserApplication.getAuthService(navigator)
                .filter(auth -> auth.sessionStore().isAuthenticated())
                .isPresent()) {
            UserRelationshipService.forWindow(navigator);
        }
        chatContentController.onEnter(navigator, view, input);
    }

    @Override public void onLeave() { chatContentController.onLeave(); }
    @Override public void onClose() { chatContentController.onClose(); }
}
