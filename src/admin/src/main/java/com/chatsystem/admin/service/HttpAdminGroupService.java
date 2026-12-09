package com.chatsystem.admin.service;

import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.desktop.client.RestApiClient;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import tools.jackson.core.type.TypeReference;

/** Metadata-only group lookup for the existing Admin App tables. */
public final class HttpAdminGroupService {
    private final RestApiClient rest;
    public HttpAdminGroupService(RestApiClient rest) { this.rest = rest; }

    public CompletableFuture<OffsetPage<GroupDetailDto.Summary>> list(String name, int sort, int page) {
        String sortBy = sort >= 2 ? "name" : "createdAt";
        String direction = sort == 1 || sort == 2 ? "ASC" : "DESC";
        return rest.getAsync("/api/v1/admin/groups?name=" + URLEncoder.encode(name == null ? "" : name.strip(), StandardCharsets.UTF_8)
                + "&sortBy=" + sortBy + "&sortDir=" + direction + "&page=" + page + "&size=25", new TypeReference<>() {});
    }
    public CompletableFuture<GroupDetailDto> detail(UUID id) { return rest.getAsync("/api/v1/admin/groups/" + id, GroupDetailDto.class); }
}
