package com.chatsystem.admin.controller.groups;

import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.admin.AdminApplication;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.common.domain.GroupMemberRole;
import com.chatsystem.desktop.async.AsyncViewLoader;
import com.chatsystem.desktop.async.ViewLoadState;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewNavigator;
import javafx.animation.PauseTransition;
import javafx.util.Duration;
import javafx.scene.control.Button;
import java.time.ZoneId;
import java.util.UUID;
import com.chatsystem.desktop.mock.model.MockGroup;
import com.chatsystem.desktop.mock.model.MockUser;
import com.chatsystem.desktop.navigation.ViewController;
import java.text.Collator;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.fxml.FXML;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.VBox;

public final class GroupsController implements ViewController {
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final Collator VIETNAMESE_COLLATOR = Collator.getInstance(Locale.of("vi", "VN"));

    public record GroupRow(String id, String name, Instant createdAt, int memberCount) {}

    public record GroupMemberRow(String userId, String fullName, String username, GroupMemberRole role) {
    }

    @FXML private TextField nameFilter;
    @FXML private ComboBox<String> sortOrder;
    @FXML private TableView<GroupRow> groupsTable;
    @FXML private TableColumn<GroupRow, GroupRow> groupNameColumn;
    @FXML private TableColumn<GroupRow, Integer> memberCountColumn;
    @FXML private TableColumn<GroupRow, Instant> groupCreatedColumn;
    @FXML private Label groupCount;
    @FXML private Hyperlink clearFilter;

    @FXML private VBox unselectedGroup;
    @FXML private ScrollPane groupInspector;
    @FXML private Label groupInitials;
    @FXML private Label groupTitle;
    @FXML private Label groupId;
    @FXML private Label groupMemberCountBadge;
    @FXML private Label groupCreated;

    @FXML private Label adminCount;
    @FXML private TableView<GroupMemberRow> adminTable;
    @FXML private TableColumn<GroupMemberRow, GroupMemberRow> adminIdentityColumn;
    @FXML private TableColumn<GroupMemberRow, String> adminRoleColumn;

    @FXML private Label memberCount;
    @FXML private TableView<GroupMemberRow> membersTable;
    @FXML private TableColumn<GroupMemberRow, GroupMemberRow> memberIdentityColumn;
    @FXML private TableColumn<GroupMemberRow, String> memberRoleColumn;

    @FXML private Button previousPage;
    @FXML private Button nextPage;
    @FXML private Label pageLabel;
    @FXML private Label groupFeedback;
    @FXML private javafx.scene.layout.HBox pagination;
    private final boolean live = AdminApplication.getServices().adminSessionService().isLiveBackend();
    private final MockData data = live ? null : MockData.create();
    private final PauseTransition debounce = new PauseTransition(Duration.millis(250));
    private AsyncViewLoader<String, OffsetPage<GroupDetailDto.Summary>> listLoader;
    private AsyncViewLoader<UUID, GroupDetailDto> detailLoader;
    private boolean active;
    private int page;
    private int totalPages;
    private String selectionAfterRefresh;
    private final FilteredList<GroupRow> filteredGroups =
            new FilteredList<>(FXCollections.observableArrayList(data == null ? List.of() : data.groups().stream()
                    .map(g -> new GroupRow(g.id(), g.name(), g.createdAt(), g.members().size())).toList()));
    private final SortedList<GroupRow> sortedGroups = new SortedList<>(filteredGroups);

    @FXML
    private void initialize() {
        configureTables();
        configureSortOptions();

        nameFilter.textProperty().addListener((obs, oldVal, newVal) -> {
            if (!live) { applyFilter(); return; }
            page = 0; if (active) debounce.playFromStart();
        });
        sortOrder.valueProperty().addListener((obs, oldVal, newVal) -> { page = 0; if (live) reload(); else applyFilter(); });
        if (!live) groupCount.textProperty().bind(Bindings.size(filteredGroups).asString("%d nhóm chat"));
        pagination.setVisible(live); pagination.managedProperty().bind(pagination.visibleProperty());
        groupFeedback.managedProperty().bind(groupFeedback.visibleProperty());
        groupFeedback.visibleProperty().bind(groupFeedback.textProperty().isNotEmpty());
        debounce.setOnFinished(event -> reload());
        listLoader = new AsyncViewLoader<>(() -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""), value -> false, this::onList);
        detailLoader = new AsyncViewLoader<>(() -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""), value -> false, this::onDetail);
        clearFilter.visibleProperty().bind(nameFilter.textProperty().isNotEmpty()
                .or(sortOrder.getSelectionModel().selectedIndexProperty().isNotEqualTo(0)));
        clearFilter.managedProperty().bind(clearFilter.visibleProperty());

        groupsTable.getSelectionModel().selectedItemProperty().addListener(
                (obs, oldVal, selected) -> showGroupDetails(selected));

        if (!live) applyFilter();
    }

    @Override public void onEnter(ViewNavigator navigator, View view) { active = true; if (live) reload(); }
    @Override public void onLeave() {
        active = false; debounce.stop(); listLoader.reset(); detailLoader.reset();
        if (live) { groupsTable.getItems().clear(); showGroupDetails(null); }
    }

    @FXML private void refreshGroups() { reload(); }
    @FXML private void previousPage() { if (page > 0) { page--; reload(); } }
    @FXML private void nextPage() { if (page + 1 < totalPages) { page++; reload(); } }

    private void reload() {
        if (!live || !active) return;
        debounce.stop();
        String name = nameFilter.getText(); int sort = sortOrder.getSelectionModel().getSelectedIndex(); int requestedPage = page;
        var selected = groupsTable.getSelectionModel().getSelectedItem();
        if (selected != null) selectionAfterRefresh = selected.id();
        groupsTable.getSelectionModel().clearSelection();
        showGroupDetails(null);
        listLoader.load(name + ":" + sort + ":" + requestedPage,
                () -> AdminApplication.getServices().adminGroupService().list(name, sort, requestedPage));
    }

    private void onList(ViewLoadState<OffsetPage<GroupDetailDto.Summary>> state) {
        if (!active) return;
        boolean loading = state.status() == com.chatsystem.desktop.async.ViewLoadStatus.LOADING || state.refreshing();
        groupsTable.setDisable(loading); previousPage.setDisable(loading || page == 0); nextPage.setDisable(loading || page + 1 >= totalPages);
        if (loading) { groupCount.setText("Đang tải nhóm…"); groupFeedback.setText(""); return; }
        if (state.failure() != null) {
            groupsTable.getItems().clear(); groupCount.setText("Không tải được nhóm"); groupFeedback.setText(state.failure().message()); return;
        }
        if (state.data() == null) return;
        var response = state.data(); totalPages = response.totalPages();
        groupsTable.getItems().setAll(response.items().stream().map(g -> new GroupRow(g.id().toString(), g.name(), g.createdAt(), g.memberCount())).toList());
        String restore = selectionAfterRefresh; selectionAfterRefresh = null;
        if (restore != null) groupsTable.getItems().stream().filter(row -> row.id().equals(restore)).findFirst()
                .ifPresent(row -> groupsTable.getSelectionModel().select(row));
        groupCount.setText(response.totalItems() + " nhóm chat"); pageLabel.setText("Trang " + (totalPages == 0 ? 0 : page + 1) + " / " + totalPages);
        previousPage.setDisable(page == 0); nextPage.setDisable(page + 1 >= totalPages); groupFeedback.setText("");
    }

    private void onDetail(ViewLoadState<GroupDetailDto> state) {
        if (!active) return;
        if (state.failure() != null) { groupFeedback.setText(state.failure().message()); showInspector(false); return; }
        if (state.status() == com.chatsystem.desktop.async.ViewLoadStatus.LOADING) groupFeedback.setText("Đang tải thành viên…");
        if (state.data() == null || state.refreshing()) return;
        var group = state.data();
        var selected = groupsTable.getSelectionModel().getSelectedItem();
        if (selected == null || !selected.id().equals(group.id().toString())) return;
        showInspector(true); groupFeedback.setText("");
        showHeader(new GroupRow(group.id().toString(), group.name(), group.createdAt(), group.members().size()));
        showMembers(group.members().stream().map(m -> new GroupMemberRow(m.userId().toString(), m.fullName(), m.username(), m.role())).toList());
    }

    private void configureSortOptions() {
        sortOrder.getItems().setAll(
                "Mới tạo trước",
                "Cũ nhất trước",
                "Tên nhóm A–Z",
                "Tên nhóm Z–A"
        );
        sortOrder.getSelectionModel().select(0);
    }

    private void configureTables() {
        groupsTable.setItems(live ? FXCollections.observableArrayList() : sortedGroups);
        groupNameColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue()));
        groupNameColumn.setCellFactory(col -> new GroupNameCell());

        memberCountColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().memberCount()));

        groupCreatedColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().createdAt()));
        groupCreatedColumn.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(Instant item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    setText(DATE_TIME.format(item));
                }
            }
        });

        adminIdentityColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue()));
        adminIdentityColumn.setCellFactory(col -> new MemberIdentityCell());
        adminRoleColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>("Admin nhóm"));
        adminRoleColumn.setCellFactory(col -> new RoleBadgeCell("badge-admin"));

        memberIdentityColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue()));
        memberIdentityColumn.setCellFactory(col -> new MemberIdentityCell());
        memberRoleColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>("Thành viên"));
        memberRoleColumn.setCellFactory(col -> new RoleBadgeCell("badge-member"));
    }

    private void applyFilter() {
        GroupRow selected = groupsTable.getSelectionModel().getSelectedItem();
        String query = nameFilter.getText() == null ? "" : nameFilter.getText().trim().toLowerCase(Locale.ROOT);
        filteredGroups.setPredicate(group -> group.name().toLowerCase(Locale.ROOT).contains(query));

        Comparator<GroupRow> comparator = switch (sortOrder.getSelectionModel().getSelectedIndex()) {
            case 1 -> Comparator.comparing(GroupRow::createdAt);
            case 2 -> (a, b) -> VIETNAMESE_COLLATOR.compare(a.name(), b.name());
            case 3 -> (a, b) -> VIETNAMESE_COLLATOR.compare(b.name(), a.name());
            default -> Comparator.comparing(GroupRow::createdAt).reversed();
        };

        sortedGroups.setComparator(comparator.thenComparing(GroupRow::id));

        if (selected == null || !sortedGroups.contains(selected)) {
            groupsTable.getSelectionModel().clearSelection();
        } else {
            groupsTable.getSelectionModel().select(selected);
        }
    }

    @FXML
    private void clearFilter() {
        nameFilter.clear();
        sortOrder.getSelectionModel().select(0);
    }

    private void showGroupDetails(GroupRow group) {
        detailLoader.reset();
        showInspector(group != null && !live);
        setRoleRows(adminTable, List.of()); setRoleRows(membersTable, List.of());
        adminCount.setText(""); memberCount.setText("");
        if (group == null) return;
        if (live) {
            detailLoader.load(UUID.fromString(group.id()), () -> AdminApplication.getServices().adminGroupService().detail(UUID.fromString(group.id())));
            return;
        }
        showHeader(group);
        var mock = data.groups().stream().filter(g -> g.id().equals(group.id())).findFirst().orElseThrow();
        showMembers(mock.members().stream().map(member -> {
            MockUser user = data.user(member.userId());
            return new GroupMemberRow(user.id(), user.fullName(), user.username(), GroupMemberRole.valueOf(member.role().name()));
        }).toList());
    }

    private void showInspector(boolean visible) {
        unselectedGroup.setVisible(!visible); unselectedGroup.setManaged(!visible);
        groupInspector.setVisible(visible); groupInspector.setManaged(visible);
    }

    private void showHeader(GroupRow group) {
        groupInitials.setText(extractInitials(group.name())); groupTitle.setText(group.name());
        groupId.setText("Mã nhóm: " + group.id()); groupMemberCountBadge.setText(group.memberCount() + " thành viên");
        groupCreated.setText("Tạo ngày: " + DATE_TIME.format(group.createdAt()));
    }

    private void showMembers(List<GroupMemberRow> members) {
        Comparator<GroupMemberRow> alphabetical = (a, b) -> VIETNAMESE_COLLATOR.compare(a.fullName(), b.fullName());
        var admins = members.stream().filter(m -> m.role() == GroupMemberRole.ADMIN).sorted(alphabetical).toList();
        var regulars = members.stream().filter(m -> m.role() == GroupMemberRole.MEMBER).sorted(alphabetical).toList();
        setRoleRows(adminTable, admins); adminCount.setText(admins.size() + " quản trị viên");
        setRoleRows(membersTable, regulars); memberCount.setText(regulars.size() + " thành viên thường");
        groupInspector.setVvalue(0);
    }

    private static void setRoleRows(TableView<GroupMemberRow> table, List<GroupMemberRow> rows) {
        table.getItems().setAll(rows);
        // Size for all mock rows and let the inspector, not the two tables, scroll.
        double height = 36 + table.getFixedCellSize() * Math.max(1, rows.size());
        table.setMinHeight(height);
        table.setPrefHeight(height);
        table.setMaxHeight(height);
        table.getSelectionModel().clearSelection();
    }

    private static String extractInitials(String name) {
        if (name == null || name.isBlank()) {
            return "GP";
        }
        String[] words = name.trim().split("\\s+");
        if (words.length == 1) {
            return words[0].substring(0, Math.min(2, words[0].length())).toUpperCase(Locale.ROOT);
        }
        return (words[0].substring(0, 1) + words[words.length - 1].substring(0, 1)).toUpperCase(Locale.ROOT);
    }

    private static final class GroupNameCell extends TableCell<GroupRow, GroupRow> {
        private final Label name = new Label();
        private final Label count = new Label();
        private final VBox layout = new VBox(2, name, count);
        private final Tooltip tooltip = new Tooltip();

        private GroupNameCell() {
            name.getStyleClass().add("admin-user-name");
            count.getStyleClass().add("caption");
            layout.setMinWidth(0);
        }

        @Override
        protected void updateItem(GroupRow group, boolean empty) {
            super.updateItem(group, empty);
            if (empty || group == null) {
                setGraphic(null);
                setTooltip(null);
                setAccessibleText(null);
            } else {
                name.setText(group.name());
                count.setText("Mã: " + group.id());
                tooltip.setText(group.name() + " (" + group.id() + ")");
                setTooltip(tooltip);
                setAccessibleText(group.name());
                setGraphic(layout);
            }
        }
    }

    private static final class MemberIdentityCell extends TableCell<GroupMemberRow, GroupMemberRow> {
        private final Label name = new Label();
        private final Label username = new Label();
        private final VBox layout = new VBox(2, name, username);
        private final Tooltip tooltip = new Tooltip();

        private MemberIdentityCell() {
            name.getStyleClass().add("admin-member-name");
            username.getStyleClass().add("caption");
            layout.setMinWidth(0);
        }

        @Override
        protected void updateItem(GroupMemberRow item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setGraphic(null);
                setTooltip(null);
                setAccessibleText(null);
            } else {
                name.setText(item.fullName());
                username.setText("@" + item.username());
                tooltip.setText(item.fullName() + " (@" + item.username() + ")");
                setTooltip(tooltip);
                setAccessibleText(item.fullName() + " @" + item.username());
                setGraphic(layout);
            }
        }
    }

    private static final class RoleBadgeCell extends TableCell<GroupMemberRow, String> {
        private final Label badge = new Label();
        private RoleBadgeCell(String roleStyle) {
            badge.getStyleClass().addAll("admin-role-badge", roleStyle);
        }

        @Override
        protected void updateItem(String roleText, boolean empty) {
            super.updateItem(roleText, empty);
            if (empty || roleText == null) {
                setGraphic(null);
            } else {
                badge.setText(roleText);
                setGraphic(badge);
            }
        }
    }
}
