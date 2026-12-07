package com.chatsystem.admin.service;

import static org.junit.jupiter.api.Assertions.*;
import com.chatsystem.admin.AdminApplication;
import com.chatsystem.admin.AdminViews;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.domain.GroupMemberRole;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.common.dto.group.*;
import com.chatsystem.desktop.client.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

/** Basic API and Version 1 FXML smoke test against the disposable, seeded test server. */
@EnabledIfSystemProperty(named = "chatsystem.liveTests", matches = "true")
class AdminGroupServiceLiveTest {
    @Test void adminReadsGroupMetadataAndExistingTablesShowSeparateRoles() throws Exception {
        var config = ClientConfig.fromSystemPropertiesOrDefaults();
        var userSession = new ClientSessionStore(); var user = new RestApiClient(config, userSession);
        var login = user.postAsync("/api/v1/auth/login", new LoginRequest("user01", "User@123", SessionScope.USER_CLIENT, userSession.launchId()), LoginResponse.class).get(10, TimeUnit.SECONDS);
        userSession.updateSession(login.sessionToken(), login.session());
        var registry = AdminServiceRegistry.live(config);
        try {
            registry.adminSessionService().login("sysadmin", "Admin@123").get(10, TimeUnit.SECONDS);
            var friends = user.getAsync("/api/v1/groups/candidates", new TypeReference<List<GroupDetailDto.Candidate>>() {}).get(10, TimeUnit.SECONDS);
            UUID invited = friends.stream().filter(friend -> friend.username().equals("user02")).findFirst().orElseThrow().userId();
            String name = "Admin lookup " + UUID.randomUUID();
            var first = user.postAsync("/api/v1/groups", new GroupRequests.Create(UUID.randomUUID(), name + " Alpha", List.of(invited)), GroupDetailDto.class).get(10, TimeUnit.SECONDS);
            var second = user.postAsync("/api/v1/groups", new GroupRequests.Create(UUID.randomUUID(), name + " Beta", List.of(invited)), GroupDetailDto.class).get(10, TimeUnit.SECONDS);
            var service = registry.adminGroupService();
            assertEquals(List.of(first.id(), second.id()), service.list("  " + name.toUpperCase() + "  ", 2, 0).get(10, TimeUnit.SECONDS).items().stream().map(GroupDetailDto.Summary::id).toList());
            assertEquals(second.id(), service.list(name, 0, 0).get(10, TimeUnit.SECONDS).items().getFirst().id());
            var page = registry.restApiClient().getAsync("/api/v1/admin/groups?name=" + java.net.URLEncoder.encode(name, java.nio.charset.StandardCharsets.UTF_8) + "&size=1&page=1&sortBy=name&sortDir=ASC",
                    new TypeReference<OffsetPage<GroupDetailDto.Summary>>() {}).get(10, TimeUnit.SECONDS);
            assertEquals(2, page.totalPages()); assertEquals(second.id(), page.items().getFirst().id());
            assertEquals(Set.of(GroupMemberRole.ADMIN, GroupMemberRole.MEMBER), new HashSet<>(service.detail(first.id()).get(10, TimeUnit.SECONDS).members().stream().map(GroupDetailDto.Member::role).toList()));
            JsonNode detail = registry.restApiClient().getAsync("/api/v1/admin/groups/" + first.id(), JsonNode.class).get(10, TimeUnit.SECONDS);
            assertFalse(detail.has("messages")); assertFalse(detail.has("envelopes")); assertFalse(detail.has("contentCipher"));
            var denied = assertThrows(ExecutionException.class, () -> user.getAsync("/api/v1/admin/groups", JsonNode.class).get(10, TimeUnit.SECONDS));
            assertEquals(403, ((ApiClientException) denied.getCause()).httpStatus());
            var invalid = assertThrows(ExecutionException.class, () -> registry.restApiClient().getAsync("/api/v1/admin/groups?sortBy=contentPlain", JsonNode.class).get(10, TimeUnit.SECONDS));
            assertEquals(400, ((ApiClientException) invalid.getCause()).httpStatus());
            if (Boolean.getBoolean("chatsystem.uiTests")) showTables(registry, name, first);
        } finally {
            user.postEmptyAsync("/api/v1/auth/logout", Map.of()).get(10, TimeUnit.SECONDS);
            registry.adminSessionService().logout().get(10, TimeUnit.SECONDS);
        }
    }

    private void showTables(AdminServiceRegistry registry, String name, GroupDetailDto first) throws Exception {
        var ready = new CountDownLatch(1);
        javafx.application.Platform.startup(() -> { javafx.application.Platform.setImplicitExit(false); ready.countDown(); });
        assertTrue(ready.await(10, TimeUnit.SECONDS)); AdminApplication.setServices(registry);
        var navigator = fx(AdminApplication::createNavigator);
        var stage = fx(() -> {
            var window = new javafx.stage.Stage(); window.setScene(new javafx.scene.Scene(navigator.getRoot(), 1366, 768));
            window.show(); navigator.reset(AdminViews.GROUPS);
            navigator.getRoot().applyCss(); navigator.getRoot().layout();
            ((javafx.scene.control.TextField) navigator.getRoot().lookup("#groupNameFilter")).setText(name);
            return window;
        });
        try {
            awaitFx(() -> table(navigator.getRoot(), "#groupsTable").getItems().size() == 2);
            fx(() -> { ((javafx.scene.control.ComboBox<?>) navigator.getRoot().lookup("#groupSortOrder")).getSelectionModel().select(2); return null; });
            awaitFx(() -> table(navigator.getRoot(), "#groupsTable").getItems().getFirst() instanceof com.chatsystem.admin.controller.groups.GroupsController.GroupRow row && row.id().equals(first.id().toString()));
            fx(() -> { var table = table(navigator.getRoot(), "#groupsTable"); table.getSelectionModel().select(1); table.getSelectionModel().select(0); return null; });
            awaitFx(() -> navigator.getRoot().lookup("#groupTitle") instanceof javafx.scene.control.Label label && label.getText().equals(first.name())
                    && table(navigator.getRoot(), "#adminTable").getItems().size() == 1 && table(navigator.getRoot(), "#membersTable").getItems().size() == 1);
            assertTrue(fx(() -> table(navigator.getRoot(), "#adminTable").getItems().stream().allMatch(row -> ((com.chatsystem.admin.controller.groups.GroupsController.GroupMemberRow) row).role() == GroupMemberRole.ADMIN)));
            assertTrue(fx(() -> table(navigator.getRoot(), "#membersTable").getItems().stream().allMatch(row -> ((com.chatsystem.admin.controller.groups.GroupsController.GroupMemberRow) row).role() == GroupMemberRole.MEMBER)));
            screenshot(stage);
        } finally {
            fx(() -> { navigator.close(); stage.close(); return null; }); javafx.application.Platform.exit();
        }
    }
    private static javafx.scene.control.TableView<?> table(javafx.scene.Parent root, String id) { return (javafx.scene.control.TableView<?>) root.lookup(id); }
    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action); javafx.application.Platform.runLater(task); return task.get(10, TimeUnit.SECONDS);
    }
    private static void awaitFx(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) { if (fx(condition)) return; Thread.sleep(50); }
        fail("Admin group UI did not reach the expected state");
    }
    private static void screenshot(javafx.stage.Stage stage) throws Exception {
        String directory = System.getProperty("chatsystem.uiScreenshotDir"); if (directory == null) return;
        fx(() -> {
            var snapshot = stage.getScene().snapshot(null);
            var image = new java.awt.image.BufferedImage((int) snapshot.getWidth(), (int) snapshot.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) image.setRGB(x, y, snapshot.getPixelReader().getArgb(x, y));
            var path = java.nio.file.Path.of(directory, "admin-group-lookup.png"); java.nio.file.Files.createDirectories(path.getParent());
            javax.imageio.ImageIO.write(image, "png", path.toFile()); return null;
        });
    }
}
