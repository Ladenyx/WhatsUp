// Manual bridge until PR #99 wires the real conversation entry point.
// Reuses the actual login and U-DLG-04; adds no app controls or server endpoints.
import com.chatsystem.desktop.DesktopWindow;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.desktop.mock.model.*;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.controller.report.SpamReportController.ReportContext;
import com.chatsystem.user.messaging.ConversationCatalog;
import com.chatsystem.user.service.UserAuthService;
import com.chatsystem.common.dto.spam.SpamReportUserDto;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import javafx.animation.*;
import javafx.application.Application;
import javafx.stage.Stage;
import javafx.util.Duration;
import tools.jackson.databind.json.JsonMapper;

public class SpamReportManual {
    public record Message(String id,String senderId,Instant createdAt,String content) {}
    public record Snapshot(String conversationId,String reporterId,List<SpamReportUserDto> users,List<Message> messages) {}
    static Snapshot snapshot;
    public static void main(String[] args) throws Exception {
        if(args.length!=1) throw new IllegalArgumentException("Pass the exported spam-local.json path");
        snapshot=JsonMapper.builder().build().readValue(Files.readString(Path.of(args[0])),Snapshot.class);
        Application.launch(ManualApp.class);
    }
    public static class ManualApp extends Application {
        @Override public void start(Stage stage) throws Exception {
            var local=new ConversationCatalog() {
                public String currentUserId() { return snapshot.reporterId(); }
                public List<MockConversation> conversations() {return List.of(new MockConversation(snapshot.conversationId(),
                        "Hội thoại demo spam",MockConversation.Kind.DIRECT,snapshot.users().stream().map(u->u.id().toString()).toList(),0));}
                public List<MockMessage> messagesFor(String id) {
                    if(!snapshot.conversationId().equals(id)) return List.of();
                    return snapshot.messages().stream().map(m->new MockMessage(m.id(),id,m.senderId(),m.content(),m.createdAt(),MockMessage.State.STORED)).toList();
                }
                public MockUser user(String id) {
                    var user=snapshot.users().stream().filter(u->u.id().toString().equals(id)).findFirst().orElseThrow();
                    return new MockUser(id,user.username(),user.fullName(),"","",Optional.empty(),MockUser.Gender.UNSPECIFIED,
                            MockUser.Role.valueOf(user.role().name()),MockUser.Status.valueOf(user.status().name()),
                            MockUser.Presence.OFFLINE,Instant.EPOCH,Optional.empty());
                }
            };
            var auth=new UserAuthService(ClientConfig.fromSystemPropertiesOrDefaults());
            var nav=UserApplication.createNavigator(auth);
            DesktopWindow.show(stage,"WhatsUp — Spam manual",nav);
            var poll=new Timeline();
            poll.getKeyFrames().add(new KeyFrame(Duration.millis(300),event->{
                if(!auth.sessionStore().isAuthenticated() || nav.currentViewProperty().get()!=UserViews.CONVERSATIONS) return;
                poll.stop();
                if(!auth.sessionStore().sessionInfo().orElseThrow().user().id().toString().equals(snapshot.reporterId())) {
                    System.err.println("Manual spam cần đăng nhập tài khoản spamreporter của snapshot đã xuất.");
                    stage.close();
                    return;
                }
                javafx.application.Platform.runLater(() -> {
                    var dialog=nav.showModal(UserViews.REPORT_SPAM,
                            new ReportContext(snapshot.conversationId(),"Hội thoại demo spam",local),true);
                    dialog.addEventHandler(javafx.scene.control.DialogEvent.DIALOG_HIDDEN,event2 -> stage.close());
                });
            }));
            poll.setCycleCount(Timeline.INDEFINITE);poll.play();
            stage.setOnHidden(event->poll.stop());
        }
    }
}
