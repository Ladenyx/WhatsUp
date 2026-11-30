package com.chatsystem.user.controller.auth;

import com.chatsystem.user.UserViews;
import javafx.fxml.FXML;

/** Legacy screen retained for UI previews; standard registration no longer uses an OTP. */
public final class VerifyEmailController extends AuthFormController {
    @Override void enter() {}
    @FXML private void verify() { go(UserViews.SIGN_IN); }
    @FXML private void changeEmail() { go(UserViews.SIGN_UP); }
    @FXML private void cancel() { go(UserViews.SIGN_IN); }
}
